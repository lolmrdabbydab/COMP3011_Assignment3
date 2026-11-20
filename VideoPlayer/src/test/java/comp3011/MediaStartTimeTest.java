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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.file.Path;
import java.util.List;

import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.FFmpegFrameRecorder;
import org.bytedeco.javacv.Frame;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import comp3011.PlaybackDriver.FrameRecord;
import comp3011.subtitles.AudioWindow;
import comp3011.subtitles.AudioWindowReader;

/**
 * Unseen media whose timestamps don't start at zero (encoder padding in MKV and WebM): subtitles must cover the very
 * start, and seeking back to the start must show the first frame on both engines rather than end playback.
 */
class MediaStartTimeTest {

    // -= Variables =-
    private static final int RATE = 48_000;
    private static final int CHANNELS = 2;
    private static final int FRAMES_PER_SECOND = 25;
    private static final int SECONDS = 8;
    private static final int BEEP_SECOND = 3;
    private static final int WAV_HEADER_BYTES = 44;
    private static final int UPLOAD_BYTES_PER_SECOND = 32_000;

    @TempDir
    static Path folder;
    private static File media;

    // -= Set-up =-
    // AC3's encoder padding puts the first audio timestamp 5 ms below zero in a Matroska file
    @BeforeAll
    static void writeMediaStartingBelowZero() throws Exception {
        media = folder.resolve("below zero.mkv").toFile();
        try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(media, 64, 36, CHANNELS)) {
            recorder.setFormat("matroska");
            recorder.setVideoCodec(avcodec.AV_CODEC_ID_MPEG4);
            recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
            recorder.setFrameRate(FRAMES_PER_SECOND);
            recorder.setAudioCodec(avcodec.AV_CODEC_ID_AC3);
            recorder.setAudioBitrate(192_000);
            recorder.setSampleRate(RATE);
            recorder.start();
            Frame image = new Frame(64, 36, Frame.DEPTH_UBYTE, 3);
            short[] tone = new short[RATE / FRAMES_PER_SECOND * CHANNELS];
            for (int i = 0; i < tone.length; i++) {
                tone[i] = (short) (8_000 * Math.sin(2 * Math.PI * 500 * (i / CHANNELS) / RATE));
            }
            for (int i = 0; i < SECONDS * FRAMES_PER_SECOND; i++) {
                SyntheticClip.fillPixels(image, i);
                recorder.record(image);
                recorder.recordSamples(RATE, CHANNELS, ShortBuffer.wrap(tone.clone()));
            }
            recorder.stop();
        }
        try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(media)) {
            grabber.start();
            assertTrue(grabber.getFormatContext().start_time() < 0, "the test media must start below zero");
        }
    }

    // -= Subtitles =-
    @Test
    void theFirstWindowCanBeReadAndHoldsTheWholeSoundTrack() throws Exception {
        try (AudioWindowReader reader = new AudioWindowReader(media)) {
            AudioWindow window = reader.read(0);

            assertTrue(window.wav().length - WAV_HEADER_BYTES > (SECONDS - 1) * UPLOAD_BYTES_PER_SECOND,
                    "bytes read " + window.wav().length);
        }
    }

    // MPEG-TS from cameras & broadcasts starts late; its subtitles must not appear early by that amount
    @Test
    void soundKeepsItsMediaTimeWhenTheFileStartsLate() throws Exception {
        File late = folder.resolve("starts late.ts").toFile();
        writeLateMediaWithOneBeep(late);
        long containerStartUs;
        try (FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(late)) {
            grabber.start();
            containerStartUs = grabber.getFormatContext().start_time();
        }
        assertTrue(containerStartUs > 1_000_000, "the test media must start late, started at " + containerStartUs);

        try (AudioWindowReader reader = new AudioWindowReader(late)) {
            AudioWindow window = reader.read(0);
            ShortBuffer samples = ByteBuffer.wrap(window.wav(), WAV_HEADER_BYTES,
                    window.wav().length - WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
            int beep = 0;
            while (beep < samples.limit() && Math.abs(samples.get(beep)) < 2_000) {
                beep++;
            }
            long heardAtUs = window.audioStartUs() + beep * 1_000_000L / (UPLOAD_BYTES_PER_SECOND / Short.BYTES);

            assertEquals(containerStartUs + BEEP_SECOND * 1_000_000L, heardAtUs, 100_000, "beep's media time");
            assertTrue(window.coreEndUs() >= containerStartUs + (SECONDS - 1) * 1_000_000L,
                    "subtitles must reach the end of the media, reached " + window.coreEndUs());
        }
    }

    // Streamed recordings often carry no length; they still have sound to subtitle
    @Test
    void soundIsSubtitledWhenTheLengthIsUnknown() throws Exception {
        File endless = folder.resolve("no length.mkv").toFile();
        try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(endless, 64, 36, CHANNELS)) {
            recorder.setFormat("matroska");
            recorder.setOption("live", "1");
            recorder.setVideoCodec(avcodec.AV_CODEC_ID_MPEG4);
            recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
            recorder.setFrameRate(FRAMES_PER_SECOND);
            recorder.setAudioCodec(avcodec.AV_CODEC_ID_AAC);
            recorder.setSampleRate(RATE);
            recorder.start();
            Frame image = new Frame(64, 36, Frame.DEPTH_UBYTE, 3);
            for (int i = 0; i < 20 * FRAMES_PER_SECOND; i++) {
                recorder.record(image);
                recorder.recordSamples(RATE, CHANNELS,
                        ShortBuffer.wrap(new short[RATE / FRAMES_PER_SECOND * CHANNELS]));
            }
            recorder.stop();
        }

        try (AudioWindowReader reader = new AudioWindowReader(endless)) {
            assertTrue(reader.windowCount() >= 2, "windows " + reader.windowCount());
            assertTrue(reader.read(0).wav().length > 10 * UPLOAD_BYTES_PER_SECOND, "first window has its sound");
            assertTrue(reader.read(1).wav().length > 5 * UPLOAD_BYTES_PER_SECOND, "second window has its sound");
            assertTrue(reader.read(3).wav().length <= WAV_HEADER_BYTES, "past the end there is nothing");
        }
    }

    private static void writeLateMediaWithOneBeep(File file) throws Exception {
        try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(file, 176, 144, CHANNELS)) {
            recorder.setFormat("mpegts");
            recorder.setOption("output_ts_offset", "1.4");
            recorder.setVideoCodec(avcodec.AV_CODEC_ID_MPEG2VIDEO);
            recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
            recorder.setFrameRate(FRAMES_PER_SECOND);
            recorder.setAudioCodec(avcodec.AV_CODEC_ID_MP2);
            recorder.setAudioBitrate(192_000);
            recorder.setSampleRate(RATE);
            recorder.start();
            Frame image = new Frame(176, 144, Frame.DEPTH_UBYTE, 3);
            int samplesPerFrame = RATE / FRAMES_PER_SECOND;
            for (int i = 0; i < SECONDS * FRAMES_PER_SECOND; i++) {
                short[] sound = new short[samplesPerFrame * CHANNELS];
                boolean beeping = i / FRAMES_PER_SECOND == BEEP_SECOND;
                for (int s = 0; beeping && s < sound.length; s++) {
                    sound[s] = (short) (12_000 * Math.sin(2 * Math.PI * 500 * (s / CHANNELS) / RATE));
                }
                recorder.record(image);
                recorder.recordSamples(RATE, CHANNELS, ShortBuffer.wrap(sound));
            }
            recorder.stop();
        }
    }

    // -= Seeking =-
    @ParameterizedTest
    @ValueSource(longs = {0, 3_000})
    void frameParallelEngineSeeksBackToTheFirstFrame(long targetUs) throws Exception {
        assertSeeksBackToTheFirstFrame(new FrameParallelEngine<>(List.of(), PixelChecksumConverterStub::new, 3),
                targetUs);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 3_000})
    void singleThreadedEngineSeeksBackToTheFirstFrame(long targetUs) throws Exception {
        assertSeeksBackToTheFirstFrame(new SingleThreadedEngine<>(List.of(), PixelChecksumConverterStub::new),
                targetUs);
    }

    // Repeated, because pressing Home again must work just as well as the first press
    private static void assertSeeksBackToTheFirstFrame(PlaybackEngine<Long> engine, long targetUs) throws Exception {
        try (engine) {
            engine.open(media, 0);
            FrameRecord first = PlaybackDriver.nextFrame(engine);
            FrameRecord second = PlaybackDriver.nextFrame(engine);
            for (int press = 1; press <= 3; press++) {
                engine.seek(targetUs);
                FrameRecord shown = PlaybackDriver.nextFrame(engine);

                assertNotNull(shown, "seek " + press + " ended playback");
                assertEquals(first, shown, "seek " + press + " should show the first frame");
                assertEquals(second, PlaybackDriver.nextFrame(engine), "playback continues after seek " + press);
            }
        }
    }
}
