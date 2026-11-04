/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

/**
 * Down-mixes interleaved 16-bit audio to mono and resamples it to 16 kHz for speech-to-text.
 *
 * <p>Why our own resampler: FFmpeg's resampler carries state across reads, so the same window came out with different
 * bytes depending on what was read before it (measured); a fresh native-rate decode is bit-identical. A pure function
 * here keeps every window's bytes reproducible, which lets the server cache by content hash. Windowed-sinc low-pass
 * (anti-aliasing below 7.2 kHz) evaluated with {@link StrictMath} and exact integer positions, so results are
 * identical on every machine; the weights repeat every few output samples, so they are computed once per call
 * (polyphase), which made resampling about 30x faster than per-tap trigonometry (measured).
 * Stateless and thread-safe.
 */
public final class SpeechResampler {

    // -= Variables =-
    /** Output sample rate: what whisper-1 uses internally, and a third of the upload size of 44.1 kHz. */
    public static final int OUTPUT_RATE = 16_000;
    private static final double CUTOFF_FRACTION = 0.9;
    private static final int LOBES = 16;

    private SpeechResampler() {
    }

    // -= Functions =-
    /**
     * Converts interleaved samples to 16 kHz mono.
     *
     * @param interleaved 16-bit samples, channels interleaved
     * @param channels    number of channels (at least 1)
     * @param inputRate   input sample rate in Hz
     * @return 16 kHz mono samples; position {@code n} corresponds to input position {@code n * inputRate / 16000}
     */
    public static short[] toMono16k(short[] interleaved, int channels, int inputRate) {
        double[] mono = downMix(interleaved, channels);
        if (inputRate == OUTPUT_RATE) {
            return toShorts(mono);
        }
        double step = (double) inputRate / OUTPUT_RATE;
        double cutoff = CUTOFF_FRACTION * 0.5 * Math.min(1.0, 1.0 / step);
        double halfWidth = LOBES / (2 * cutoff) / 2;
        int phases = OUTPUT_RATE / gcd(inputRate, OUTPUT_RATE);
        Kernel[] kernels = new Kernel[phases];
        for (int phase = 0; phase < phases; phase++) {
            double fraction = (double) ((long) phase * inputRate % OUTPUT_RATE) / OUTPUT_RATE;
            kernels[phase] = Kernel.at(fraction, cutoff, halfWidth);
        }
        int outputLength = (int) ((long) mono.length * OUTPUT_RATE / inputRate);
        short[] out = new short[outputLength];
        for (int n = 0; n < outputLength; n++) {
            long base = (long) n * inputRate / OUTPUT_RATE;
            out[n] = clamp(kernels[n % phases].apply(mono, base));
        }
        return out;
    }

    // Filter weights for one fractional input position; output positions repeat every `phases` samples (polyphase)
    private record Kernel(int firstOffset, double[] weights) {

        static Kernel at(double fraction, double cutoff, double halfWidth) {
            int first = (int) Math.ceil(fraction - halfWidth);
            int last = (int) Math.floor(fraction + halfWidth);
            double[] weights = new double[last - first + 1];
            for (int k = first; k <= last; k++) {
                double t = fraction - k;
                weights[k - first] = sinc(2 * cutoff * t) * hann(t / halfWidth);
            }
            return new Kernel(first, weights);
        }

        // Normalised by the weights actually used, so window edges keep the right loudness
        double apply(double[] mono, long base) {
            double sum = 0;
            double used = 0;
            for (int i = 0; i < weights.length; i++) {
                long index = base + firstOffset + i;
                if (index >= 0 && index < mono.length) {
                    sum += mono[(int) index] * weights[i];
                    used += weights[i];
                }
            }
            return used == 0 ? 0 : sum / used;
        }
    }

    private static int gcd(int a, int b) {
        return b == 0 ? a : gcd(b, a % b);
    }

    private static double sinc(double x) {
        return x == 0 ? 1 : StrictMath.sin(StrictMath.PI * x) / (StrictMath.PI * x);
    }

    // Raised-cosine window over [-1, 1]
    private static double hann(double x) {
        return Math.abs(x) >= 1 ? 0 : 0.5 + 0.5 * StrictMath.cos(StrictMath.PI * x);
    }

    private static double[] downMix(short[] interleaved, int channels) {
        double[] mono = new double[interleaved.length / channels];
        for (int frame = 0; frame < mono.length; frame++) {
            double sum = 0;
            for (int c = 0; c < channels; c++) {
                sum += interleaved[frame * channels + c];
            }
            mono[frame] = sum / channels;
        }
        return mono;
    }

    private static short[] toShorts(double[] mono) {
        short[] out = new short[mono.length];
        for (int i = 0; i < mono.length; i++) {
            out[i] = clamp(mono[i]);
        }
        return out;
    }

    private static short clamp(double value) {
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(value)));
    }
}
