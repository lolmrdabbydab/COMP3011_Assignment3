/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.io.File;
import java.io.IOException;
import java.nio.Buffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber;

/**
 * Reads the media's audio ahead of playback, independently of the playback decoder, as reproducible windows.
 *
 * <p>Windows sit on a 12 s grid, but each cut moves to the quietest 300 ms within 2 s of its grid line, so cuts land
 * in natural pauses where possible; each upload adds 1 s of overlap either side.
 *
 * <p>Reproducible bytes (what lets the server cache by content hash): every decode opens a FRESH decoder, seeks to 1 s
 * before the range and reads forward, so each read of a window performs exactly the same steps. Measured: a decoder
 * reused after reading elsewhere differed by ±1 on ~6% of samples for some AAC streams (decoder state carried across
 * seeks), while a fresh decoder was identical every time; FFmpeg's resampler also carries state, hence
 * {@link SpeechResampler}. Reopening per read also means a removed drive is simply retried until it returns. Not
 * thread-safe: confined to the subtitle scheduler thread.
 */
public final class AudioWindowReader implements WindowSource {

    // -= Variables =-
    static final long GRID_US = 12_000_000L;
    static final long CUT_SEARCH_US = 2_000_000L;
    static final long QUIET_SPAN_US = 300_000L;
    static final long OVERLAP_US = 1_000_000L;
    // Samples decoded straight after a seek are discarded, so decoder warm-up can't change window bytes
    private static final long PREROLL_US = 1_000_000L;
    private static final long ENERGY_BLOCK_US = 50_000L;

    private final File media;
    private final int sampleRate;
    private final int channels;
    private final long durationUs;
    private final int windowCount;
    private final Map<Integer, Long> cutCache = new HashMap<>();

    // -= Constructors =-
    /**
     * Opens the media for audio-only reading.
     *
     * @param media the media file
     * @throws IOException if the file can't be opened
     */
    public AudioWindowReader(File media) throws IOException {
        this.media = media;
        try (FFmpegFrameGrabber grabber = openDecoder()) {
            sampleRate = grabber.getSampleRate();
            channels = grabber.getAudioChannels();
            durationUs = grabber.getLengthInTime();
            windowCount = grabber.hasAudio() && durationUs > 0 ? countWindows(durationUs) : 0;
        } catch (FrameGrabber.Exception e) {
            throw new IOException("Cannot read " + media.getName() + " for subtitles: " + e.getMessage(), e);
        }
    }

    // -= Functions =-
    @Override
    public int windowCount() {
        return windowCount;
    }

    // Grid guess first, then nudged by one when a quiet-point cut moved the boundary past the playhead
    @Override
    public int indexAt(long mediaUs) throws IOException {
        int index = (int) Math.max(0, Math.min(windowCount - 1, mediaUs / GRID_US));
        if (index > 0 && mediaUs < cutBefore(index)) {
            return index - 1;
        }
        if (index + 1 < windowCount && mediaUs >= cutBefore(index + 1)) {
            return index + 1;
        }
        return index;
    }

    @Override
    public AudioWindow read(int index) throws IOException {
        long coreStart = cutBefore(index);
        long coreEnd = cutBefore(index + 1);
        long audioStart = Math.max(0, coreStart - OVERLAP_US);
        long audioEnd = Math.min(durationUs, coreEnd + OVERLAP_US);
        short[] mono16k = SpeechResampler.toMono16k(decode(audioStart, audioEnd), channels, sampleRate);
        return new AudioWindow(index, coreStart, coreEnd, audioStart,
                WavEncoder.encodeMono16(mono16k, SpeechResampler.OUTPUT_RATE));
    }

    // Nothing stays open between reads, so there is nothing to release
    @Override
    public void close() {
    }

    // A short final remainder joins the previous window rather than becoming a tiny upload
    static int countWindows(long durationUs) {
        int count = (int) Math.max(1, (durationUs + GRID_US - 1) / GRID_US);
        long remainder = durationUs - (count - 1) * GRID_US;
        return count > 1 && remainder < CUT_SEARCH_US + OVERLAP_US ? count - 1 : count;
    }

    // Cut k sits at the quietest moment near grid line k; computed once per window from the audio itself
    private long cutBefore(int index) throws IOException {
        if (index <= 0) {
            return 0;
        }
        if (index >= windowCount) {
            return durationUs;
        }
        Long cached = cutCache.get(index);
        if (cached != null) {
            return cached;
        }
        long cut = quietestPointNear(index * GRID_US);
        cutCache.put(index, cut);
        return cut;
    }

