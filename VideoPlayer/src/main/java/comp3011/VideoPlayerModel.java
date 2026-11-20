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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import javax.sound.sampled.LineUnavailableException;

import org.bytedeco.javacv.JavaFXFrameConverter;

import javafx.animation.AnimationTimer;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.scene.image.Image;
import javafx.util.Duration;

import comp3011.subtitles.HttpSubtitleClient;
import comp3011.subtitles.SubtitleCue;
import comp3011.subtitles.SubtitlePlayback;
import comp3011.subtitles.SubtitleScheduler;
import comp3011.subtitles.SubtitleStatus;

/**
 * The model part of the video player model-view-controller architecture.
 *
 * <p>
 * Owns the playback clock, seeking logic and audio scheduling, all run on the
 * JavaFX thread. Decoding, frame processing and image conversion are delegated
 * to a {@link PlaybackEngine}. It publishes decoded frames and playback state through
 * callbacks supplied by its owning {@link VideoPlayerController}, keeping it
 * decoupled from the JavaFX view.
 * </p>
 *
 * <p>
 * Subtitles (Assignment 3): owns a {@link SubtitlePlayback} (the on/off switch and the background fetching), reports
 * every displayed frame's media time to it, and decides where subtitles are drawn. {@code -S} instances in the middle
 * of the effect stack are drawn by the frame workers, so later effects apply to them; {@code -S} at the end of the
 * stack (only other {@code -S} or the frame number after it, which can't overlap it), or subtitles switched on without
 * {@code -S}, are drawn at display time over the video, so toggling is instant. All of this runs on the JavaFX thread.
 * </p>
 *
 * <p>
 * Resilience (Assignment 3): every status message goes through {@link PlaybackHealth}. When the media is lost (FFmpeg
 * reports that as end of file), playback stops on the last frame, {@link MediaRecovery} watches for the file, and
 * playback resumes at that position by itself; pause and seek pressed meanwhile apply when it resumes.
 * </p>
 */
public class VideoPlayerModel {
    private static final long NO_SEEK_REQUEST = -1; // Sentinel value used when no seek position is active.
    private static final long FIVE_SECONDS_US = 5_000_000L;
    private static final long AUDIO_LEAD_NS = 30_000_000L;

    private static final double RECOVERY_NOTICE_SECONDS = 4;

    private static final String ENGINE_PROPERTY = "videoplayer.engine";
    private static final String FRAME_PARALLEL_ENGINE = "frame-parallel";
    private static final String SINGLE_THREADED_ENGINE = "single-threaded";
    private static final String WORKERS_PROPERTY = "videoplayer.workers";

    private final PlaybackEngine<Image> engine;
    private final Queue<PendingAudio> pendingAudio = new ArrayDeque<>();
    private final BiConsumer<Integer, Integer> videoSizeChangedHandler;
    private final Consumer<Image> frameReadyHandler;
    private final PlaybackHealth health;
    private final MediaRecovery mediaRecovery = new MediaRecovery(Platform::runLater);
    private final BiConsumer<Boolean, Boolean> playbackStateChangedHandler;
    private final Consumer<Boolean> audioOutputStateChangedHandler;
    private final Consumer<Boolean> subtitlesStateChangedHandler;
    private final Consumer<SubtitleCue> overlaySubtitleHandler;
    private final SubtitlePlayback subtitles;
    // True when subtitles are drawn at display time (trailing -S, or no -S at all) rather than only by workers
    private final boolean subtitlesOverlaid;

    // This is the critical wiring that allows the framework (JavaFX) to call
    // into our model logic every time it goes around its event loop. Every GUI
    // system has an event loop so that button clicks, key presses and window
    // resizes can be responded to. Most offer ways of running additional logic
    // in either idle time (when there are no pending UI events to process) or
    // on a regular heart beat, such as with this JavaFX AnimationTimer. Here
    // we just create a little anonymous local subclass and override the handle
    // method to call the method we want run every heart beat.
    private final AnimationTimer playbackTimer = new AnimationTimer() {
        @Override
        public void handle(long now) {
            pumpPlayback(now);
        }
    };

