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

import java.nio.ShortBuffer;
import java.nio.file.Path;

import org.bytedeco.ffmpeg.global.avcodec;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.FFmpegFrameRecorder;
import org.bytedeco.javacv.Frame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unseen media often has 5.1 sound, which most laptops can't output: it must decode as stereo rather than stop the
 * player with "no line supporting 6 channels".
 */
class SurroundMediaTest {

    // -= Variables =-
    private static final int RATE = 48_000;
    private static final int SURROUND = 6;
    private static final int FRAMES_PER_SECOND = 25;

    @TempDir
    Path folder;

    // -= Tests =-
    @Test
    void surroundSoundIsDecodedAsStereo() throws Exception {
        Path media = folder.resolve("surround.mkv");
        try (FFmpegFrameRecorder recorder = new FFmpegFrameRecorder(media.toFile(), 64, 36, SURROUND)) {
            recorder.setFormat("matroska");
            recorder.setVideoCodec(avcodec.AV_CODEC_ID_MPEG4);
            recorder.setPixelFormat(avutil.AV_PIX_FMT_YUV420P);
            recorder.setFrameRate(FRAMES_PER_SECOND);
            recorder.setAudioCodec(avcodec.AV_CODEC_ID_AC3);
            recorder.setAudioBitrate(384_000);
            recorder.setSampleRate(RATE);
            recorder.start();
            Frame image = new Frame(64, 36, Frame.DEPTH_UBYTE, 3);
            for (int i = 0; i < FRAMES_PER_SECOND; i++) {
                recorder.record(image);
                recorder.recordSamples(RATE, SURROUND,
                        ShortBuffer.wrap(new short[RATE / FRAMES_PER_SECOND * SURROUND]));
            }
            recorder.stop();
        }

        try (FFmpegFrameGrabber grabber = VideoSource.start(media.toFile())) {
            assertEquals(2, VideoSource.describe(grabber).audioChannels());
            Frame samples;
            do {
                samples = grabber.grab();
            } while (samples.samples == null);
            assertEquals(2, samples.audioChannels);
        }
    }
}
