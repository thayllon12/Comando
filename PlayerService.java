package com.comandante.player;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.Visualizer;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import android.content.pm.ServiceInfo;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import java.io.File;
import java.util.Arrays;

public class PlayerService extends Service {
    static final String ACTION_PLAY = "com.comandante.player.PLAY";
    static final String ACTION_TOGGLE = "com.comandante.player.TOGGLE";
    static final String ACTION_PAUSE = "com.comandante.player.PAUSE";
    static final String ACTION_SEEK = "com.comandante.player.SEEK";
    static final String ACTION_BASS = "com.comandante.player.BASS";
    static final String EVENT_STATE = "com.comandante.player.STATE";
    static final String EVENT_ERROR = "com.comandante.player.ERROR";
    private static final String CHANNEL = "comandante_native_playback";
    private static final int NOTIFICATION_ID = 71;

    static volatile byte[] visualData = new byte[48];
    static volatile long duration;

    private MediaPlayer player;
    private MediaSessionCompat session;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private PowerManager.WakeLock wakeLock;
    private BassBoost bassBoost;
    private Equalizer equalizer;
    private Visualizer visualizer;
    private NotificationManager notifications;
    private String title = "Comandante", artist = "", path = "";
    private int bassLevel = 65;
    private boolean prepared;
    private boolean foreground;
    private final android.os.Handler handler = new android.os.Handler();

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (player != null && prepared) {
                broadcastState();
                publishSession();
                handler.postDelayed(this, 500);
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        notifications = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Comandante:Playback");
        wakeLock.setReferenceCounted(false);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(CHANNEL, "Reprodução", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            notifications.createNotificationChannel(channel);
        }
        session = new MediaSessionCompat(this, "Comandante");
        session.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSessionCompat.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSeekTo(long pos) { seek(pos); }
            @Override public void onStop() { stopPlayback(); }
        });
        session.setActive(true);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) return START_NOT_STICKY;
        String action = intent.getAction();
        if (ACTION_PLAY.equals(action)) {
            title = intent.getStringExtra("title");
            artist = intent.getStringExtra("artist");
            path = intent.getStringExtra("path");
            duration = intent.getLongExtra("duration", 0);
            startForegroundNow();
            startTrack();
        } else if (ACTION_TOGGLE.equals(action)) {
            if (player != null && prepared && player.isPlaying()) pause(); else resume();
        } else if (ACTION_PAUSE.equals(action)) {
            pause();
        } else if (ACTION_SEEK.equals(action)) {
            seek(intent.getLongExtra("position", 0));
        } else if (ACTION_BASS.equals(action)) {
            setBass(intent.getIntExtra("strength", bassLevel));
        }
        return START_NOT_STICKY;
    }

    private void startForegroundNow() {
        if (foreground) return;
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        foreground = true;
    }

    private void startTrack() {
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            player.setDataSource(this, Uri.fromFile(new File(path)));
            player.setOnPreparedListener(mp -> {
                prepared = true;
                duration = mp.getDuration();
                requestFocus();
                mp.start();
                if (!wakeLock.isHeld()) wakeLock.acquire();
                attachAudioEffects(mp.getAudioSessionId());
                handler.removeCallbacks(ticker);
                handler.post(ticker);
                broadcastState();
                publishSession();
                updateNotification();
            });
            player.setOnCompletionListener(mp -> {
                mp.seekTo(0);
                pause();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                sendError("Não foi possível reproduzir este arquivo.");
                releasePlayer();
                return true;
            });
            player.prepareAsync();
            updateNotification();
        } catch (Exception e) {
            sendError("Falha ao abrir a faixa: " + e.getMessage());
            releasePlayer();
        }
    }

    private void attachAudioEffects(int sessionId) {
        releaseEffects();
        try {
            bassBoost = new BassBoost(0, sessionId);
            if (bassBoost.getStrengthSupported()) bassBoost.setStrength((short) (bassLevel * 10));
            bassBoost.setEnabled(bassLevel > 0);
        } catch (Exception ignored) { bassBoost = null; }
        try {
            equalizer = new Equalizer(0, sessionId);
            equalizer.setEnabled(true);
            short bands = equalizer.getNumberOfBands();
            for (short i = 0; i < bands; i++) {
                int hz = equalizer.getCenterFreq(i) / 1000;
                if (hz <= 250) {
                    short[] range = equalizer.getBandLevelRange();
                    int target = range[1] * bassLevel / 100;
                    equalizer.setBandLevel(i, (short) Math.min(range[1], target));
                }
            }
        } catch (Exception ignored) { equalizer = null; }
        try {
            visualizer = new Visualizer(sessionId);
            visualizer.setCaptureSize(Visualizer.getCaptureSizeRange()[1]);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {}
                @Override public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                    byte[] copy = Arrays.copyOf(fft, fft.length);
                    visualData = copy;
                }
            }, Visualizer.getMaxCaptureRate() / 2, false, true);
            visualizer.setEnabled(true);
        } catch (Exception ignored) { visualizer = null; }
    }

    private void setBass(int level) {
        bassLevel = Math.max(0, Math.min(100, level));
        try {
            if (bassBoost != null && bassBoost.getStrengthSupported()) {
                bassBoost.setStrength((short) (bassLevel * 10));
                bassBoost.setEnabled(bassLevel > 0);
            }
            if (equalizer != null) {
                short bands = equalizer.getNumberOfBands();
                short[] range = equalizer.getBandLevelRange();
                for (short i = 0; i < bands; i++) {
                    if (equalizer.getCenterFreq(i) / 1000 <= 250) {
                        equalizer.setBandLevel(i, (short) (range[1] * bassLevel / 100));
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void requestFocus() {
        if (Build.VERSION.SDK_INT >= 26) {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                        .setOnAudioFocusChangeListener(change -> {
                            if (change <= 0) pause();
                            else if (change == AudioManager.AUDIOFOCUS_GAIN) resume();
                        }).build();
            }
            audioManager.requestAudioFocus(focusRequest);
        } else {
            audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
    }

    private void resume() {
        if (player == null || !prepared) return;
        try {
            requestFocus();
            player.start();
            if (!wakeLock.isHeld()) wakeLock.acquire();
            broadcastState();
            updateNotification();
        } catch (Exception ignored) {}
    }

    private void pause() {
        if (player != null && prepared && player.isPlaying()) {
            player.pause();
            if (wakeLock.isHeld()) wakeLock.release();
            broadcastState();
            updateNotification();
        }
    }

    private void seek(long position) {
        if (player != null && prepared) {
            player.seekTo((int) Math.max(0, Math.min(duration, position)));
            broadcastState();
        }
    }

    private void stopPlayback() {
        releasePlayer();
        if (wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        stopSelf();
    }

    private void releasePlayer() {
        handler.removeCallbacks(ticker);
        prepared = false;
        releaseEffects();
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
    }

    private void releaseEffects() {
        if (visualizer != null) { try { visualizer.setEnabled(false); visualizer.release(); } catch (Exception ignored) {} visualizer = null; }
        if (bassBoost != null) { try { bassBoost.setEnabled(false); bassBoost.release(); } catch (Exception ignored) {} bassBoost = null; }
        if (equalizer != null) { try { equalizer.setEnabled(false); equalizer.release(); } catch (Exception ignored) {} equalizer = null; }
        visualData = new byte[48];
    }

    private void broadcastState() {
        Intent i = new Intent(EVENT_STATE);
        i.setPackage(getPackageName());
        i.putExtra("path", path);
        i.putExtra("title", title);
        i.putExtra("artist", artist);
        i.putExtra("playing", player != null && prepared && player.isPlaying());
        i.putExtra("duration", duration);
        i.putExtra("position", player != null && prepared ? player.getCurrentPosition() : 0);
        sendBroadcast(i);
    }

    private void sendError(String message) {
        Intent i = new Intent(EVENT_ERROR);
        i.setPackage(getPackageName());
        i.putExtra("message", message);
        sendBroadcast(i);
    }

    private void publishSession() {
        if (session == null) return;
        session.setMetadata(new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration).build());
        long pos = player != null && prepared ? player.getCurrentPosition() : 0;
        int state = player != null && prepared && player.isPlaying()
                ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED;
        session.setPlaybackState(new PlaybackStateCompat.Builder()
                .setActions(PlaybackStateCompat.ACTION_PLAY | PlaybackStateCompat.ACTION_PAUSE |
                        PlaybackStateCompat.ACTION_PLAY_PAUSE | PlaybackStateCompat.ACTION_SEEK_TO | PlaybackStateCompat.ACTION_STOP)
                .setState(state, pos, state == PlaybackStateCompat.STATE_PLAYING ? 1f : 0f,
                        SystemClock.elapsedRealtime()).build());
    }

    private PendingIntent serviceAction(String action, int code) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification notification() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notificacao)
                .setContentTitle(title == null || title.isEmpty() ? "Comandante" : title)
                .setContentText(artist)
                .setContentIntent(content)
                .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOngoing(player != null && prepared && player.isPlaying())
                .setOnlyAlertOnce(true)
                .addAction(android.R.drawable.ic_media_pause, "Pausar", serviceAction(ACTION_PAUSE, 2))
                .setStyle(new androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(session.getSessionToken()))
                .build();
    }

    private void updateNotification() {
        if (foreground) notifications.notify(NOTIFICATION_ID, notification());
    }

    @Override public void onDestroy() {
        releasePlayer();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (focusRequest != null && Build.VERSION.SDK_INT >= 26) audioManager.abandonAudioFocusRequest(focusRequest);
        if (session != null) { session.setActive(false); session.release(); }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