    private File videoFile; // Path to the media that comes from the command line
    private AudioPlayer audioPlayer; // This is ours. It has some real time buffering smarts.
    private PreparedFrame preparedFrame; // Ours, but is just an Image with some meta-data added.
    private boolean prepareNextFrameQueued; // True only when the event loop needs to call our prepareNextFrame method.
    private boolean playbackOpen; // True when playback is happening.
    private boolean pauseRequested;
    private boolean audioOutputEnabled;
    private boolean audioAvailable;
    private long currentTimestampUs;
    private long videoDurationUs = NO_SEEK_REQUEST;
    private int videoFrameDurationUs;
    private double frameRate;
    private int intFrameRate;
    private long firstTimestampUs = NO_SEEK_REQUEST;
    private long logicalPlaybackBaseUs;
    private long playbackStartNs;
    private long pauseStartedNs;
    private long relativeSeekBaseUs = NO_SEEK_REQUEST;
    private boolean soundUnavailable; // True when this media's sound has no output to play on
    private boolean resumingAfterMediaLoss; // True only while reopening media that came back
    private long lastShownMediaUs; // Media time of the frame on screen, for the overlay & subtitle fetching

    public VideoPlayerModel(
            boolean audioEnabled,
            List<FrameProcessorOption> frameProcessorOptions,
            BiConsumer<Integer, Integer> videoSizeChangedHandler,
            Consumer<Image> frameReadyHandler,
            Consumer<String> statusChangedHandler,
            BiConsumer<Boolean, Boolean> playbackStateChangedHandler,
            Consumer<Boolean> audioOutputStateChangedHandler,
            Consumer<Boolean> subtitlesStateChangedHandler,
            Consumer<SubtitleCue> overlaySubtitleHandler,
            Consumer<Boolean> subtitleWarningHandler) {
        audioOutputEnabled = audioEnabled;
        this.videoSizeChangedHandler = videoSizeChangedHandler;
        this.frameReadyHandler = frameReadyHandler;
        this.health = new PlaybackHealth(statusChangedHandler, subtitleWarningHandler,
                VideoPlayerModel::afterNoticeDelay);
        this.playbackStateChangedHandler = playbackStateChangedHandler;
        this.audioOutputStateChangedHandler = audioOutputStateChangedHandler;
        this.subtitlesStateChangedHandler = subtitlesStateChangedHandler;
        this.overlaySubtitleHandler = overlaySubtitleHandler;
        // Brief: subtitles start on only when --subtitle-frames was given
        boolean subtitlesRequested = frameProcessorOptions.contains(FrameProcessorOption.SUBTITLE);
        this.subtitles = new SubtitlePlayback(new HttpSubtitleClient(HttpSubtitleClient.DEFAULT_ENDPOINT),
                subtitlesRequested, this::onSubtitleStatus,
                SubtitleScheduler.Settings.DEFAULTS);
        // Built once, in command-line order, so each effect's instance index & random seed match the reference
        List<FrameProcessor> frameProcessors = frameProcessorOptions.stream()
                .map(FrameProcessorOption::createFrameProcessor)
                .toList();
        frameProcessors.stream()
                .filter(SubtitleFrameProcessor.class::isInstance)
                .forEach(processor -> ((SubtitleFrameProcessor) processor).bind(subtitles));
        List<FrameProcessor> workerProcessors = withoutTrailingSubtitles(frameProcessors);
        this.subtitlesOverlaid = !subtitlesRequested || workerProcessors.size() < frameProcessors.size();
        this.engine = createPlaybackEngine(workerProcessors);
    }

    // Arrives on the subtitle scheduler thread; the monitor is confined to the JavaFX thread
    private void onSubtitleStatus(SubtitleStatus status) {
        System.out.println("Subtitles: " + status);
        Platform.runLater(() -> health.subtitleStatus(status));
    }

