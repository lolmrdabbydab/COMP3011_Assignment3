/*
 * Starter code supplied for Adelaide University COMP3011 Assignment 2.
 * Students are free to modify this file for assessment purposes.
 *
 * Authors:
 *   1. Simon Ratcliffe, in collaboration with GPT-5.6 Terra
 *   2. Thai Le, a1919965
 *
 * Copyright 2026 Simon Ratcliffe
 */
package comp3011;

import java.io.File;

import org.bytedeco.ffmpeg.avformat.AVFormatContext;
import org.bytedeco.ffmpeg.avformat.AVStream;
import org.bytedeco.ffmpeg.global.avutil;
import org.bytedeco.javacv.FFmpegFrameGrabber;
import org.bytedeco.javacv.Frame;
import org.bytedeco.javacv.FrameGrabber;

/**
 * Opens, seeks and describes media the same way for every engine, so all engines decode identical frames.
 *
 * <p>Sound with more than two channels (5.1, 7.1) is decoded as a stereo down-mix, because most laptops have no output
 * line for it and Java Sound then refuses to open one. Stateless; each grabber belongs to the caller.
 */
final class VideoSource {

    private static final int SAME_AS_FILE = 0;
    private static final int STEREO = 2;

    private VideoSource() {
    }

    // -= Functions =-
    // Colour images & 16-bit samples: the formats every effect & the audio player expect
    static FFmpegFrameGrabber start(File videoFile) throws Exception {
        FFmpegFrameGrabber grabber = start(videoFile, SAME_AS_FILE);
        if (grabber.getAudioChannels() <= STEREO) {
            return grabber;
        }
        // The channel count is only known after opening, so surround media is opened again as stereo
        grabber.close();
        return start(videoFile, STEREO);
    }

    private static FFmpegFrameGrabber start(File videoFile, int audioChannels) throws Exception {
        FFmpegFrameGrabber grabber = new FFmpegFrameGrabber(videoFile);
        if (audioChannels != SAME_AS_FILE) {
            grabber.setAudioChannels(audioChannels);
        }
        grabber.setImageMode(FrameGrabber.ImageMode.COLOR);
        grabber.setSampleMode(FrameGrabber.SampleMode.SHORT);
        grabber.start();
        return grabber;
    }

    static PlaybackEngine.MediaInfo describe(FFmpegFrameGrabber grabber) {
        double frameRate = grabber.getFrameRate();
        return new PlaybackEngine.MediaInfo(
                grabber.getImageWidth(),
                grabber.getImageHeight(),
                frameRate,
                frameDurationUs(frameRate),
                grabber.getLengthInTime(),
                grabber.hasAudio(),
                grabber.getSampleRate(),
                grabber.getAudioChannels());
    }

    // JavaCV's seek discards up to 1000 frames if none lies at or before the target, so reopen at the start
    static void seek(FFmpegFrameGrabber grabber, long targetUs) throws Exception {
        long firstFrameEndsUs = firstFrameOffsetUs(grabber) + Math.max(1, frameDurationUs(grabber.getFrameRate()));
        if (targetUs < firstFrameEndsUs) {
            grabber.restart();
        } else {
            grabber.setTimestamp(targetUs);
        }
    }

    // Seek targets count from the container's start, which can precede the first picture, even below zero
    private static long firstFrameOffsetUs(FFmpegFrameGrabber grabber) {
        AVFormatContext container = grabber.getFormatContext();
        int video = grabber.getVideoStream();
        if (video < 0 || container.start_time() == avutil.AV_NOPTS_VALUE) {
            return 0;
        }
        AVStream stream = container.streams(video);
        if (stream.start_time() == avutil.AV_NOPTS_VALUE) {
            return 0;
        }
        long firstFrameUs = 1_000_000L * stream.start_time() * stream.time_base().num() / stream.time_base().den();
        return Math.max(0, firstFrameUs - container.start_time());
    }

    static int frameDurationUs(double frameRate) {
        return frameRate > 0
                ? (int) Math.round(1_000_000.0 / frameRate)
                : 0;
    }

    // Built from the first decoded image, whose depth, channels & stride the effects must match
    static InfoVideo videoInfo(String mediaName, int totalVideoFrames, Frame firstImage, double frameRate,
            int pixelFormat) {
        return new InfoVideo(
                mediaName,
                totalVideoFrames,
                firstImage.imageWidth,
                firstImage.imageHeight,
                firstImage.imageDepth,
                firstImage.imageChannels,
                firstImage.imageStride,
                frameRate,
                (int) Math.round(frameRate),
                frameDurationUs(frameRate),
                pixelFormat);
    }

    // The file name w/o extension seeds every effect, so it must be identical for every engine
    static String mediaName(File file) {
        String fileName = file.getName();
        int extensionStart = fileName.lastIndexOf('.');
        if (extensionStart <= 0) {
            return fileName;
        }
        return fileName.substring(0, extensionStart);
    }
}
