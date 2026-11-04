/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Wraps raw 16-bit mono PCM in a canonical 44-byte WAV header so the transcription service can read it.
 *
 * <p>Decoded audio is raw PCM, not a file format; prefixing a WAV header is the simplest container (approach suggested
 * by S. Ratcliffe on the course forum). Stateless and thread-safe.
 */
public final class WavEncoder {

    // -= Variables =-
    static final int HEADER_BYTES = 44;
    private static final short PCM_FORMAT = 1;
    private static final short MONO = 1;
    private static final short BITS_PER_SAMPLE = 16;

    private WavEncoder() {
    }

    // -= Functions =-
    /**
     * Encodes mono 16-bit samples as a complete WAV file.
     *
     * @param samples    mono 16-bit samples
     * @param sampleRate samples per second
     * @return header followed by little-endian sample data
     */
    public static byte[] encodeMono16(short[] samples, int sampleRate) {
        int dataBytes = samples.length * 2;
        ByteBuffer wav = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes)
                .put("WAVE".getBytes(StandardCharsets.US_ASCII))
                .put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16)
                .putShort(PCM_FORMAT).putShort(MONO).putInt(sampleRate).putInt(sampleRate * 2)
                .putShort((short) 2).putShort(BITS_PER_SAMPLE)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataBytes);
        for (short sample : samples) {
            wav.putShort(sample);
        }
        return wav.array();
    }
}