    private static void afterNoticeDelay(Runnable task) {
        PauseTransition delay = new PauseTransition(Duration.seconds(RECOVERY_NOTICE_SECONDS));
        delay.setOnFinished(_ -> task.run());
        delay.play();
    }

    // Only -S & the corner frame number after it means the same picture at display time, w/ instant toggling
    static List<FrameProcessor> withoutTrailingSubtitles(List<FrameProcessor> frameProcessors) {
        List<FrameProcessor> workerProcessors = new ArrayList<>(frameProcessors);
        for (int at = workerProcessors.size() - 1; at >= 0; at--) {
            FrameProcessor processor = workerProcessors.get(at);
            if (processor instanceof SubtitleFrameProcessor) {
                workerProcessors.remove(at);
            } else if (!(processor instanceof FrameNumberer)) {
                break;
            }
        }
        return List.copyOf(workerProcessors);
    }

    // Engine chosen by system property, not a CLI option, so the help text stays exactly as specified
    private static PlaybackEngine<Image> createPlaybackEngine(List<FrameProcessor> frameProcessors) {
        String engineName = System.getProperty(ENGINE_PROPERTY, FRAME_PARALLEL_ENGINE);
        return switch (engineName) {
            case FRAME_PARALLEL_ENGINE ->
                    new FrameParallelEngine<>(frameProcessors, JavaFXFrameConverter::new, workerCount());
            case SINGLE_THREADED_ENGINE -> new SingleThreadedEngine<>(frameProcessors, JavaFXFrameConverter::new);
            default -> throw new IllegalArgumentException("Unknown " + ENGINE_PROPERTY + " '" + engineName
                    + "', expected '" + FRAME_PARALLEL_ENGINE + "' or '" + SINGLE_THREADED_ENGINE + "'");
        };
    }

    // A typo must stop the player loudly, never fall back silently to some other worker count
    private static int workerCount() {
        String value = System.getProperty(WORKERS_PROPERTY);
        // "auto" is the pom's default, handed over by javafx:run when no count is given
        if (value == null || value.trim().equals("auto")) {
            return FrameParallelEngine.defaultWorkerCount();
        }
        int workers = Integer.parseInt(value.trim());
        if (workers < 1) {
            throw new IllegalArgumentException(WORKERS_PROPERTY + " must be at least 1, was " + workers);
        }
        return workers;
    }

    public void play(File file) {
        videoFile = file;
        videoDurationUs = NO_SEEK_REQUEST;
        videoFrameDurationUs = 0;
        startPlayback(0, false, NO_SEEK_REQUEST);
    }

    public void startOver() {
        if (videoFile == null) {
            return;
        }

        seekTo(0);
    }

    public void backFiveSeconds() {
        seekRelative(-FIVE_SECONDS_US);
    }

    public void forwardFiveSeconds() {
        seekRelative(FIVE_SECONDS_US);
    }

    public void togglePause() {
        // While the media is away this only chooses whether to come back paused
        if (mediaRecovery.isWaiting()) {
            pauseRequested = !pauseRequested;
            notifyPlaybackStateChanged();
            return;
        }
        if (!playbackOpen) {
            if (videoFile != null) {
                startPlayback(displayableSeekTimestamp(currentTimestampUs), false, currentTimestampUs);
            }
            return;
        }

        pauseRequested = !pauseRequested;
        relativeSeekBaseUs = NO_SEEK_REQUEST;

        if (pauseRequested) {
            pauseStartedNs = System.nanoTime();
            flushAudioOutput();
        } else {
            resumePlaybackClock(System.nanoTime());
        }

        notifyPlaybackStateChanged();
    }

    public void toggleAudioOutput() {
        audioOutputEnabled = !audioOutputEnabled;
        // Queued audio is kept: decoded ahead of time, it is what plays the instant sound returns
        flushAudioOutput();
        notifyAudioOutputStateChanged();
    }

    public boolean isAudioOutputEnabled() {
        return audioOutputEnabled;
    }

