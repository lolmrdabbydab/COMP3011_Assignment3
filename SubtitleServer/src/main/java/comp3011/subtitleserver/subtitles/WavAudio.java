/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.subtitles;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Cheap structural check that an upload is a WAV file before any money is spent transcribing it.
 *
 * <p>Checks the RIFF/WAVE signature and that audio data follows the 44-byte canonical header; it doesn't decode the
 * audio (OpenAI does that). Stateless and thread-safe.
 */
public final class WavAudio {

    // -= Variables =-
    static final int CANONICAL_HEADER_BYTES = 44;
    private static final byte[] RIFF = "RIFF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WAVE = "WAVE".getBytes(StandardCharsets.US_ASCII);

    private WavAudio() {
    }

    // -= Functions =-
    /**
     * Rejects anything that is not a non-empty RIFF/WAVE file.
     *
     * @param audio the uploaded bytes
     * @throws InvalidAudioException if the bytes are empty, too short, or not RIFF/WAVE
     */
    public static void requireWav(byte[] audio) {
        if (audio == null || audio.length <= CANONICAL_HEADER_BYTES) {
            throw new InvalidAudioException("Audio must be a WAV file with sample data");
        }
        boolean riff = Arrays.equals(audio, 0, 4, RIFF, 0, 4);
        boolean wave = Arrays.equals(audio, 8, 12, WAVE, 0, 4);
        if (!riff || !wave) {
            throw new InvalidAudioException("Audio must be a RIFF/WAVE file");
        }
    }
}
