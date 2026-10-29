/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Builds small valid WAV files (16 kHz, mono, 16-bit) for tests.
 */
public final class TestWav {

    private TestWav() {
    }

    /**
     * A WAV file of silence.
     *
     * @param samples number of 16-bit samples
     * @return the complete file bytes
     */
    public static byte[] silence(int samples) {
        int dataBytes = samples * 2;
        ByteBuffer wav = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        wav.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes)
                .put("WAVE".getBytes(StandardCharsets.US_ASCII))
                .put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(16_000).putInt(32_000).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes(StandardCharsets.US_ASCII)).putInt(dataBytes);
        return wav.array();
    }
}