    // Overlay changes at once; worker-drawn subtitles follow once already-processed frames have been shown
    public void toggleSubtitles() {
        subtitles.setEnabled(!subtitles.isEnabled());
        subtitlesStateChangedHandler.accept(subtitles.isEnabled());
        showOverlaySubtitle();
    }

    public boolean isSubtitlesEnabled() {
        return subtitles.isEnabled();
    }

    public void stopPlayback() {
        mediaRecovery.cancel();
        closePlaybackResources();
        currentTimestampUs = 0;
        pauseRequested = false;
        notifyStatusChanged("Stopped");
        notifyFrameReady(null);
        overlaySubtitleHandler.accept(null);
        notifyPlaybackStateChanged();
    }

    // Subtitle threads outlive individual playbacks of the same file, so they stop only here
    public void shutdown() {
        mediaRecovery.close();
        closePlaybackResources();
        subtitles.close();
    }

    private void seekRelative(long offsetUs) {
        if (videoFile == null) {
            return;
        }

        long baseTimestampUs = relativeSeekBaseUs != NO_SEEK_REQUEST
                ? relativeSeekBaseUs
                : currentTimestampUs;
        seekTo(baseTimestampUs + offsetUs);
    }

    private void seekTo(long timestampUs) {
        long logicalTimestampUs = clampSeekTimestamp(timestampUs);
        long grabTimestampUs = displayableSeekTimestamp(logicalTimestampUs);

        // While the media is away a seek only moves the position to resume from
        if (mediaRecovery.isWaiting()) {
            currentTimestampUs = logicalTimestampUs;
            relativeSeekBaseUs = logicalTimestampUs;
            return;
        }
        if (!playbackOpen) {
            startPlayback(grabTimestampUs, pauseRequested, logicalTimestampUs);
            return;
        }

        try {
            engine.seek(grabTimestampUs);
            // Tell the subtitle fetcher now, so the new position is fetched before its first frame arrives
            subtitles.playheadAt(grabTimestampUs);
            resetPlaybackClock(logicalTimestampUs);
            flushAudioOutput();
            prepareNextFrame();
            notifyPlaybackStateChanged();
        } catch (Exception e) {
            handlePlaybackError(e);
        }
    }

    private void startPlayback(long startTimestampUs, boolean initiallyPaused, long initialRelativeSeekBaseUs) {
        closePlaybackResources();

        pauseRequested = initiallyPaused;
        currentTimestampUs = initialRelativeSeekBaseUs != NO_SEEK_REQUEST
                ? initialRelativeSeekBaseUs
                : startTimestampUs;
        relativeSeekBaseUs = initialRelativeSeekBaseUs;

        notifyStatusChanged(videoFile.getName());

        try {
            openPlaybackResources(startTimestampUs);
            mediaRecovery.opened(videoFile);
            health.mediaLost(false);
            if (soundUnavailable) {
                notifyStatusChanged(videoFile.getName() + " (sound unavailable)");
            }
            subtitles.open(videoFile);
            subtitles.playheadAt(startTimestampUs);
            resetPlaybackClock(currentTimestampUs);
            playbackOpen = true;
            playbackTimer.start();
            prepareNextFrame();
            notifyPlaybackStateChanged();
        } catch (Exception e) {
            handlePlaybackError(e);
        }
    }

    private void openPlaybackResources(long startTimestampUs) throws Exception {
        PlaybackEngine.MediaInfo media = engine.open(videoFile, startTimestampUs);

        notifyVideoSizeChanged(media.imageWidth(), media.imageHeight());

        frameRate = media.frameRate();
        intFrameRate = (int) Math.round(frameRate);
        videoFrameDurationUs = media.videoFrameDurationUs();
        videoDurationUs = media.durationUs() > 0
                ? media.durationUs()
                : NO_SEEK_REQUEST;

        audioAvailable = media.hasAudio();
        audioPlayer = new AudioPlayer();
        soundUnavailable = false;
        if (audioAvailable) {
            try {
                audioPlayer.open(media.sampleRate(), media.audioChannels());
            } catch (LineUnavailableException | IllegalArgumentException noOutput) {
                // No speakers for this format must cost the sound only, never the picture or the subtitles
                System.err.println("Playing without sound: " + noOutput.getMessage());
                audioPlayer.close();
                audioPlayer = null;
                audioAvailable = false;
                soundUnavailable = true;
            }
        }
    }

