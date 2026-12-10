package com.cosmerearchives.audiobookresearcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Gap-tolerant alignment of transcribed audio to ebook text.
 *
 * A short window of recognized words is placed in the book by voting on word-trigram
 * matches, then matched word by word with a longest-common-subsequence pass. Only runs of
 * at least two consecutive matching words become anchors, so dropped speaker tags, sound
 * effects, music, mangled names and rewritten lines (as in GraphicAudio productions) simply
 * produce no anchors instead of wrong ones. Between anchors, {@link AnchorMap} interpolates.
 */
final class ReadAlongAligner {
    private ReadAlongAligner() {}

    /** Trigrams that occur more often than this in the book carry no location signal. */
    private static final int COMMON_GRAM_LIMIT = 40;
    private static final int BUCKET = 8;
    private static final int SLACK = 30;

    /**
     * @param heard      normalized recognized words in order
     * @param heardTimes timeline position (ms) of each heard word
     * @param expected   word index we expect this window near, or -1 if unknown
     * @param radius     how far from expected to accept a match, or -1 for anywhere
     * @return anchors as {timeMs, bookWordIndex}, in time order
     */
    static List<long[]> alignWindow(ReadAlongText book, String[] heard, long[] heardTimes,
                                    int expected, int radius) {
        List<long[]> anchors = new ArrayList<>();
        int h = heard.length;
        if (h < 4 || book.wordCount() < 4) return anchors;

        HashMap<Integer, Integer> votes = new HashMap<>();
        HashMap<Integer, List<Integer>> diags = new HashMap<>();
        for (int i = 0; i + 2 < h; i++) {
            int[] hits = book.lookup(ReadAlongText.trigram(heard, i), COMMON_GRAM_LIMIT);
            for (int p : hits) {
                if (expected >= 0 && radius >= 0 && Math.abs(p - expected) > radius) continue;
                int d = p - i;
                int b = Math.floorDiv(d, BUCKET);
                votes.merge(b, 1, Integer::sum);
                diags.computeIfAbsent(b, k -> new ArrayList<>()).add(d);
            }
        }
        if (votes.isEmpty()) return anchors;

        int bestBucket = 0, bestScore = 0;
        for (int b : votes.keySet()) {
            int score = score(votes, b);
            if (score > bestScore) { bestScore = score; bestBucket = b; }
        }
        int second = 0;
        for (int b : votes.keySet()) {
            if (Math.abs(b - bestBucket) > 2) second = Math.max(second, score(votes, b));
        }
        if (bestScore < 3) return anchors;
        if (second >= 3 && bestScore < second * 2) return anchors; // ambiguous (repeated passage)

        ArrayList<Integer> near = new ArrayList<>();
        for (int b = bestBucket - 1; b <= bestBucket + 1; b++) {
            List<Integer> ds = diags.get(b);
            if (ds != null) near.addAll(ds);
        }
        int[] sorted = near.stream().mapToInt(Integer::intValue).toArray();
        Arrays.sort(sorted);
        int center = sorted[sorted.length / 2];

        int lo = Math.max(0, center - SLACK);
        int hi = Math.min(book.wordCount(), center + h + SLACK);
        if (hi <= lo) return anchors;
        int[][] pairs = lcs(heard, book.words, lo, hi);

        // Keep only matches that sit in a run of 2+ consecutive words on both sides.
        for (int k = 0; k < pairs.length; k++) {
            boolean prev = k > 0 && pairs[k - 1][0] == pairs[k][0] - 1 && pairs[k - 1][1] == pairs[k][1] - 1;
            boolean next = k + 1 < pairs.length && pairs[k + 1][0] == pairs[k][0] + 1 && pairs[k + 1][1] == pairs[k][1] + 1;
            if (prev || next) anchors.add(new long[]{heardTimes[pairs[k][0]], pairs[k][1]});
        }
        return anchors;
    }

    private static int score(Map<Integer, Integer> votes, int b) {
        return votes.getOrDefault(b - 1, 0) + votes.getOrDefault(b, 0) + votes.getOrDefault(b + 1, 0);
    }

