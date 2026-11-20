/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import comp3011.subtitles.AudioWindow;
import comp3011.subtitles.AudioWindowReader;

/**
 * The read-ahead audio reader on a real encoded clip (40 s, AAC): windows tile the media with no gaps, cuts stay
 * within 2 s of the 12 s grid, and — what the server cache relies on — a window's bytes are identical however
 * the reader got there (read order, seeking back and forth, a fresh reader).
 */
class AudioWindowReaderTest {

    // -= Variables =-
    private static final long GRID_US = 12_000_000L;
    private static final long CUT_SEARCH_US = 2_000_000L;
    private static final int FORTY_SECONDS_OF_FRAMES = 959;

    @TempDir
    static Path folder;
    private static File clip;

    @BeforeAll
    static void writeClip() throws Exception {
        clip = SyntheticClip.write(folder, 64, 36, FORTY_SECONDS_OF_FRAMES);
    }

    // -= Tests =-
    @Test
    void windowsTileTheMediaWithCutsNearTheGrid() throws Exception {
        try (AudioWindowReader reader = new AudioWindowReader(clip)) {
            List<AudioWindow> windows = new ArrayList<>();
            for (int i = 0; i < reader.windowCount(); i++) {
                windows.add(reader.read(i));
            }

            assertEquals(4, windows.size());
            assertEquals(0, windows.getFirst().coreStartUs());
            for (int i = 0; i + 1 < windows.size(); i++) {
                long cut = windows.get(i).coreEndUs();
                assertEquals(cut, windows.get(i + 1).coreStartUs(), "no gap or overlap between cores");
                assertTrue(Math.abs(cut - (i + 1) * GRID_US) <= CUT_SEARCH_US, "cut " + cut + " near the grid");
            }
            assertTrue(windows.getLast().coreEndUs() >= 39_000_000, "last core reaches the end of the media");
        }
    }

    @Test
    void uploadsAreSixteenKilohertzMonoWithOneSecondOfOverlap() throws Exception {
        try (AudioWindowReader reader = new AudioWindowReader(clip)) {
            AudioWindow window = reader.read(1);
            long uploadUs = Math.min(window.coreEndUs() + 1_000_000, 40_000_000) - window.audioStartUs();

            assertEquals(window.coreStartUs() - 1_000_000, window.audioStartUs());
            assertEquals(44 + uploadUs * 16_000 / 1_000_000 * 2, window.wav().length, 64);
        }
    }

    @Test
    void windowBytesDoNotDependOnReadHistory() throws Exception {
        byte[][] inOrder = new byte[4][];
        try (AudioWindowReader reader = new AudioWindowReader(clip)) {
            for (int i = 0; i < 4; i++) {
                inOrder[i] = reader.read(i).wav();
            }
            assertArrayEquals(inOrder[1], reader.read(1).wav(), "re-reading after reading further on");
        }
        try (AudioWindowReader reader = new AudioWindowReader(clip)) {
            for (int i : new int[] {3, 1, 0, 2}) {
                assertArrayEquals(inOrder[i], reader.read(i).wav(), "window " + i + " read out of order");
            }
        }
    }

    @Test
    void aRenamedCopyGivesTheSameBytesSoTheServerCacheHits() throws Exception {
        File renamed = Files.copy(clip.toPath(), folder.resolve("Another Name.mp4")).toFile();
        try (AudioWindowReader original = new AudioWindowReader(clip);
                AudioWindowReader copy = new AudioWindowReader(renamed)) {
            assertArrayEquals(original.read(1).wav(), copy.read(1).wav());
        }
    }

    @Test
    void indexAtFollowsTheActualCutsNotJustTheGrid() throws Exception {
        try (AudioWindowReader reader = new AudioWindowReader(clip)) {
            long cut = reader.read(2).coreStartUs();

            assertEquals(0, reader.indexAt(0));
            assertEquals(1, reader.indexAt(cut - 1));
            assertEquals(2, reader.indexAt(cut));
            assertEquals(3, reader.indexAt(60_000_000));
        }
    }
}