    private void resetPlaybackClock(long logicalTimestampUs) {
        pendingAudio.clear();
        preparedFrame = null;
        currentTimestampUs = logicalTimestampUs;
        relativeSeekBaseUs = logicalTimestampUs;
        firstTimestampUs = NO_SEEK_REQUEST;
        logicalPlaybackBaseUs = logicalTimestampUs;
        playbackStartNs = 0;
        pauseStartedNs = pauseRequested ? System.nanoTime() : 0;
    }

    private void resumePlaybackClock(long now) {
        if (pauseStartedNs > 0 && playbackStartNs > 0) {
            playbackStartNs += now - pauseStartedNs;
        }
        pauseStartedNs = 0;
    }

    private void prepareNextFrame() {
        if (!playbackOpen || preparedFrame != null) {
            return;
        }

        try {
            preparedFrame = readNextVideoFrame();
        } catch (Exception e) {
            handlePlaybackError(e);
        }
    }

    private PreparedFrame readNextVideoFrame() throws Exception {
        PlaybackEngine.DecodedFrame<Image> frame = engine.pollFrame();
        if (frame == null) {
            if (engine.isEndOfMedia()) {
                if (mediaRecovery.wasInterrupted(videoFile, currentTimestampUs, videoDurationUs)) {
                    waitForMedia();
                } else {
                    finishPlayback();
                }
            }
            return null;
        }

        // Audio due before the anchor is written in one burst & stays queued, so the anchor sets audio latency
        if (firstTimestampUs == NO_SEEK_REQUEST) {
            firstTimestampUs = frame.timestampUs();
            playbackStartNs = frame.clockAnchorNs();
            if (pauseRequested) {
                pauseStartedNs = playbackStartNs;
            }
        }

        long relativeTimestampUs = Math.max(0, frame.timestampUs() - firstTimestampUs);
        long logicalTimestampUs = logicalPlaybackBaseUs + relativeTimestampUs;
        long targetTimeNs = playbackStartNs + relativeTimestampUs * 1_000L;

        return new PreparedFrame(
                frame.image(),
                frame.frameNumber(),
                frame.timestampUs(),
                logicalTimestampUs,
                targetTimeNs,
                frame.preparedAtNs());
    }

    // This is called on a heart beat by the GUI thread. We want to be co-operative here by (a) not blocking, and (b)
    // getting our required work out of the way quickly so that we can return control flow to the JavaFX event loop for
    // handling user interaction with the GUI and rendering. We have three jobs: (1) keep audio flowing if sound is on,
    // (2) display a frame if it is due and (3) prepare the next frame if we're in the window after the previous frame
    // has gone to the display. We don't buffer frames here, just handling them one at a time. Not a great architecture,
    // living on the edge a bit, but can't do much better on a single thread.
    // The frame-parallel engine does buffer ahead on its own threads; this describes the single-threaded engine
    private void pumpPlayback(long now) {
        if (!playbackOpen) {
            return;
        }

        // Task (1)
        engine.drainAudio(this::queueAudio);
        writeDueAudio(now);

        // Task (2)
        if (preparedFrame != null && preparedFrame.targetTimeNs() <= now) {
            // We have a prepared frame ready to go and it is due (or just past due!) so get it up on screen ASAP!
            displayPreparedFrame(now);
        }

        // Task (3). We'll try and be nice to the GUI event loop here by queueing the prepareNextFrame call rather than
        // hogging the thread and doing it here, hence the tricky callback and use of prepareNextFrameQueued. Feel free
        // to replace this whole block with simple linear control flow logic
        // such as: if (!pauseRequested && preparedFrame == null) prepareNextFrame();
        // to compare.
        // Only the single-threaded engine prepares slowly here; the frame-parallel engine's poll returns at once
        // A paused player still prepares the first frame after a seek, as the original did synchronously
        boolean firstFramePending = firstTimestampUs == NO_SEEK_REQUEST;
        if ((!pauseRequested || firstFramePending) && preparedFrame == null && !prepareNextFrameQueued) {
            prepareNextFrameQueued = true;
            Platform.runLater(() -> {
                prepareNextFrameQueued = false;

                if (!pauseRequested || firstTimestampUs == NO_SEEK_REQUEST) {
                    prepareNextFrame();
                }
            });
        }
    }

