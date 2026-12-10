package com.cosmerearchives.audiobookresearcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.LibVosk;
import org.vosk.LogLevel;
import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Background job that listens to sample windows of the audiobook with offline speech
 * recognition (Vosk) and aligns what it hears to the imported ebook. Windows near the
 * current playback position go first so read-along is useful within a minute or two;
 * the rest of the book fills in afterward. Progress survives restarts.
 */
public class ReadAlongSyncService extends Service {
    static final String ACTION_START = "com.cosmerearchives.audiobookresearcher.READALONG_SYNC";
    static final String ACTION_STOP = "com.cosmerearchives.audiobookresearcher.READALONG_STOP";
    static final String EXTRA_URI = "audioUri";
    private static final String CHANNEL = "readalong_sync";
    private static final int NOTIFICATION = 77;

    static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip";
    /** Seconds of audio recognized per sample window, and how far apart windows start. */
    static final long WINDOW_MS = 20_000, STEP_MS = 120_000;

    static volatile boolean running;
    static volatile String status = "";
    static volatile String runningUri;
    private volatile boolean stopRequested;
    private Thread worker;
    private PowerManager.WakeLock wakeLock;

    static void start(Context c, String audioUri) {
        Intent i = new Intent(c, ReadAlongSyncService.class).setAction(ACTION_START).putExtra(EXTRA_URI, audioUri);
        c.startForegroundService(i);
    }

    static void stop(Context c) {
        c.startService(new Intent(c, ReadAlongSyncService.class).setAction(ACTION_STOP));
    }

    static boolean modelReady(Context c) {
        return new File(modelDir(c), "READY").isFile();
    }

