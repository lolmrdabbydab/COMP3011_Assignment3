/*
 * Created for Adelaide University COMP3011 Assignment 2.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.zip.CRC32;

import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.Frame;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import comp3011.subtitles.SubtitleCue;
import comp3011.subtitles.SubtitleFeed;

// -= Tests =-
// One effect instance reused by many threads or videos must draw only what the frame & video decide
class SharedEffectConcurrencyTest {

    // -= Variables =-
    // FrameDuster draws on every frame or on none, depending on the media name, & "movie" draws
    private static final String MEDIA_NAME = "movie";
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    // 300 frames span 5 of FrameMottler's 72-frame damage mask segments
    private static final int FRAME_COUNT = 300;
    private static final String PREVIOUS_MEDIA_NAME = "previous-video";
    private static final int PREVIOUS_WIDTH = 320;
    private static final int PREVIOUS_HEIGHT = 180;
    private static final double FRAME_RATE = 24.0;
    private static final int FRAME_DURATION_US = 41_667;
    private static final int THREAD_COUNT = 8;
    private static final int PARALLEL_PASSES = 3;
    private static final long FINISH_TIMEOUT_MS = 60_000;

    // -= Shared across threads =-
    // Same instance for both passes: a second instance would take a different static seed index
    @ParameterizedTest
    @EnumSource(FrameProcessorOption.class)
    void sharedInstanceDrawsTheSameFramesOnManyThreadsAsOnOne(FrameProcessorOption option) throws Exception {
        FrameProcessor effect = createEffect(option);
        effect.initialise(videoInfo(MEDIA_NAME, WIDTH, HEIGHT));

        long[] serialChecksums = processSerially(effect, WIDTH, HEIGHT, forwardOrder());
        assertTrue(changesAtLeastOneFrame(serialChecksums),
                option + " left every synthetic frame untouched, so this test would prove nothing for it");

        for (int pass = 1; pass <= PARALLEL_PASSES; pass++) {
            long[] parallelChecksums = processInParallel(effect, option, pass);
            assertEquals(List.of(), differentFrames(serialChecksums, parallelChecksums),
                    option + " drew different pixels when shared by " + THREAD_COUNT + " threads (pass " + pass + ")");
        }
    }

    // -= Shared across videos =-
    // Every re-open re-initialises the same instances, so nothing may leak in from the previous video
    @ParameterizedTest
    @EnumSource(FrameProcessorOption.class)
    void reinitialisedInstanceDrawsTheSameInAnyFrameOrder(FrameProcessorOption option) throws Exception {
        FrameProcessor effect = createEffect(option);
        effect.initialise(videoInfo(PREVIOUS_MEDIA_NAME, PREVIOUS_WIDTH, PREVIOUS_HEIGHT));
        // Ends on frame 0 so anything cached per frame range is left holding the previous video's start
        processSerially(effect, PREVIOUS_WIDTH, PREVIOUS_HEIGHT, reverseOrder());

        effect.initialise(videoInfo(MEDIA_NAME, WIDTH, HEIGHT));
        long[] forwardChecksums = processSerially(effect, WIDTH, HEIGHT, forwardOrder());
        long[] reverseChecksums = processSerially(effect, WIDTH, HEIGHT, reverseOrder());

        assertEquals(List.of(), differentFrames(reverseChecksums, forwardChecksums),
                option + " drew frames differently right after initialise for another video");
    }

    // -= Effects =-
    // The subtitle effect needs subtitles: a stub feed w/ a new two-line cue every 2 s, gaps in between
    private static FrameProcessor createEffect(FrameProcessorOption option) {
        FrameProcessor effect = option.createFrameProcessor();
        if (effect instanceof SubtitleFrameProcessor subtitleEffect) {
            subtitleEffect.bind(new StubSubtitleFeed());
        }
        return effect;
    }

    /**
     * Test double for the player's subtitles: always on, cue {@code k} shown from {@code 2k} s to {@code 2k + 1.5} s.
     */
    private static final class StubSubtitleFeed implements SubtitleFeed {
        @Override
        public boolean isShowing() {
            return true;
        }

        @Override
        public SubtitleCue cueAt(long mediaUs) {
            long cue = mediaUs / 2_000_000;
            long start = cue * 2_000_000;
            return mediaUs < start + 1_500_000
                    ? new SubtitleCue(start, start + 1_500_000, List.of("Cue " + cue + ", drawn by many threads,",
                            "and the same every time."))
                    : null;
        }
    }

    // -= Passes =-
    // Reference output: every frame in the given order on the test thread
    private long[] processSerially(FrameProcessor effect, int width, int height, int[] frameOrder) throws Exception {
        Frame workingFrame = newFrame(width, height);
        long[] checksums = new long[FRAME_COUNT];
        for (int frameNumber : frameOrder) {
            checksums[frameNumber] = processFrame(effect, workingFrame, frameNumber);
        }
        return checksums;
    }

    // Threads pull frames from a shuffled order, so neighbouring frames are processed at the same time
    private long[] processInParallel(FrameProcessor effect, FrameProcessorOption option, int pass) throws Exception {
        List<Integer> frameOrder = new ArrayList<>(IntStream.of(forwardOrder()).boxed().toList());
        Collections.shuffle(frameOrder, new Random(pass));

        long[] checksums = new long[FRAME_COUNT];
        AtomicInteger nextOrderIndex = new AtomicInteger();
        CountDownLatch startSignal = new CountDownLatch(1);
        Queue<Throwable> failures = new ConcurrentLinkedQueue<>();
        ExecutorService workers =
                Executors.newFixedThreadPool(THREAD_COUNT, new NamedThreadFactory(option + "-worker"));

        for (int workerIndex = 0; workerIndex < THREAD_COUNT; workerIndex++) {
            workers.execute(() -> {
                Frame workingFrame = newFrame(WIDTH, HEIGHT);
                try {
                    startSignal.await();
                    for (int index = nextOrderIndex.getAndIncrement(); index < FRAME_COUNT;
                            index = nextOrderIndex.getAndIncrement()) {
                        int frameNumber = frameOrder.get(index);
                        checksums[frameNumber] = processFrame(effect, workingFrame, frameNumber);
                    }
                } catch (Throwable failure) {
                    failures.add(failure);
                }
            });
        }

        startSignal.countDown();
        workers.shutdown();
        assertTrue(workers.awaitTermination(FINISH_TIMEOUT_MS, TimeUnit.MILLISECONDS),
                option + " workers did not finish within " + FINISH_TIMEOUT_MS + " ms");
        // awaitTermination gives the happens-before that makes every worker's checksum writes visible here
        assertEquals(List.of(), failures.stream().map(Throwable::toString).toList(),
                option + " threw while shared by " + THREAD_COUNT + " threads (pass " + pass + ")");
        return checksums;
    }

    // -= Frames =-
    private long processFrame(FrameProcessor effect, Frame workingFrame, int frameNumber) throws Exception {
        SyntheticClip.fillPixels(workingFrame, frameNumber);
        effect.process(workingFrame, new InfoFrame(frameNumber, (long) frameNumber * FRAME_DURATION_US));
        return checksum(workingFrame);
    }

    private static Frame newFrame(int width, int height) {
        return new Frame(width, height, Frame.DEPTH_UBYTE, 3);
    }

    private static long checksum(Frame frame) {
        CRC32 crc = new CRC32();
        crc.update(((ByteBuffer) frame.image[0]).duplicate().clear());
        return crc.getValue();
    }

    private static boolean changesAtLeastOneFrame(long[] processedChecksums) {
        Frame untouched = newFrame(WIDTH, HEIGHT);
        for (int frameNumber = 0; frameNumber < FRAME_COUNT; frameNumber++) {
            SyntheticClip.fillPixels(untouched, frameNumber);
            if (checksum(untouched) != processedChecksums[frameNumber]) {
                return true;
            }
        }
        return false;
    }

    private static List<Integer> differentFrames(long[] expectedChecksums, long[] actualChecksums) {
        return IntStream.range(0, FRAME_COUNT)
                .filter(frameNumber -> expectedChecksums[frameNumber] != actualChecksums[frameNumber])
                .boxed()
                .toList();
    }

    private static int[] forwardOrder() {
        return IntStream.range(0, FRAME_COUNT).toArray();
    }

    private static int[] reverseOrder() {
        return IntStream.range(0, FRAME_COUNT).map(index -> FRAME_COUNT - 1 - index).toArray();
    }

    // Built by hand like SingleThreadedEngine does; totalVideoFrames & frameRate > 0 so no effect is a no-op
    private static InfoVideo videoInfo(String mediaName, int width, int height) {
        return new InfoVideo(
                mediaName,
                FRAME_COUNT,
                width,
                height,
                Frame.DEPTH_UBYTE,
                3,
                newFrame(width, height).imageStride,
                FRAME_RATE,
                (int) Math.round(FRAME_RATE),
                FRAME_DURATION_US,
                avutil.AV_PIX_FMT_BGR24);
    }
}
