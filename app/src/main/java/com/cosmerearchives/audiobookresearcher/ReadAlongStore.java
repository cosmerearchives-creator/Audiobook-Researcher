package com.cosmerearchives.audiobookresearcher;

import android.content.Context;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Where an audiobook's companion ebook, its audio timeline and its sync anchors live.
 * A multi-file book (a custom group in the library) shares one ebook and one timeline
 * spanning all of its parts in order.
 */
final class ReadAlongStore {
    private ReadAlongStore() {}

    /** The book's audio parts laid end to end. */
    static final class Timeline {
        final String[] parts;
        final long[] start;
        final long[] length;
        final long total;
        Timeline(String[] parts, long[] length) {
            this.parts = parts; this.length = length;
            start = new long[parts.length];
            long t = 0;
            for (int i = 0; i < parts.length; i++) { start[i] = t; t += length[i]; }
            total = t;
        }
        int indexOf(String uri) {
            for (int i = 0; i < parts.length; i++) if (parts[i].equals(uri)) return i;
            return -1;
        }
        long toTimeline(String uri, long positionMs) {
            int i = indexOf(uri);
            return i < 0 ? positionMs : start[i] + positionMs;
        }
        /** {partIndex, offsetMs} for a timeline position. */
        long[] locate(long ms) {
            int i = parts.length - 1;
            while (i > 0 && start[i] > ms) i--;
            return new long[]{i, Math.max(0, Math.min(ms - start[i], length[i]))};
        }
    }

    /** Where a note or the playhead sits in the book. */
    static final class Location {
        final double percent;      // 0..100
        final String chapter;      // "" when unknown
        final int charOffset;      // -1 without an ebook
        final boolean fromText;    // percent came from synced ebook text
        Location(double percent, String chapter, int charOffset, boolean fromText) {
            this.percent = percent; this.chapter = chapter; this.charOffset = charOffset; this.fromText = fromText;
        }
        String label() {
            String p = String.format(Locale.US, "%d%%", (int) Math.floor(percent));
            return chapter.isEmpty() ? p : p + "  •  " + chapter;
        }
    }

    static String key(Context c, String uri) {
        JSONObject group = BookOrganizer.groupFor(c, uri);
        if (group != null && !group.optString("id").isEmpty()) {
            String key = "group:" + group.optString("id");
            // Keep an ebook that was imported on a single file before it was recognised as a part.
            if (group.optBoolean("auto") && !new File(dir(c, key), "text.txt").isFile()
                    && new File(dir(c, uri), "text.txt").isFile()) return uri;
            return key;
        }
        return uri;
    }

    static File dir(Context c, String key) {
        File d = new File(new File(c.getFilesDir(), "readalong"), sha1(key));
        d.mkdirs();
        return d;
    }

    static boolean hasEbook(Context c, String uri) {
        return new File(dir(c, key(c, uri)), "text.txt").isFile();
    }

    static String ebookTitle(Context c, String uri) {
        try { return new JSONObject(read(new File(dir(c, key(c, uri)), "meta.json"))).optString("title", ""); }
        catch (Exception e) { return ""; }
    }

    /** Copies and parses an EPUB for this audiobook, replacing any earlier one and its sync. */
    static EpubText importEpub(Context c, String audioUri, Uri epub) throws IOException {
        File d = dir(c, key(c, audioUri));
        File copy = new File(d, "book.epub.tmp");
        try (InputStream in = c.getContentResolver().openInputStream(epub);
             OutputStream out = new FileOutputStream(copy)) {
            if (in == null) throw new IOException("Couldn't open that file");
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        }
        EpubText book;
        try { book = EpubText.read(copy); }
        catch (IOException e) { copy.delete(); throw e; }
        if (book.text.length() < 200) { copy.delete(); throw new IOException("No readable text found in that EPUB"); }
        new File(d, "anchors.txt").delete();
        new File(d, "progress.txt").delete();
        copy.renameTo(new File(d, "book.epub"));
        write(new File(d, "text.txt"), book.text);
        JSONArray chapters = new JSONArray();
        try {
            for (ReadAlongText.Chapter ch : book.chapters)
                chapters.put(new JSONObject().put("title", ch.title).put("start", ch.start));
            write(new File(d, "chapters.json"), chapters.toString());
            write(new File(d, "meta.json"), new JSONObject().put("title", book.title).toString());
        } catch (org.json.JSONException e) { throw new IOException(e); }
        synchronized (ReadAlongStore.class) { cachedTextKey = null; cachedText = null; cachedMapKey = null; }
        return book;
    }

    private static String cachedTextKey;
    private static ReadAlongText cachedText;

