package com.cosmerearchives.audiobookresearcher;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Plain ebook text split into words, with a word-trigram index for finding where a short
 * transcribed stretch of audio lands in the book. Pure Java so it can be tested off-device.
 */
final class ReadAlongText {
    /** A chapter starts at a character offset into {@link #text}. */
    static final class Chapter {
        final String title;
        final int start;
        Chapter(String title, int start) { this.title = title; this.start = start; }
    }

    final String text;
    final List<Chapter> chapters;
    final String[] words;      // normalized words
    final int[] wordStart;     // char offset of each word in text
    private long[] gramHash;  // sorted trigram hashes, built lazily
    private int[] gramPos;    // word index for each sorted hash

    ReadAlongText(String text, List<Chapter> chapters) {
        this.text = text;
        this.chapters = chapters == null || chapters.isEmpty()
            ? java.util.Collections.singletonList(new Chapter("Beginning", 0)) : chapters;
        ArrayList<String> found = new ArrayList<>();
        ArrayList<Integer> starts = new ArrayList<>();
        int i = 0, n = text.length();
        while (i < n) {
            while (i < n && !isWordChar(text.charAt(i))) i++;
            int s = i;
            while (i < n && (isWordChar(text.charAt(i)) || isInnerApostrophe(text, i))) i++;
            if (i > s) {
                String w = normalize(text.substring(s, i));
                if (!w.isEmpty()) { found.add(w); starts.add(s); }
            }
        }
        words = found.toArray(new String[0]);
        wordStart = new int[starts.size()];
        for (int k = 0; k < wordStart.length; k++) wordStart[k] = starts.get(k);
    }

    /** Builds the trigram index on first use; tokenizing alone is enough for lookups by position. */
    private synchronized void ensureIndex() {
        if (gramHash != null) return;
        int grams = Math.max(0, words.length - 2);
        long[] hashes = new long[grams];
        for (int k = 0; k < grams; k++) hashes[k] = trigram(words, k);
        Integer[] order = new Integer[grams];
        for (int k = 0; k < grams; k++) order[k] = k;
        Arrays.sort(order, (a, b) -> Long.compare(hashes[a], hashes[b]));
        long[] sortedHash = new long[grams];
        int[] sortedPos = new int[grams];
        for (int k = 0; k < grams; k++) { sortedHash[k] = hashes[order[k]]; sortedPos[k] = order[k]; }
        gramPos = sortedPos;
        gramHash = sortedHash;
    }

    int wordCount() { return words.length; }

    private static boolean isWordChar(char c) { return Character.isLetterOrDigit(c); }

    private static boolean isInnerApostrophe(String t, int i) {
        char c = t.charAt(i);
        return (c == '\'' || c == '’') && i + 1 < t.length() && i > 0
            && Character.isLetter(t.charAt(i + 1)) && Character.isLetter(t.charAt(i - 1));
    }

    /** Lowercase, strip accents and apostrophes so "Don’t" and "dont" match. */
    static String normalize(String raw) {
        String s = Normalizer.normalize(raw, Normalizer.Form.NFD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c);
        }
        return b.toString();
    }

    /** Splits transcribed speech into normalized words. */
    static String[] normalizeAll(List<String> raw) {
        ArrayList<String> out = new ArrayList<>();
        for (String r : raw) {
            String w = normalize(r);
            if (!w.isEmpty()) out.add(w);
        }
        return out.toArray(new String[0]);
    }

    static long trigram(String[] w, int i) {
        long h = 1125899906842597L;
        for (int k = i; k < i + 3; k++) {
            h = 31 * h + w[k].hashCode();
            h ^= (h >>> 29);
        }
        return h;
    }

    /** Word positions where the trigram occurs; empty if absent or more common than limit. */
    int[] lookup(long hash, int limit) {
        ensureIndex();
        int lo = lowerBound(hash);
        int hi = lo;
        while (hi < gramHash.length && gramHash[hi] == hash) {
            hi++;
            if (hi - lo > limit) return new int[0];
        }
        return Arrays.copyOfRange(gramPos, lo, hi);
    }

    private int lowerBound(long hash) {
        int lo = 0, hi = gramHash.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (gramHash[mid] < hash) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    /** Index of the word containing or following a character offset. */
    int wordAtChar(int offset) {
        int lo = 0, hi = wordStart.length - 1, best = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (wordStart[mid] <= offset) { best = mid; lo = mid + 1; } else hi = mid - 1;
        }
        return best;
    }

    int charAtWord(int word) {
        if (wordStart.length == 0) return 0;
        return wordStart[Math.max(0, Math.min(word, wordStart.length - 1))];
    }

    int chapterIndexAt(int charOffset) {
        int best = 0;
        for (int i = 0; i < chapters.size(); i++) {
            if (chapters.get(i).start <= charOffset) best = i; else break;
        }
        return best;
    }

    int chapterEnd(int index) {
        return index + 1 < chapters.size() ? chapters.get(index + 1).start : text.length();
    }
}