    private static File modelDir(Context c) { return new File(c.getFilesDir(), "vosk-model"); }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Ebook sync", NotificationManager.IMPORTANCE_LOW));
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION, notification("Preparing ebook sync"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(NOTIFICATION, notification("Preparing ebook sync"));
        if (ACTION_STOP.equals(action)) {
            stopRequested = true;
            if (worker == null) finish("Sync stopped");
            return START_NOT_STICKY;
        }
        String uri = intent == null ? null : intent.getStringExtra(EXTRA_URI);
        if (uri == null || running) return START_NOT_STICKY;
        running = true;
        runningUri = uri;
        stopRequested = false;
        PowerManager pm = getSystemService(PowerManager.class);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Codex:readalong");
        wakeLock.acquire(4 * 60 * 60 * 1000L);
        worker = new Thread(() -> {
            String result;
            try { result = sync(uri); }
            catch (Throwable t) { result = "Sync failed: " + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()); }
            String done = result;
            new android.os.Handler(getMainLooper()).post(() -> finish(done));
        }, "readalong-sync");
        worker.start();
        return START_NOT_STICKY;
    }

    private void finish(String message) {
        status = message;
        running = false;
        runningUri = null;
        worker = null;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void report(String message) {
        status = message;
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(message));
    }

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, ReadAlongActivity.class),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, ReadAlongSyncService.class).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Syncing ebook with audiobook")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build();
    }

    private String sync(String uri) throws Exception {
        ensureModel();
        if (stopRequested) return "Sync stopped";
        report("Reading ebook");
        ReadAlongText text = ReadAlongStore.text(this, uri);
        if (text == null) return "Import an EPUB first";
        ReadAlongStore.Timeline tl = ReadAlongStore.timeline(this, uri);
        if (tl.total <= 0) return "Couldn't read the audiobook's length";
        File dir = ReadAlongStore.dir(this, ReadAlongStore.key(this, uri));
        File progressFile = new File(dir, "progress.txt");
        int windows = (int) ((tl.total + STEP_MS - 1) / STEP_MS);
        boolean[] done = new boolean[windows];
        if (progressFile.isFile()) {
            String saved = ReadAlongStore.read(progressFile).trim();
            for (int i = 0; i < Math.min(windows, saved.length()); i++) done[i] = saved.charAt(i) == '1';
        }
        List<long[]> anchors = ReadAlongStore.readAnchors(new File(dir, "anchors.txt"));

        LibVosk.setLogLevel(LogLevel.WARNINGS);
        report("Loading speech model");
        try (Model model = new Model(new File(modelDir(this), "model").getAbsolutePath())) {
            int finished = 0;
            for (boolean d : done) if (d) finished++;
            while (!stopRequested) {
                int w = nextWindow(done, playheadOnTimeline(tl));
                if (w < 0) break;
                long start = w * STEP_MS;
                long[] where = tl.locate(start);
                int part = (int) where[0];
                long partStart = where[1];
                long partEnd = Math.min(tl.length[part], partStart + WINDOW_MS);
                if (partEnd - partStart >= 3000) {
                    List<String> words = new ArrayList<>();
                    List<Long> times = new ArrayList<>();
                    recognize(model, tl.parts[part], partStart, partEnd, tl.start[part], words, times);
                    String[] heard = ReadAlongText.normalizeAll(words);
                    if (heard.length == words.size()) {
                        long[] heardTimes = new long[times.size()];
                        for (int i = 0; i < heardTimes.length; i++) heardTimes[i] = times.get(i);
                        ReadAlongAligner.AnchorMap map = new ReadAlongAligner.AnchorMap(anchors, tl.total, text.wordCount());
                        int[] hint = map.searchHint(start);
                        List<long[]> found = ReadAlongAligner.alignWindow(text, heard, heardTimes, hint[0], hint[1]);
                        anchors.addAll(found);
                        ReadAlongStore.appendAnchors(this, uri, found);
                    }
                }
                done[w] = true;
                finished++;
                char[] bits = new char[windows];
                for (int i = 0; i < windows; i++) bits[i] = done[i] ? '1' : '0';
                ReadAlongStore.write(progressFile, new String(bits));
                report("Synced " + (100 * finished / windows) + "% of the audiobook");
            }
            if (stopRequested) return "Sync paused at " + (100 * finished / windows) + "%. Tap Sync to continue.";
        }
        int kept = new ReadAlongAligner.AnchorMap(anchors, tl.total, text.wordCount()).size();
        return kept > 0 ? "Sync complete" : "Sync finished but no text matched. Is this the right ebook?";
    }

    /** Current playback position on this book's timeline, or -1 if another book is playing. */
    private static long playheadOnTimeline(ReadAlongStore.Timeline tl) {
        PlaybackService p = PlaybackService.instance;
        if (p == null || p.player == null || tl.indexOf(p.uri) < 0) return -1;
        return tl.toTimeline(p.uri, p.position());
    }

    /** Unprocessed window nearest the playhead (within 20 minutes), else the earliest. */
    static int nextWindow(boolean[] done, long playhead) {
        if (playhead >= 0) {
            int here = (int) (playhead / STEP_MS);
            int reach = (int) (20 * 60_000 / STEP_MS);
            for (int d = 0; d <= reach; d++) {
                if (here + d < done.length && !done[here + d]) return here + d;
                if (here - d >= 0 && here - d < done.length && !done[here - d]) return here - d;
            }
        }
        for (int i = 0; i < done.length; i++) if (!done[i]) return i;
        return -1;
    }

    private void recognize(Model model, String partUri, long fromMs, long toMs, long partOffset,
                           List<String> words, List<Long> times) throws Exception {
        AudioWindowDecoder.Pcm pcm = AudioWindowDecoder.decode(this, partUri, fromMs, toMs);
        if (pcm.data.length == 0) return;
        try (Recognizer rec = new Recognizer(model, pcm.sampleRate)) {
            rec.setWords(true);
            int chunk = 8192;
            for (int off = 0; off < pcm.data.length && !stopRequested; off += chunk) {
                int len = Math.min(chunk, pcm.data.length - off);
                byte[] piece = off == 0 && len == pcm.data.length ? pcm.data : Arrays.copyOfRange(pcm.data, off, off + len);
                if (rec.acceptWaveForm(piece, len)) collect(rec.getResult(), partOffset + pcm.originMs, words, times);
            }
            collect(rec.getFinalResult(), partOffset + pcm.originMs, words, times);
        }
    }

    private static void collect(String json, long originMs, List<String> words, List<Long> times) {
        try {
            JSONArray result = new JSONObject(json).optJSONArray("result");
            if (result == null) return;
            for (int i = 0; i < result.length(); i++) {
                JSONObject w = result.getJSONObject(i);
                String word = w.optString("word");
                if (ReadAlongText.normalize(word).isEmpty()) continue;
                words.add(word);
                times.add(originMs + Math.round(w.optDouble("start") * 1000));
            }
        } catch (Exception ignored) {}
    }

    /** Downloads the ~40 MB English speech model once. */
    private void ensureModel() throws IOException {
        if (modelReady(this)) return;
        File target = modelDir(this);
        deleteTree(target);
        File zip = new File(getCacheDir(), "vosk-model.zip");
        report("Downloading speech model (about 40 MB, one time)");
        HttpURLConnection conn = (HttpURLConnection) new URL(MODEL_URL).openConnection();
        conn.setConnectTimeout(20_000);
        conn.setReadTimeout(60_000);
        try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(zip)) {
            long total = conn.getContentLengthLong(), got = 0;
            int lastPct = -1;
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                if (stopRequested) throw new IOException("Download canceled");
                out.write(buf, 0, r);
                got += r;
                int pct = total > 0 ? (int) (100 * got / total) : -1;
                if (pct != lastPct && pct % 5 == 0) { lastPct = pct; report("Downloading speech model: " + pct + "%"); }
            }
        } finally { conn.disconnect(); }
        report("Unpacking speech model");
        File model = new File(target, "model");
        model.mkdirs();
        String canonical = model.getCanonicalPath() + File.separator;
        try (ZipInputStream in = new ZipInputStream(new java.io.FileInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = in.getNextEntry()) != null) {
                String name = e.getName();
                int slash = name.indexOf('/');
                if (slash < 0) continue;
                name = name.substring(slash + 1); // drop the zip's top-level folder
                if (name.isEmpty()) continue;
                File f = new File(model, name);
                if (!f.getCanonicalPath().startsWith(canonical)) continue;
                if (e.isDirectory()) { f.mkdirs(); continue; }
                f.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(f)) {
                    int r;
                    while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                }
            }
        }
        zip.delete();
        if (!new File(model, "am").isDirectory()) throw new IOException("Speech model download was incomplete");
        new File(target, "READY").createNewFile();
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    @Override public void onDestroy() {
        stopRequested = true;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }
}
