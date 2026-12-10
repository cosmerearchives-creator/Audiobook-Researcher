package com.cosmerearchives.audiobookresearcher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Simulates a GraphicAudio-style production against a synthetic book. */
public class ReadAlongAlignerTest {
    private static final long MS_PER_WORD = 400;
    private static final List<String> NAMES = Arrays.asList("kaladin", "shallan", "dalinar", "adolin");

    private static ReadAlongText book(Random r, int count) {
        String[] common = ("the a and of to he she it was in that his her said with for on at as but they you "
            + "not had be from by this have i what were we there all one so up out them into").split(" ");
        String[] rare = new String[3000];
        for (int i = 0; i < rare.length; i++) {
            StringBuilder b = new StringBuilder();
            int len = 4 + r.nextInt(5);
            for (int k = 0; k < len; k++) b.append((char) ('a' + r.nextInt(26)));
            rare[i] = b.toString();
        }
        StringBuilder t = new StringBuilder();
        for (int i = 0; i < count; i++) {
            double x = r.nextDouble();
            String w = x < 0.5 ? common[(int) Math.abs(r.nextGaussian() * 8) % common.length]
                : x < 0.53 ? NAMES.get(r.nextInt(4)) : rare[(int) (Math.pow(r.nextDouble(), 2) * rare.length)];
            t.append(w).append(i % 15 == 14 ? ". " : " ");
        }
        return new ReadAlongText(t.toString(), null);
    }

    @Test public void alignsDespiteDroppedTagsNamesErrorsAndSoundEffects() {
        Random r = new Random(7);
        int total = 100_000;
        ReadAlongText book = book(r, total);
        long totalMs = total * MS_PER_WORD;
        String[] noise = {"the", "and", "boom", "crash", "a", "of"};
        List<long[]> anchors = new ArrayList<>();
        int bad = 0;
        for (long start = 0; start < totalMs; start += 120_000) {
            List<String> heard = new ArrayList<>();
            List<Long> times = new ArrayList<>();
            int first = (int) (start / MS_PER_WORD);
            for (int k = first; k < Math.min(total, first + 50); k++) {
                String w = book.words[k];
                if (w.equals("said") && r.nextDouble() < 0.9) { k++; continue; } // "he said" dropped
                if (NAMES.contains(w)) w = "cold";                               // names misheard
                if (r.nextDouble() < 0.25) w = noise[r.nextInt(noise.length)];  // recognition errors
                if (r.nextDouble() < 0.05) { heard.add("boom"); times.add(k * MS_PER_WORD); } // sound effect
                heard.add(w);
                times.add(k * MS_PER_WORD);
            }
            ReadAlongAligner.AnchorMap map = new ReadAlongAligner.AnchorMap(anchors, totalMs, total);
            int[] hint = map.searchHint(start);
            long[] t = times.stream().mapToLong(Long::longValue).toArray();
            List<long[]> found = ReadAlongAligner.alignWindow(book, heard.toArray(new String[0]), t, hint[0], hint[1]);
            for (long[] a : found) if (Math.abs(a[1] - a[0] / MS_PER_WORD) > 2) bad++;
            anchors.addAll(found);
        }
        ReadAlongAligner.AnchorMap map = new ReadAlongAligner.AnchorMap(anchors, totalMs, total);
        assertTrue("anchors " + map.size(), map.size() > 5000);
        assertTrue("bad anchors " + bad, bad < anchors.size() / 100);
        double worst = 0;
        for (long ms = 0; ms < totalMs; ms += 7_000) worst = Math.max(worst, Math.abs(map.wordAt(ms) - ms / (double) MS_PER_WORD));
        assertTrue("worst interpolation error " + worst, worst < 60);
        assertEquals(50_000 * MS_PER_WORD, map.timeAt(50_000), 5 * MS_PER_WORD);
    }

    @Test public void unrelatedAudioProducesNoAnchors() {
        Random r = new Random(3);
        ReadAlongText book = book(r, 20_000);
        String[] heard = new String[60];
        long[] times = new long[60];
        for (int i = 0; i < heard.length; i++) { heard[i] = "zzz" + r.nextInt(500); times[i] = i * 400L; }
        assertTrue(ReadAlongAligner.alignWindow(book, heard, times, -1, -1).isEmpty());
    }

    @Test public void interpolatesBetweenAnchors() {
        List<long[]> anchors = new ArrayList<>();
        anchors.add(new long[]{10_000, 100});
        anchors.add(new long[]{20_000, 300});
        anchors.add(new long[]{15_000, 5000}); // stray, breaks monotonic order
        ReadAlongAligner.AnchorMap map = new ReadAlongAligner.AnchorMap(anchors, 100_000, 1000);
        assertEquals(2, map.size());
        assertEquals(200, map.wordAt(15_000), 0.01);
        assertEquals(15_000, map.timeAt(200));
    }
}
