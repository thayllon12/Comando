package com.comandante.player;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int PICK_AUDIO = 41;
    private static final int REQ_AUDIO = 42;
    private final ArrayList<Track> tracks = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout root, library;
    private TextView titleNow, artistNow, timeNow, timeEnd, playButton, bassValue, empty;
    private SeekBar progress, bass;
    private VisualizerView visualizer;
    private boolean dragging;
    private int current = -1;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String action = i.getAction();
            if (PlayerService.EVENT_STATE.equals(action)) {
                String path = i.getStringExtra("path");
                for (int n = 0; n < tracks.size(); n++) {
                    if (tracks.get(n).file.getAbsolutePath().equals(path)) { current = n; break; }
                }
                titleNow.setText(i.getStringExtra("title") == null ? "Nenhuma faixa" : i.getStringExtra("title"));
                artistNow.setText(i.getStringExtra("artist") == null ? "Escolha uma música da biblioteca" : i.getStringExtra("artist"));
                playButton.setText(i.getBooleanExtra("playing", false) ? "Ⅱ" : "▶");
                long duration = i.getLongExtra("duration", 0);
                long position = i.getLongExtra("position", 0);
                timeEnd.setText(format(duration));
                timeNow.setText(format(position));
                if (!dragging && duration > 0) progress.setProgress((int) (position * 1000L / duration));
            } else if (PlayerService.EVENT_ERROR.equals(action)) {
                Toast.makeText(MainActivity.this, i.getStringExtra("message"), Toast.LENGTH_LONG).show();
            }
        }
    };

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (visualizer != null) visualizer.invalidate();
            handler.postDelayed(this, 33);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.rgb(8, 10, 16));
        getWindow().setNavigationBarColor(Color.rgb(8, 10, 16));
        getWindow().getDecorView().setSystemUiVisibility(0);
        buildInterface();
        loadLibrary();
        IntentFilter filter = new IntentFilter();
        filter.addAction(PlayerService.EVENT_STATE);
        filter.addAction(PlayerService.EVENT_ERROR);
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        handler.post(ticker);
        requestAudioPermission();
    }

    private void buildInterface() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(14), dp(20), dp(12));
        root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(12, 15, 24), Color.rgb(5, 7, 12), Color.rgb(16, 10, 22)}));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView brand = text("COMANDANTE", 22, Color.WHITE, true);
        brand.setLetterSpacing(0.12f);
        header.addView(brand, new LinearLayout.LayoutParams(0, dp(42), 1));
        TextView status = text("NATIVE AUDIO", 10, Color.rgb(255, 128, 66), true);
        status.setLetterSpacing(0.15f);
        header.addView(status);
        root.addView(header);

        TextView subtitle = text("SUA MÚSICA. SEU CONTROLE.", 10, 0xFF8790A4, true);
        subtitle.setLetterSpacing(0.16f);
        root.addView(subtitle, margin(0, 0, 0, 14));

        ScrollView page = new ScrollView(this);
        page.setFillViewport(false);
        page.setClipToPadding(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        page.addView(content);
        root.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout playerCard = panel();
        playerCard.setPadding(dp(18), dp(18), dp(18), dp(18));
        content.addView(playerCard, margin(0, 0, 0, 12));

        TextView label = text("TOCANDO AGORA", 10, 0xFFFF8A4C, true);
        label.setLetterSpacing(0.18f);
        playerCard.addView(label);

        titleNow = text("Nenhuma faixa", 23, Color.WHITE, true);
        titleNow.setMaxLines(2);
        playerCard.addView(titleNow, margin(0, 10, 0, 2));
        artistNow = text("Importe suas músicas para começar", 13, 0xFF9BA4B8, false);
        playerCard.addView(artistNow);

        visualizer = new VisualizerView(this);
        playerCard.addView(visualizer, new LinearLayout.LayoutParams(-1, dp(112)));

        LinearLayout times = new LinearLayout(this);
        times.setGravity(Gravity.CENTER_VERTICAL);
        timeNow = text("0:00", 10, 0xFFADB5C5, true);
        timeEnd = text("0:00", 10, 0xFFADB5C5, true);
        times.addView(timeNow, new LinearLayout.LayoutParams(0, dp(22), 1));
        timeEnd.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        times.addView(timeEnd);
        playerCard.addView(times);

        progress = new SeekBar(this);
        progress.setMax(1000);
        progress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFF7845));
        progress.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        progress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF303747));
        playerCard.addView(progress);
        progress.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) dragging = true; }
            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                send(PlayerService.ACTION_SEEK).putExtra("position", pToMs(s.getProgress())).send();
            }
            private long pToMs(int p) { return PlayerService.duration * p / 1000L; }
        });

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(0, dp(8), 0, dp(4));
        TextView previous = control("‹");
        TextView play = control("▶");
        TextView next = control("›");
        playButton = play;
        controls.addView(previous, new LinearLayout.LayoutParams(dp(58), dp(52)));
        controls.addView(play, new LinearLayout.LayoutParams(dp(76), dp(64)));
        controls.addView(next, new LinearLayout.LayoutParams(dp(58), dp(52)));
        playerCard.addView(controls);
        previous.setOnClickListener(v -> playIndex(Math.max(0, current - 1)));
        next.setOnClickListener(v -> playIndex(current < 0 ? 0 : (current + 1) % Math.max(1, tracks.size())));
        play.setOnClickListener(v -> send(PlayerService.ACTION_TOGGLE).send());

        LinearLayout bassPanel = panel();
        bassPanel.setPadding(dp(16), dp(12), dp(16), dp(10));
        content.addView(bassPanel, margin(0, 0, 0, 14));
        LinearLayout bassHeader = new LinearLayout(this);
        bassHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView bassTitle = text("BASS ENGINE", 12, Color.WHITE, true);
        bassTitle.setLetterSpacing(0.12f);
        bassHeader.addView(bassTitle, new LinearLayout.LayoutParams(0, dp(24), 1));
        bassValue = text("65%", 12, 0xFFFF8A4C, true);
        bassHeader.addView(bassValue);
        bassPanel.addView(bassHeader);
        bass = new SeekBar(this);
        bass.setMax(100);
        bass.setProgress(65);
        bass.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFFF7845));
        bass.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        bassPanel.addView(bass);
        bass.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean u) { bassValue.setText(p + "%"); }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { send(PlayerService.ACTION_BASS).putExtra("strength", s.getProgress()).send(); }
        });

        LinearLayout libraryHeader = new LinearLayout(this);
        libraryHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView libraryTitle = text("SUA BIBLIOTECA", 15, Color.WHITE, true);
        libraryHeader.addView(libraryTitle, new LinearLayout.LayoutParams(0, dp(42), 1));
        Button add = new Button(this);
        add.setText("+ IMPORTAR");
        add.setTextSize(10);
        add.setTextColor(Color.WHITE);
        add.setAllCaps(false);
        add.setBackground(round(0xFFEB7040, 18));
        libraryHeader.addView(add);
        add.setOnClickListener(v -> chooseFiles());
        content.addView(libraryHeader);
        empty = text("Sua biblioteca está vazia. Importe arquivos de áudio.", 12, 0xFF8790A4, false);
        content.addView(empty, margin(0, 4, 0, 8));
        library = new LinearLayout(this);
        library.setOrientation(LinearLayout.VERTICAL);
        content.addView(library);
        setContentView(root);
    }

    private void loadLibrary() {
        tracks.clear();
        File dir = Arquivos.pasta(this);
        File[] files = dir.listFiles((d, name) -> !name.endsWith(".jpg") && !name.endsWith(".tmp"));
        if (files != null) {
            for (File f : files) {
                try {
                    MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                    mmr.setDataSource(f.getAbsolutePath());
                    String t = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                    String a = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    long d = 0;
                    try { d = Long.parseLong(mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); } catch (Exception ignored) {}
                    mmr.release();
                    tracks.add(new Track(f, t == null || t.isEmpty() ? stripExtension(f.getName()) : t,
                            a == null ? "Artista desconhecido" : a, d));
                } catch (Exception ignored) {}
            }
        }
        renderLibrary();
    }

    private void renderLibrary() {
        library.removeAllViews();
        empty.setVisibility(tracks.isEmpty() ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tracks.size(); i++) {
            final int index = i;
            Track t = tracks.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(9), dp(12), dp(9));
            row.setBackground(round(0xFF171C28, 16));
            LinearLayout.LayoutParams rp = margin(0, 0, 0, 7);
            library.addView(row, rp);
            TextView number = text(String.format(Locale.US, "%02d", i + 1), 11, 0xFFFF8953, true);
            row.addView(number, new LinearLayout.LayoutParams(dp(34), dp(42)));
            LinearLayout names = new LinearLayout(this);
            names.setOrientation(LinearLayout.VERTICAL);
            names.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(names, new LinearLayout.LayoutParams(0, dp(44), 1));
            TextView name = text(t.title, 13, Color.WHITE, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(name);
            TextView artist = text(t.artist, 11, 0xFF8D97AA, false);
            artist.setSingleLine(true);
            names.addView(artist);
            TextView duration = text(format(t.duration), 10, 0xFF8D97AA, true);
            row.addView(duration);
            row.setOnClickListener(v -> playIndex(index));
        }
    }

    private void chooseFiles() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(i, PICK_AUDIO);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_AUDIO || result != RESULT_OK || data == null) return;
        ArrayList<Uri> selected = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) selected.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) selected.add(data.getData());
        int imported = 0;
        for (int i = 0; i < selected.size(); i++) {
            try {
                Arquivos.importar(this, selected.get(i), i);
                imported++;
            } catch (Exception ignored) {}
        }
        loadLibrary();
        Toast.makeText(this, imported + " faixa(s) importada(s)", Toast.LENGTH_SHORT).show();
    }

    private void playIndex(int index) {
        if (index < 0 || index >= tracks.size()) return;
        current = index;
        Track t = tracks.get(index);
        send(PlayerService.ACTION_PLAY)
                .putExtra("path", t.file.getAbsolutePath())
                .putExtra("title", t.title)
                .putExtra("artist", t.artist)
                .putExtra("duration", t.duration)
                .send();
    }

    private IntentBuilder send(String action) { return new IntentBuilder(this, action); }

    private static class IntentBuilder {
        final Context context; final Intent intent;
        IntentBuilder(Context c, String a) { context = c; intent = new Intent(c, PlayerService.class).setAction(a); }
        IntentBuilder putExtra(String k, String v) { intent.putExtra(k, v); return this; }
        IntentBuilder putExtra(String k, long v) { intent.putExtra(k, v); return this; }
        IntentBuilder putExtra(String k, int v) { intent.putExtra(k, v); return this; }
        void send() { if (Build.VERSION.SDK_INT >= 26 && PlayerService.ACTION_PLAY.equals(intent.getAction())) ContextCompat.startForegroundService(context, intent); else context.startService(intent); }
    }

    private void requestAudioPermission() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQ_AUDIO && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
            Toast.makeText(this, "Visualizador de áudio ativado", Toast.LENGTH_SHORT).show();
    }

    private LinearLayout panel() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setBackground(round(0xE0181D2A, 22));
        return v;
    }
    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(radius)); d.setStroke(dp(1), 0x263D465A); return d;
    }
    private TextView text(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL)); return t;
    }
    private TextView control(String s) {
        TextView t = text(s, 25, Color.WHITE, true); t.setGravity(Gravity.CENTER);
        t.setBackground(round(0xFF293142, 30)); return t;
    }
    private LinearLayout.LayoutParams margin(int l, int top, int r, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(dp(l), dp(top), dp(r), dp(bottom)); return p;
    }
    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    private String format(long ms) { long s = Math.max(0, ms / 1000); return String.format(Locale.US, "%d:%02d", s / 60, s % 60); }
    private String stripExtension(String s) { int p = s.lastIndexOf('.'); return p > 0 ? s.substring(0, p) : s; }

    private static class Track {
        final File file; final String title, artist; final long duration;
        Track(File f, String t, String a, long d) { file=f; title=t; artist=a; duration=d; }
    }

    public static class VisualizerView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        public VisualizerView(Context c) { super(c); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            byte[] data = PlayerService.visualData;
            float w = getWidth(), h = getHeight(), center = h * 0.52f;
            int count = 48;
            float gap = dp(3), bar = (w - gap * (count - 1)) / count;
            for (int i = 0; i < count; i++) {
                float value = data == null || data.length == 0 ? 0.08f :
                        (Math.abs(data[(i * data.length / count) % data.length]) & 0xFF) / 128f;
                float level = Math.max(0.08f, Math.min(1f, value));
                float bh = Math.max(dp(4), level * h * 0.82f);
                int alpha = 150 + (int)(level * 105);
                paint.setColor(Color.argb(alpha, 255, 119 + (int)(level * 40), 68));
                float x = i * (bar + gap);
                canvas.drawRoundRect(x, center - bh / 2, x + bar, center + bh / 2, bar, bar, paint);
            }
        }
        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(ticker);
        try { unregisterReceiver(receiver); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
