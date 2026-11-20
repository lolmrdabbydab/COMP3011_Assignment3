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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.Frame;
import org.junit.jupiter.api.Test;

import comp3011.subtitles.CueImage;
import comp3011.subtitles.SubtitleCue;
import comp3011.subtitles.SubtitleFeed;
import comp3011.subtitles.SubtitleRenderer;

/**
 * How subtitles reach the picture: the renderer's look and placement (brief guidelines 1–3), the subtitle effect's
 * switch and its loud failure when unbound, and which {@code -S} instances the workers draw versus the display.
 */
class SubtitleRenderingTest {

    // -= Variables =-
    private static final int WIDTH = 1920;
    private static final int HEIGHT = 800;
    private static final SubtitleCue CUE = new SubtitleCue(0, 2_000_000,
            List.of("I know we've had a rough day,", "but I'm sure we can put it behind us."));

    /**
     * A switchable feed that always offers {@link #CUE}.
     */
    private static final class SwitchFeed implements SubtitleFeed {
        private volatile boolean on;

        @Override
        public boolean isShowing() {
            return on;
        }

        @Override
        public SubtitleCue cueAt(long mediaUs) {
            return CUE;
        }
    }

    // -= Helpers =-
    private static InfoVideo video() {
        return new InfoVideo("movie", 100, WIDTH, HEIGHT, Frame.DEPTH_UBYTE, 3, WIDTH * 3, 24, 24, 41_708,
                avutil.AV_PIX_FMT_BGR24);
    }

    private static Frame greyFrame() {
        Frame frame = new Frame(WIDTH, HEIGHT, Frame.DEPTH_UBYTE, 3, WIDTH * 3);
        ByteBuffer pixels = (ByteBuffer) frame.image[0];
        for (int i = 0; i < WIDTH * HEIGHT * 3; i++) {
            pixels.put(i, (byte) 128);
        }
        return frame;
    }

    private static byte[] pixels(Frame frame) {
        ByteBuffer pixels = ((ByteBuffer) frame.image[0]).duplicate();
        pixels.clear();
        byte[] copy = new byte[WIDTH * HEIGHT * 3];
        pixels.get(copy);
        return copy;
    }

    // -= Renderer =-
    @Test
    void textIsCentredNearTheBottomInsideTheFrame() {
        CueImage image = SubtitleRenderer.SHARED.render(CUE, WIDTH, HEIGHT);

        assertTrue(image.x() >= 0 && image.x() + image.width() <= WIDTH, "inside the frame horizontally");
        assertEquals(WIDTH / 2.0, image.x() + image.width() / 2.0, 1.0, "centred");
        assertTrue(image.y() > HEIGHT / 2 && image.y() + image.height() < HEIGHT, "in the bottom half, not touching");
    }

    @Test
    void whiteTextHasABlackOutline() {
        int[] argb = SubtitleRenderer.SHARED.render(CUE, WIDTH, HEIGHT).argb();
        boolean white = false;
        boolean black = false;
        for (int pixel : argb) {
            if (pixel >>> 24 == 255) {
                white |= (pixel & 0xffffff) == 0xffffff;
                black |= (pixel & 0xffffff) == 0;
            }
        }
        assertTrue(white && black, "opaque white fill and opaque black outline");
    }

    @Test
    void aLineTooWideForTheFrameIsShrunkToFit() {
        SubtitleCue wide = new SubtitleCue(0, 1, List.of("W".repeat(60)));
        CueImage image = SubtitleRenderer.SHARED.render(wide, 640, 360);

        assertTrue(image.width() <= 640 * 0.95, "width " + image.width());
    }

    @Test
    void eachCueIsRenderedOnceEvenWhenManyWorkersAskAtOnce() throws Exception {
        SubtitleCue fresh = new SubtitleCue(7, 8, List.of("Rendered once, shared by everyone."));
        List<Callable<CueImage>> askers = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            askers.add(() -> SubtitleRenderer.SHARED.render(fresh, WIDTH, HEIGHT));
        }
        try (ExecutorService workers = Executors.newFixedThreadPool(8)) {
            List<Future<CueImage>> images = workers.invokeAll(askers);
            for (Future<CueImage> image : images) {
                assertSame(images.getFirst().get(), image.get());
            }
        }
    }

    // -= Frame processor =-
    @Test
    void theEffectDrawsOnlyWhileSubtitlesAreOn() throws Exception {
        SwitchFeed feed = new SwitchFeed();
        SubtitleFrameProcessor effect = new SubtitleFrameProcessor();
        effect.bind(feed);
        effect.initialise(video());
        Frame frame = greyFrame();
        byte[] before = pixels(frame);

        effect.process(frame, new InfoFrame(0, 0));
        assertArrayEquals(before, pixels(frame), "off: frame untouched");

        feed.on = true;
        effect.process(frame, new InfoFrame(0, 0));
        assertFalse(java.util.Arrays.equals(before, pixels(frame)), "on: subtitle drawn");
    }

    @Test
    void anUnboundEffectFailsLoudlyInsteadOfDrawingNothing() {
        assertThrows(IllegalStateException.class, () -> new SubtitleFrameProcessor().initialise(video()));
    }

    // -= Where -S is drawn =-
    @Test
    void onlyTrailingSubtitleEffectsMoveToDisplayTime() {
        FrameProcessor number = new FrameNumberer();
        FrameProcessor bleed = new FrameBleeder();
        FrameProcessor subtitleBeforeBleed = new SubtitleFrameProcessor();

        assertEquals(List.of(number, subtitleBeforeBleed, bleed), VideoPlayerModel.withoutTrailingSubtitles(
                List.of(number, subtitleBeforeBleed, bleed, new SubtitleFrameProcessor(),
                        new SubtitleFrameProcessor())));
        assertEquals(List.of(), VideoPlayerModel.withoutTrailingSubtitles(List.of(new SubtitleFrameProcessor())));
        assertEquals(List.of(number), VideoPlayerModel.withoutTrailingSubtitles(List.of(number)));
    }

    @Test
    void subtitlesFollowedOnlyByTheFrameNumberAlsoMoveToDisplayTime() {
        FrameProcessor number = new FrameNumberer();

        assertEquals(List.of(number), VideoPlayerModel.withoutTrailingSubtitles(
                List.of(new SubtitleFrameProcessor(), number)));
    }
}
