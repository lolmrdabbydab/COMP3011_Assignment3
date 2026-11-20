/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitles;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

import org.junit.jupiter.api.Test;

/**
 * The audio sent for transcription: a standard WAV that Java Sound itself can read, and a resampler that keeps the
 * speech band, removes channel differences, and is a pure function (same input, same bytes).
 */
class SpeechAudioTest {

    // One second of a stereo tone at 44.1 kHz
    private static short[] stereoTone(double hertz) {
        short[] samples = new short[44_100 * 2];
        for (int i = 0; i < 44_100; i++) {
            short value = (short) (Math.sin(2 * Math.PI * hertz * i / 44_100) * 10_000);
            samples[2 * i] = value;
            samples[2 * i + 1] = value;
        }
        return samples;
    }

    private static int zeroCrossings(short[] samples) {
        int crossings = 0;
        for (int i = 1; i < samples.length; i++) {
            if ((samples[i - 1] < 0) != (samples[i] < 0)) {
                crossings++;
            }
        }
        return crossings;
    }

    @Test
    void wavFilesAreReadableByJavaSound() throws Exception {
        short[] samples = {0, 1000, -1000, 32767, -32768};
        byte[] wav = WavEncoder.encodeMono16(samples, 16_000);

        try (AudioInputStream in = AudioSystem.getAudioInputStream(new ByteArrayInputStream(wav))) {
            AudioFormat format = in.getFormat();
            assertEquals(16_000, format.getSampleRate());
            assertEquals(1, format.getChannels());
            assertEquals(16, format.getSampleSizeInBits());
            assertEquals(5, in.getFrameLength());
        }
    }

    @Test
    void resamplingKeepsSpeechFrequenciesAndTheDuration() {
        short[] out = SpeechResampler.toMono16k(stereoTone(440), 2, 44_100);

        assertEquals(16_000, out.length, 1);
        assertEquals(880, zeroCrossings(out), 4, "a 440 Hz tone still crosses zero 880 times a second");
    }

    @Test
    void frequenciesAboveTheNewNyquistAreFilteredNotFoldedBack() {
        short[] out = SpeechResampler.toMono16k(stereoTone(12_000), 2, 44_100);
        int peak = 0;
        for (int i = 100; i < out.length - 100; i++) {
            peak = Math.max(peak, Math.abs(out[i]));
        }

        assertTrue(peak < 500, "a 12 kHz tone should be filtered out, peak was " + peak);
    }

    @Test
    void resamplingIsAPureFunction() {
        short[] input = stereoTone(300);

        assertArrayEquals(SpeechResampler.toMono16k(input, 2, 44_100), SpeechResampler.toMono16k(input, 2, 44_100));
    }
}
