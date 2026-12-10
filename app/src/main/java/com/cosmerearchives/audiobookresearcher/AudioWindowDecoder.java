package com.cosmerearchives.audiobookresearcher;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Decodes a short stretch of an audiobook file to mono 16-bit PCM for speech recognition. */
final class AudioWindowDecoder {
    static final class Pcm {
        final byte[] data;      // little-endian 16-bit mono
        final int sampleRate;
        final long originMs;    // file position of the first sample
        Pcm(byte[] data, int sampleRate, long originMs) {
            this.data = data; this.sampleRate = sampleRate; this.originMs = originMs;
        }
    }

    private AudioWindowDecoder() {}

    static Pcm decode(Context c, String uri, long startMs, long endMs) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(c, Uri.parse(uri), null);
            int track = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { track = i; format = f; break; }
            }
            if (track < 0) throw new IOException("No audio track");
            extractor.selectTrack(track);
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();

            long startUs = startMs * 1000, endUs = endMs * 1000;
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            int channels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT) ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            int rate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE) ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int encoding = AudioFormat.ENCODING_PCM_16BIT;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            long originUs = -1;
            boolean inputDone = false, outputDone = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int idle = 0;
            while (!outputDone) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        int size = buf == null ? -1 : extractor.readSampleData(buf, 0);
                        long t = extractor.getSampleTime();
                        if (size < 0 || t > endUs) {
                            codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(in, 0, size, t, 0);
                            extractor.advance();
                        }
                    }
                }
                int outIndex = codec.dequeueOutputBuffer(info, 10_000);
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = codec.getOutputFormat();
                    if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) encoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING);
                } else if (outIndex >= 0) {
                    idle = 0;
                    ByteBuffer buf = codec.getOutputBuffer(outIndex);
                    if (buf != null && info.size > 0 && info.presentationTimeUs + 50_000 >= startUs && info.presentationTimeUs < endUs) {
                        if (originUs < 0) originUs = info.presentationTimeUs;
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        appendMono(buf.slice().order(ByteOrder.nativeOrder()), channels, encoding, out);
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || info.presentationTimeUs >= endUs) outputDone = true;
                } else if (inputDone && ++idle > 200) {
                    outputDone = true; // decoder stalled after end of input
                }
            }
            return new Pcm(out.toByteArray(), rate, originUs < 0 ? startMs : originUs / 1000);
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) {}
                codec.release();
            }
            extractor.release();
        }
    }

    private static void appendMono(ByteBuffer pcm, int channels, int encoding, ByteArrayOutputStream out) {
        channels = Math.max(1, channels);
        boolean isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT;
        int bytesPerSample = isFloat ? 4 : 2;
        int frames = pcm.remaining() / (bytesPerSample * channels);
        byte[] mono = new byte[frames * 2];
        for (int f = 0; f < frames; f++) {
            float sum = 0;
            for (int ch = 0; ch < channels; ch++) {
                sum += isFloat ? pcm.getFloat() * 32767f : pcm.getShort();
            }
            int v = Math.round(sum / channels);
            v = Math.max(-32768, Math.min(32767, v));
            mono[2 * f] = (byte) v;
            mono[2 * f + 1] = (byte) (v >> 8);
        }
        out.write(mono, 0, mono.length);
    }
}
