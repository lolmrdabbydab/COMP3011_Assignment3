/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.cache;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.Optional;
import java.util.PriorityQueue;

/**
 * An outline of how loud four coarse frequency bands are every 10 ms, used to recognise audio heard before.
 *
 * <p>Two outlines match at an offset only if every second of their overlap has the same shape, whatever the volume.
 * Measured on re-encoded excerpts (AAC, MP3, half volume) the worst second differs by 1.0 to 4.3, and for different
 * audio (the same voice with one word changed, reversed audio) by 10 or more, so the limit is 6. The outline cannot
 * be played back. Immutable and thread-safe.
 */
final class AudioFingerprint {

    /**
     * Where a query lies within stored audio.
     *
     * @param offset stored frame that lines up with the query's frame 0, possibly negative
     * @param from   first query frame covered
     * @param to     query frame after the last one covered
     */
    record Match(int offset, int from, int to) {
    }

    private record Candidate(int offset, double similarity) {
    }

    // -= Variables =-
    static final int FRAMES_PER_SECOND = 100;
    private static final int RATE = 16_000;
    private static final int HOP = RATE / FRAMES_PER_SECOND;
    private static final int HEADER_BYTES = 44;
    private static final int BANDS = 4;
    private static final int SHORTEST_OVERLAP = 2 * FRAMES_PER_SECOND;
    private static final int LONGEST_AUDIO = 60 * FRAMES_PER_SECOND;
    private static final int COARSE_STEP = 4;
    private static final int CANDIDATES = 8;
    private static final double COARSE_SIMILARITY = 0.6;
    private static final double SIMILARITY = 0.8;
    private static final double WORST_SECOND = 6.0;
    private static final double FLAT = 4.0;

    private final byte[] levels;
    private final int frames;

    private AudioFingerprint(byte[] levels) {
        this.levels = levels;
        this.frames = levels.length / BANDS;
    }

    // -= Functions =-
    /**
     * Outlines 16 kHz mono 16-bit WAV, the format the player sends.
     *
     * @param wav the uploaded file
     * @return the outline, or empty for another format, unsuitable length or audio with no variation (silence)
     */
    static Optional<AudioFingerprint> of(byte[] wav) {
        if (wav.length <= HEADER_BYTES) {
            return Optional.empty();
        }
        ByteBuffer in = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        boolean playerFormat = in.getShort(20) == 1 && in.getShort(22) == 1 && in.getInt(24) == RATE
                && in.getShort(34) == Short.SIZE && "data".equals(new String(wav, 36, 4, StandardCharsets.US_ASCII));
        int frames = (wav.length - HEADER_BYTES) / Short.BYTES / HOP;
        if (!playerFormat || frames < SHORTEST_OVERLAP || frames > LONGEST_AUDIO) {
            return Optional.empty();
        }
        short[] samples = new short[frames * HOP];
        in.position(HEADER_BYTES).asShortBuffer().get(samples);
        byte[] levels = new byte[frames * BANDS];
        for (int frame = 0; frame < frames; frame++) {
            double[] energy = new double[BANDS];
            for (int i = frame * HOP; i < (frame + 1) * HOP; i++) {
                double now = samples[i];
                double one = before(samples, i, 1);
                double four = before(samples, i, 4);
                // Whole band, highs, lows, then a middle band
                double highs = now - one;
                double lows = now + one + before(samples, i, 2) + before(samples, i, 3);
                double middle = now - four;
                energy[0] += now * now;
                energy[1] += highs * highs;
                energy[2] += lows * lows;
                energy[3] += middle * middle;
            }
            for (int band = 0; band < BANDS; band++) {
                levels[band * frames + frame] = (byte) Math.round(10 * Math.log1p(energy[band] / HOP));
            }
        }
        AudioFingerprint outline = new AudioFingerprint(levels);
        return outline.variation(0, frames) < FLAT ? Optional.empty() : Optional.of(outline);
    }

    /**
     * Rebuilds a saved outline.
     *
     * @param saved bytes from {@link #bytes()}
     * @return the outline, or empty if the bytes can't be one
     */
    static Optional<AudioFingerprint> fromBytes(byte[] saved) {
        boolean valid = saved.length % BANDS == 0 && saved.length >= SHORTEST_OVERLAP * BANDS
                && saved.length <= LONGEST_AUDIO * BANDS;
        return valid ? Optional.of(new AudioFingerprint(saved.clone())) : Optional.empty();
    }