    /** Parsed and indexed ebook text, or null if none was imported. Slow the first time: call off the UI thread. */
    static synchronized ReadAlongText text(Context c, String uri) {
        String key = key(c, uri);
        if (key.equals(cachedTextKey) && cachedText != null) return cachedText;
        File d = dir(c, key);
        File t = new File(d, "text.txt");
        if (!t.isFile()) return null;
        try {
            String text = read(t);
            List<ReadAlongText.Chapter> chapters = new ArrayList<>();
            JSONArray arr = new JSONArray(read(new File(d, "chapters.json")));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                chapters.add(new ReadAlongText.Chapter(o.optString("title"), o.optInt("start")));
            }
            cachedText = new ReadAlongText(text, chapters);
            cachedTextKey = key;
            return cachedText;
        } catch (Exception e) { return null; }
    }

    /** Audio parts in play order with their lengths, cached after the first lookup. */
    static Timeline timeline(Context c, String uri) {
        String[] parts;
        JSONObject group = BookOrganizer.groupFor(c, uri);
        JSONArray groupParts = group == null ? null : group.optJSONArray("parts");
        if (groupParts != null && groupParts.length() > 0) {
            parts = new String[groupParts.length()];
            for (int i = 0; i < parts.length; i++) parts[i] = groupParts.optString(i);
        } else parts = new String[]{uri};

        File cache = new File(dir(c, key(c, uri)), "timeline.json");
        JSONObject known = new JSONObject();
        try { if (cache.isFile()) known = new JSONObject(read(cache)); } catch (Exception ignored) {}
        long[] length = new long[parts.length];
        boolean changed = false;
        for (int i = 0; i < parts.length; i++) {
            long ms = known.optLong(parts[i], 0);
            if (ms <= 0) {
                ms = durationOf(c, parts[i]);
                try { known.put(parts[i], ms); } catch (Exception ignored) {}
                changed = true;
            }
            length[i] = ms;
        }
        if (changed) try { write(cache, known.toString()); } catch (IOException ignored) {}
        return new Timeline(parts, length);
    }

    private static long durationOf(Context c, String uri) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(c, Uri.parse(uri));
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try { mmr.release(); } catch (Exception ignored) {}
        }
    }

    private static String cachedMapKey;
    private static long cachedMapStamp;
    private static ReadAlongAligner.AnchorMap cachedMap;

    /** Interpolating time-to-text map from saved anchors (empty map if not synced yet). */
    static synchronized ReadAlongAligner.AnchorMap anchors(Context c, String uri, Timeline timeline, ReadAlongText text) {
        String key = key(c, uri);
        File f = new File(dir(c, key), "anchors.txt");
        long stamp = f.isFile() ? f.length() * 31 + f.lastModified() : 0;
        if (key.equals(cachedMapKey) && stamp == cachedMapStamp && cachedMap != null
            && cachedMap.totalWords == Math.max(1, text.wordCount())) return cachedMap;
        cachedMap = new ReadAlongAligner.AnchorMap(readAnchors(f), timeline.total, text.wordCount());
        cachedMapKey = key;
        cachedMapStamp = stamp;
        return cachedMap;
    }

    static List<long[]> readAnchors(File f) {
        List<long[]> out = new ArrayList<>();
        if (!f.isFile()) return out;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int sp = line.indexOf(' ');
                if (sp <= 0) continue;
                try { out.add(new long[]{Long.parseLong(line.substring(0, sp)), Long.parseLong(line.substring(sp + 1).trim())}); }
                catch (NumberFormatException ignored) {}
            }
        } catch (IOException ignored) {}
        return out;
    }

    static void appendAnchors(Context c, String uri, List<long[]> anchors) throws IOException {
        if (anchors.isEmpty()) return;
        StringBuilder b = new StringBuilder();
        for (long[] a : anchors) b.append(a[0]).append(' ').append(a[1]).append('\n');
        try (FileWriter w = new FileWriter(new File(dir(c, key(c, uri)), "anchors.txt"), true)) { w.write(b.toString()); }
    }

    /**
     * Percentage and chapter for a position in one audio part. Uses the synced ebook when
     * there is one; otherwise falls back to audio time and, for multi-file books, the part title.
     */
    static Location describe(Context c, String partUri, long positionMs) {
        Timeline tl = timeline(c, partUri);
        long at = tl.toTimeline(partUri, positionMs);
        ReadAlongText text = text(c, partUri);
        if (text != null && text.wordCount() > 0 && tl.total > 0) {
            ReadAlongAligner.AnchorMap map = anchors(c, partUri, tl, text);
            double word = map.wordAt(at);
            int offset = text.charAtWord((int) Math.round(word));
            String chapter = text.chapters.get(text.chapterIndexAt(offset)).title;
            return new Location(100.0 * word / text.wordCount(), chapter, offset, map.size() > 0);
        }
        double percent = tl.total > 0 ? 100.0 * at / tl.total : 0;
        String chapter = tl.parts.length > 1 ? titleFor(c, partUri) : "";
        return new Location(percent, chapter, -1, false);
    }

    /** Library title for an audio file. */
    static String titleFor(Context c, String uri) {
        try {
            JSONArray books = new JSONArray(c.getSharedPreferences("library", 0).getString("books", "[]"));
            for (int i = 0; i < books.length(); i++) {
                JSONObject b = books.optJSONObject(i);
                if (b != null && uri.equals(b.optString("uri"))) return b.optString("title", "");
            }
        } catch (Exception ignored) {}
        return "";
    }

    static String read(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] all = new byte[(int) f.length()];
            int off = 0, r;
            while (off < all.length && (r = in.read(all, off, all.length - off)) > 0) off += r;
            return new String(all, 0, off, StandardCharsets.UTF_8);
        }
    }

    static void write(File f, String s) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(s.getBytes(StandardCharsets.UTF_8)); }
        if (!tmp.renameTo(f)) throw new IOException("Couldn't save " + f.getName());
    }

    private static String sha1(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : h) b.append(String.format(Locale.US, "%02x", x));
            return b.toString();
        } catch (Exception e) { return Integer.toHexString(s.hashCode()); }
    }
}