    private void displayPreparedFrame(long now) {
        PreparedFrame frame = preparedFrame;
        preparedFrame = null;
        currentTimestampUs = frame.logicalTimestampUs();
        relativeSeekBaseUs = NO_SEEK_REQUEST;

        // Dump some logging to the console once per second so that real time performance can be monitored.
        if (intFrameRate > 0 && frame.frameNumber() % intFrameRate == 0) {
            long remainingUs = (frame.targetTimeNs() - frame.preparedAtNs()) / 1_000L;
            if (remainingUs < 0) {
                System.out.printf("Frame headroom is \u001B[31m%5dus\u001B[0m out of %dus spare.%n",
                        remainingUs,
                        videoFrameDurationUs);
            } else {
                System.out.printf("Frame headroom is \u001B[32m%5dus\u001B[0m out of %dus spare.%n",
                        remainingUs,
                        videoFrameDurationUs);
            }
        }

        notifyFrameReady(frame.image());
        lastShownMediaUs = frame.mediaTimestampUs();
        subtitles.playheadAt(lastShownMediaUs);
        showOverlaySubtitle();
    }

    // The overlay shows the cue for the frame on screen, or nothing when subtitles are off or drawn by workers
    private void showOverlaySubtitle() {
        boolean showing = subtitlesOverlaid && subtitles.isEnabled();
        overlaySubtitleHandler.accept(showing ? subtitles.cueAt(lastShownMediaUs) : null);
    }

    private void queueAudio(PlaybackEngine.AudioPacket audio) {
        if (audioPlayer == null) {
            return;
        }

        pendingAudio.add(new PendingAudio(audio.timestampUs(), audio.samples()));
    }

    private void writeDueAudio(long now) {
        // Handle some obvious early exits
        if (audioPlayer == null) {
            pendingAudio.clear();
            return;
        }
        if (pauseRequested || firstTimestampUs == NO_SEEK_REQUEST || playbackStartNs <= 0) {
            return;
        }

        // Here is the real time dependent logic
        long dueTimestampUs = firstTimestampUs + (now + AUDIO_LEAD_NS - playbackStartNs) / 1_000L;
        // Muted audio still falls due silently, so unmuting resumes at the current position w/o a burst
        if (!audioOutputEnabled) {
            while (!pendingAudio.isEmpty() && pendingAudio.peek().timestampUs() <= dueTimestampUs) {
                pendingAudio.remove();
            }
            return;
        }
        while (!pendingAudio.isEmpty()) {
            PendingAudio audio = pendingAudio.peek();
            if (audio.timestampUs() > dueTimestampUs) {
                return;
            }

            int written = audioPlayer.write(audio.samples(), audio.offset(), audio.remaining());
            if (written <= 0) {
                return;
            }

            audio.advance(written);
            if (!audio.finished()) {
                return;
            }
            pendingAudio.remove();
        }
    }

    private void finishPlayback() {
        long endTimestampUs = videoDurationUs != NO_SEEK_REQUEST
                ? videoDurationUs
                : currentTimestampUs;

        closePlaybackResources();
        pauseRequested = true;
        currentTimestampUs = endTimestampUs;
        relativeSeekBaseUs = endTimestampUs;
        health.playbackEnded("Playback finished");
        notifyPlaybackStateChanged();
    }