    /**
     * The outline's bytes, for saving.
     *
     * @return a copy
     */
    byte[] bytes() {
        return levels.clone();
    }

    /**
     * Length of the outlined audio.
     *
     * @return number of 10 ms frames
     */
    int frames() {
        return frames;
    }

    /**
     * Finds the best place where this audio and stored audio are the same.
     *
     * @param stored audio heard before
     * @return the match, or empty if none is convincing
     */
    Optional<Match> matchIn(AudioFingerprint stored) {
        // A cheap pass over every offset keeps a few candidates for the strict check
        PriorityQueue<Candidate> likely = new PriorityQueue<>(Comparator.comparingDouble(Candidate::similarity));
        for (int offset = SHORTEST_OVERLAP - frames; offset <= stored.frames - SHORTEST_OVERLAP; offset++) {
            double similarity = similarity(stored, offset, COARSE_STEP);
            if (similarity >= COARSE_SIMILARITY) {
                likely.add(new Candidate(offset, similarity));
                if (likely.size() > CANDIDATES) {
                    likely.poll();
                }
            }
        }
        Match best = null;
        double bestDifference = WORST_SECOND;
        for (Candidate candidate : likely) {
            int offset = candidate.offset();
            int from = Math.max(0, -offset);
            int to = Math.min(frames, stored.frames - offset);
            if (variation(from, to) < FLAT || similarity(stored, offset, 1) < SIMILARITY) {
                continue;
            }
            double difference = worstSecond(stored, offset, from, to);
            if (difference <= bestDifference) {
                bestDifference = difference;
                best = new Match(offset, from, to);
            }
        }
        return Optional.ofNullable(best);
    }

    // Correlation of the whole-band outline, so volume doesn't matter
    private double similarity(AudioFingerprint stored, int offset, int step) {
        int to = Math.min(frames, stored.frames - offset);
        long n = 0;
        long x = 0;
        long y = 0;
        long xx = 0;
        long yy = 0;
        long xy = 0;
        for (int i = Math.max(0, -offset); i < to; i += step) {
            int mine = levels[i] & 0xff;
            int theirs = stored.levels[i + offset] & 0xff;
            n++;
            x += mine;
            y += theirs;
            xx += mine * mine;
            yy += theirs * theirs;
            xy += mine * theirs;
        }
        double spread = (double) (n * xx - x * x) * (n * yy - y * y);
        return spread <= 0 ? 0 : (n * xy - x * y) / Math.sqrt(spread);
    }

    // Largest mean difference over any second, after removing each band's change of volume
    private double worstSecond(AudioFingerprint stored, int offset, int from, int to) {
        double[] difference = new double[to - from];
        for (int band = 0; band < BANDS; band++) {
            long shift = 0;
            for (int i = from; i < to; i++) {
                shift += level(band, i) - stored.level(band, i + offset);
            }
            double volume = (double) shift / (to - from);
            for (int i = from; i < to; i++) {
                difference[i - from] += Math.abs(level(band, i) - stored.level(band, i + offset) - volume) / BANDS;
            }
        }
        double window = 0;
        double worst = 0;
        for (int i = 0; i < difference.length; i++) {
            window += difference[i];
            if (i >= FRAMES_PER_SECOND) {
                window -= difference[i - FRAMES_PER_SECOND];
            }
            if (i >= FRAMES_PER_SECOND - 1) {
                worst = Math.max(worst, window / FRAMES_PER_SECOND);
            }
        }
        return worst;
    }

    private double variation(int from, int to) {
        long sum = 0;
        long squares = 0;
        for (int i = from; i < to; i++) {
            int value = level(0, i);
            sum += value;
            squares += value * value;
        }
        double mean = (double) sum / (to - from);
        return Math.sqrt(Math.max(0, (double) squares / (to - from) - mean * mean));
    }

    private int level(int band, int frame) {
        return levels[band * frames + frame] & 0xff;
    }

    private static double before(short[] samples, int index, int back) {
        return index < back ? 0 : samples[index - back];
    }
}