    /** Matched (heardIndex, bookIndex) pairs of a longest common subsequence. */
    private static int[][] lcs(String[] a, String[] book, int lo, int hi) {
        int n = a.length, m = hi - lo;
        int[][] t = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            for (int j = m - 1; j >= 0; j--) {
                t[i][j] = a[i].equals(book[lo + j]) ? t[i + 1][j + 1] + 1 : Math.max(t[i + 1][j], t[i][j + 1]);
            }
        }
        ArrayList<int[]> out = new ArrayList<>();
        int i = 0, j = 0;
        while (i < n && j < m) {
            if (a[i].equals(book[lo + j])) { out.add(new int[]{i, lo + j}); i++; j++; }
            else if (t[i + 1][j] >= t[i][j + 1]) i++;
            else j++;
        }
        return out.toArray(new int[0][]);
    }

    /** Monotonic time-to-word mapping built from anchors, interpolating between them. */
    static final class AnchorMap {
        final long totalMs;
        final int totalWords;
        final long[] times;
        final int[] words;

        AnchorMap(List<long[]> raw, long totalMs, int totalWords) {
            this.totalMs = Math.max(1, totalMs);
            this.totalWords = Math.max(1, totalWords);
            long[][] sorted = raw.toArray(new long[0][]);
            Arrays.sort(sorted, (x, y) -> x[0] != y[0] ? Long.compare(x[0], y[0]) : Long.compare(x[1], y[1]));
            ArrayList<long[]> unique = new ArrayList<>();
            for (long[] a : sorted) {
                if (unique.isEmpty() || unique.get(unique.size() - 1)[0] < a[0]) unique.add(a);
            }
            sorted = unique.toArray(new long[0][]);
            // Longest strictly increasing run of word indexes over time drops stray anchors.
            int n = sorted.length;
            int[] tail = new int[n], prev = new int[n];
            int len = 0;
            for (int i = 0; i < n; i++) {
                long w = sorted[i][1];
                int lo = 0, hi = len;
                while (lo < hi) {
                    int mid = (lo + hi) >>> 1;
                    if (sorted[tail[mid]][1] < w) lo = mid + 1; else hi = mid;
                }
                prev[i] = lo > 0 ? tail[lo - 1] : -1;
                tail[lo] = i;
                if (lo == len) len++;
            }
            times = new long[len];
            words = new int[len];
            for (int k = len - 1, i = len > 0 ? tail[len - 1] : -1; k >= 0; k--, i = prev[i]) {
                times[k] = sorted[i][0];
                words[k] = (int) sorted[i][1];
            }
        }

        int size() { return times.length; }

        /** Book word index being read at a timeline position. */
        double wordAt(long ms) {
            int i = upper(ms); // first anchor with time > ms
            long t0 = i == 0 ? 0 : times[i - 1];
            double w0 = i == 0 ? 0 : words[i - 1];
            long t1 = i == times.length ? totalMs : times[i];
            double w1 = i == times.length ? totalWords : words[i];
            if (t1 <= t0) return w0;
            double f = Math.max(0, Math.min(1, (ms - t0) / (double) (t1 - t0)));
            return w0 + f * (w1 - w0);
        }

        /** Timeline position where a book word is read. */
        long timeAt(int word) {
            int lo = 0, hi = words.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (words[mid] <= word) lo = mid + 1; else hi = mid;
            }
            long t0 = lo == 0 ? 0 : times[lo - 1];
            double w0 = lo == 0 ? 0 : words[lo - 1];
            long t1 = lo == words.length ? totalMs : times[lo];
            double w1 = lo == words.length ? totalWords : words[lo];
            if (w1 <= w0) return t0;
            return t0 + Math.round((word - w0) / (w1 - w0) * (t1 - t0));
        }

        /** Distance in ms from a position to the closest anchor, or MAX_VALUE without anchors. */
        long gapAt(long ms) {
            if (times.length == 0) return Long.MAX_VALUE;
            int i = upper(ms);
            long best = Long.MAX_VALUE;
            if (i < times.length) best = times[i] - ms;
            if (i > 0) best = Math.min(best, ms - times[i - 1]);
            return best;
        }

        /** Search window for aligning audio near a position: {expectedWord, radius} or {-1,-1}. */
        int[] searchHint(long ms) {
            long gap = gapAt(ms);
            if (gap == Long.MAX_VALUE) return new int[]{-1, -1};
            double wordsPerMs = totalWords / (double) totalMs;
            long radius = Math.max(3000, Math.round(gap * wordsPerMs * 0.6));
            if (radius > totalWords / 2) return new int[]{-1, -1};
            return new int[]{(int) Math.round(wordAt(ms)), (int) radius};
        }

        private int upper(long ms) {
            int lo = 0, hi = times.length;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                if (times[mid] <= ms) lo = mid + 1; else hi = mid;
            }
            return lo;
        }
    }
}