    // Sliding sum of 50 ms block energies; ties keep the earliest span, so the choice is deterministic
    private long quietestPointNear(long gridUs) throws IOException {
        long searchStart = Math.max(0, gridUs - CUT_SEARCH_US);
        long searchEnd = Math.min(durationUs, gridUs + CUT_SEARCH_US);
        short[] samples = decode(searchStart, searchEnd);
        int blockFrames = (int) (sampleRate * ENERGY_BLOCK_US / 1_000_000);
        int blocks = samples.length / channels / blockFrames;
        int spanBlocks = (int) (QUIET_SPAN_US / ENERGY_BLOCK_US);
        if (blocks < spanBlocks) {
            return gridUs;
        }
        double[] energy = new double[blocks];
        for (int i = 0; i < blocks * blockFrames * channels; i++) {
            energy[i / (blockFrames * channels)] += (double) samples[i] * samples[i];
        }
        int bestBlock = 0;
        double bestEnergy = Double.MAX_VALUE;
        for (int b = 0; b + spanBlocks <= blocks; b++) {
            double sum = 0;
            for (int j = 0; j < spanBlocks; j++) {
                sum += energy[b + j];
            }
            if (sum < bestEnergy) {
                bestEnergy = sum;
                bestBlock = b;
            }
        }
        return searchStart + bestBlock * ENERGY_BLOCK_US + QUIET_SPAN_US / 2;
    }

    // Interleaved native-rate samples whose absolute sample index lies in [fromUs, toUs); fresh decoder every time
    private short[] decode(long fromUs, long toUs) throws IOException {
        long firstSample = toSampleIndex(fromUs);
        long endSample = toSampleIndex(toUs);
        short[] out = new short[(int) Math.max(0, (endSample - firstSample) * channels)];
        int written = 0;
        try (FFmpegFrameGrabber grabber = openDecoder()) {
            grabber.setAudioTimestamp(Math.max(0, fromUs - PREROLL_US));
            Frame frame;
            while (written < out.length && (frame = grabber.grabSamples()) != null) {
                if (frame.samples == null) {
                    continue;
                }
                written = copyInRange(frame, firstSample, endSample, out, written);
            }
        } catch (FrameGrabber.Exception e) {
            throw new IOException("Cannot read audio for subtitles: " + e.getMessage(), e);
        }
        if (written == out.length) {
            return out;
        }
        // A pulled drive looks like end of file to FFmpeg: never upload the cut-short audio as a whole window
        if (!media.canRead()) {
            throw new IOException("Media was lost while reading audio for subtitles: " + media.getName());
        }
        return Arrays.copyOf(out, written);
    }

    // Handles packed (one buffer) and planar (one buffer per channel) sample layouts
    private int copyInRange(Frame frame, long firstSample, long endSample, short[] out, int written) {
        Buffer[] buffers = frame.samples;
        boolean planar = buffers.length > 1;
        ShortBuffer first = (ShortBuffer) buffers[0];
        int frames = planar ? first.remaining() : first.remaining() / channels;
        long sampleIndex = toSampleIndex(frame.timestamp);
        for (int f = 0; f < frames; f++, sampleIndex++) {
            if (sampleIndex < firstSample) {
                continue;
            }
            if (sampleIndex >= endSample || written >= out.length) {
                break;
            }
            for (int c = 0; c < channels; c++) {
                ShortBuffer source = (ShortBuffer) buffers[planar ? c : 0];
                out[written++] = source.get(source.position() + (planar ? f : f * channels + c));
            }
        }
        return written;
    }

    private long toSampleIndex(long us) {
        return Math.round(us * (double) sampleRate / 1_000_000);
    }

    // Audio-only reading at the native rate; 16-bit samples like the playback decoder
    private FFmpegFrameGrabber openDecoder() throws FrameGrabber.Exception {
        if (!media.canRead()) {
            throw new FrameGrabber.Exception("media file is not readable: " + media);
        }
        FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(media);
        grabber.setSampleMode(FrameGrabber.SampleMode.SHORT);
        try {
            grabber.start();
        } catch (FrameGrabber.Exception e) {
            grabber.close();
            throw e;
        }
        return grabber;
    }
}