    private void handlePlaybackError(Exception e) {
        // A missing file is recoverable, as is a drive that's mounted but not yet ready to reopen
        if (resumingAfterMediaLoss || !mediaRecovery.isIntact(videoFile)) {
            System.err.println("Media unavailable, waiting for it: " + e.getMessage());
            waitForMedia();
            return;
        }
        e.printStackTrace();
        closePlaybackResources();
        pauseRequested = false;
        health.playbackEnded("Error: " + e.getMessage());
        notifyPlaybackStateChanged();
    }

    // The last frame stays on screen; position & paused state are kept for the return
    private void waitForMedia() {
        closePlaybackResources();
        relativeSeekBaseUs = currentTimestampUs;
        // An early end of a readable file (some containers overstate their length) is re-checked without an alarm
        if (resumingAfterMediaLoss || !mediaRecovery.isIntact(videoFile)) {
            health.mediaLost(true);
        }
        mediaRecovery.awaitReturn(videoFile, currentTimestampUs, this::resumeAfterMediaLoss);
        notifyPlaybackStateChanged();
    }

    private void resumeAfterMediaLoss() {
        resumingAfterMediaLoss = true;
        try {
            startPlayback(displayableSeekTimestamp(currentTimestampUs), pauseRequested, currentTimestampUs);
        } finally {
            resumingAfterMediaLoss = false;
        }
    }

    private void closePlaybackResources() {
        playbackTimer.stop();
        playbackOpen = false;
        preparedFrame = null;
        pendingAudio.clear();
        firstTimestampUs = NO_SEEK_REQUEST;
        playbackStartNs = 0;
        pauseStartedNs = 0;
        audioAvailable = false;

        if (audioPlayer != null) {
            audioPlayer.close();
            audioPlayer = null;
        }

        engine.close();
    }

    private long clampSeekTimestamp(long timestampUs) {
        long clampedTimestampUs = Math.max(0, timestampUs);
        long durationUs = videoDurationUs;
        if (durationUs != NO_SEEK_REQUEST) {
            clampedTimestampUs = Math.min(clampedTimestampUs, durationUs);
        }
        return clampedTimestampUs;
    }

    private long displayableSeekTimestamp(long logicalTimestampUs) {
        long durationUs = videoDurationUs;
        if (durationUs == NO_SEEK_REQUEST || logicalTimestampUs < durationUs) {
            return logicalTimestampUs;
        }

        int frameDurationUs = videoFrameDurationUs;
        if (frameDurationUs <= 0) {
            return Math.max(0, durationUs - 1);
        }

        return Math.max(0, durationUs - frameDurationUs);
    }

    private void flushAudioOutput() {
        if (audioPlayer != null) {
            audioPlayer.flush();
        }
    }

    private void notifyVideoSizeChanged(int width, int height) {
        videoSizeChangedHandler.accept(width, height);
    }

    private void notifyFrameReady(Image image) {
        frameReadyHandler.accept(image);
    }

    private void notifyStatusChanged(String status) {
        health.normalStatus(status);
    }

    private void notifyPlaybackStateChanged() {
        playbackStateChangedHandler.accept(playbackOpen || mediaRecovery.isWaiting(), pauseRequested);
    }

    private void notifyAudioOutputStateChanged() {
        audioOutputStateChangedHandler.accept(audioOutputEnabled);
    }

    private record PreparedFrame(
            Image image,
            int frameNumber,
            long mediaTimestampUs,
            long logicalTimestampUs,
            long targetTimeNs,
            long preparedAtNs) {
    }

    private static class PendingAudio {
        private final long timestampUs;
        private final byte[] samples;
        private int offset;

        PendingAudio(long timestampUs, byte[] samples) {
            this.timestampUs = timestampUs;
            this.samples = samples;
        }

        long timestampUs() {
            return timestampUs;
        }

        byte[] samples() {
            return samples;
        }

        int offset() {
            return offset;
        }

        int remaining() {
            return samples.length - offset;
        }

        void advance(int byteCount) {
            offset += byteCount;
        }

        boolean finished() {
            return offset >= samples.length;
        }
    }
}
