/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.io.IOException;

/**
 * Supplies the media's audio as numbered windows for transcription.
 *
 * <p>Implementations need not be thread-safe: {@link SubtitleScheduler} calls every method from its single scheduler
 * thread, including {@link #close()}.
 */
public interface WindowSource extends AutoCloseable {

    /**
     * Number of windows covering the whole media.
     *
     * @return window count, 0 if the media has no audio
     */
    int windowCount();

    /**
     * Index of the window whose core contains a media time; may decode a little audio to find an exact cut point.
     *
     * @param mediaUs media time in microseconds
     * @return window index, clamped to {@code [0, windowCount() - 1]}
     * @throws IOException if the media can't be read
     */
    int indexAt(long mediaUs) throws IOException;

    /**
     * Reads and encodes one window; may block while decoding.
     *
     * @param index window index, {@code 0 <= index < windowCount()}
     * @return the window's audio and timing
     * @throws IOException if the media can't be read (e.g. the drive was removed)
     */
    AudioWindow read(int index) throws IOException;

    /**
     * Releases the decoder.
     */
    @Override
    void close();
}
