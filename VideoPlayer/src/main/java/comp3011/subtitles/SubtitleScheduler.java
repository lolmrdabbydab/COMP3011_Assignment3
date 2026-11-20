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
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import comp3011.NamedThreadFactory;

/**
 * Keeps subtitles available just ahead of the playhead: reads audio windows, uploads them, and publishes the result.
 *
 * <p><b>Threads.</b> One {@code subtitle-scheduler} thread owns every mutable field marked "confined" below and the
 * {@link WindowSource} (decoder); all other threads only post tasks to it, so this state needs no locks (confinement).
 * A fixed pool of {@code subtitle-request} threads, one per allowed in-flight upload, does the blocking HTTP calls and
 * posts each result back to the scheduler thread as a task. The current {@link SubtitleTimeline} is published through
 * a {@code volatile} field as an immutable snapshot, read lock-free by frame workers and the JavaFX thread.
 *
 * <p><b>Policy.</b> While enabled, the scheduler wants the window under the playhead, then the next
 * {@code lookaheadWindows}; it starts the first wanted window that is neither done, in flight, nor waiting out a retry
 * delay, up to {@code maxRequestsInFlight} at once. A seek just moves the playhead, so the new position comes next;
 * windows already transcribed are never fetched again (client-side cache). Failures wait with capped exponential
 * backoff plus jitter (unavailable) or a long fixed delay (key refused, or any other failure), then are retried
 * automatically; one fresh transcription (a cache hit proves nothing about the cloud service, unless it completes
 * everything wanted), or switching subtitles on, retries every waiting window at once, so recovery doesn't sit out old
 * delays. An outage stays reported until a success, so the message can't flicker during retries. Unreadable media or
 * sound is retried on one timer, not once per displayed frame. Every upload posts an outcome, whatever was thrown, so
 * an upload slot can't be lost. While disabled, no new audio is uploaded (privacy and cost). Status changes are
 * reported to a listener on the scheduler thread.
 *
 * <p><b>Shutdown.</b> {@link #close()} posts a final task that marks the scheduler closed and closes the decoder on its
 * own thread, stops accepting tasks, and interrupts in-flight uploads. Results that arrive afterwards can't be posted
 * (the executor rejects them), so a closed scheduler never changes its timeline.
 */
public final class SubtitleScheduler implements AutoCloseable {

    /**
     * Tuning values; {@link #DEFAULTS} is what the player uses.
     *
     * @param lookaheadWindows    windows to fetch ahead of the one under the playhead
     * @param maxRequestsInFlight concurrent uploads allowed
     * @param firstRetryDelay     delay after the first "unavailable" failure of a window
     * @param maxRetryDelay       cap on the exponential delay
     * @param rejectedRetryDelay  delay after a "rejected" failure
     */
    public record Settings(int lookaheadWindows, int maxRequestsInFlight, Duration firstRetryDelay,
            Duration maxRetryDelay, Duration rejectedRetryDelay) {

        /** About 24 s of read-ahead, two uploads at once, retries from 1 s up to 5 s, 30 s after a rejection. */
        public static final Settings DEFAULTS = new Settings(2, 2, Duration.ofSeconds(1), Duration.ofSeconds(5),
                Duration.ofSeconds(30));
    }

    private enum Phase { REQUESTED, READY, FAILED }

    // Immutable per-window state; replaced, never mutated
    private record WindowState(Phase phase, int failures, long retryAtNs, boolean rejected,
            WindowTranscript transcript) {
    }

    // -= Variables =-
    private static final System.Logger log = System.getLogger(SubtitleScheduler.class.getName());
    private static final Duration MEDIA_RETRY_DELAY = Duration.ofSeconds(1);
    private static final long SHUTDOWN_WAIT_MS = 2_000;

    private final ScheduledThreadPoolExecutor coordinator;
    private final ExecutorService requests;
    private final Callable<? extends WindowSource> sourceOpener;
    private final TranscriptionClient client;
    private final Consumer<SubtitleStatus> statusListener;
    private final Settings settings;

    // Published snapshot: written only by the scheduler thread, read by any thread
    private volatile SubtitleTimeline timeline = SubtitleTimeline.EMPTY;

    // Confined to the scheduler thread
    private WindowSource source;
    private final Map<Integer, WindowState> windows = new HashMap<>();
    private List<Integer> wanted = List.of();
    private long playheadUs;
    private boolean enabled;
    private boolean closed;
    private int inFlight;
    private SubtitleStatus mediaProblem; // MEDIA_UNAVAILABLE or AUDIO_UNREADABLE, null while readable
    private long mediaRetryAtNs;
    private boolean serviceFailing;
    private SubtitleStatus serviceRefusal; // REJECTED or FAILED, null for an outage
    private SubtitleStatus status;

    // -= Constructors =-
    /**
     * Starts a scheduler for one opened media file; the source is opened on the scheduler thread.
     *
     * @param sourceOpener   opens the media's audio (e.g. {@code () -> new AudioWindowReader(file)})
     * @param client         uploads windows to the subtitle service
     * @param statusListener told about status changes, on the scheduler thread (hop to the UI thread yourself)
     * @param settings       tuning values
     * @param enabled        whether subtitles start switched on
     */
    public SubtitleScheduler(Callable<? extends WindowSource> sourceOpener, TranscriptionClient client,
            Consumer<SubtitleStatus> statusListener, Settings settings, boolean enabled) {
        this.sourceOpener = sourceOpener;
        this.client = client;
        this.statusListener = statusListener;
        this.settings = settings;
        this.enabled = enabled;
        this.coordinator = new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("subtitle-scheduler"));
        // Pending retry timers must not delay shutdown
        this.coordinator.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
        this.requests = Executors.newFixedThreadPool(settings.maxRequestsInFlight(),
                new NamedThreadFactory("subtitle-request"));
        post(this::openSource);
    }

    // -= Functions (any thread) =-
    /**
     * Switches subtitles on or off; while off nothing new is uploaded.
     *
     * @param on true to fetch and show subtitles
     */
    public void setEnabled(boolean on) {
        post(() -> {
            enabled = on;
            if (on) {
                retryWaitingWindowsNow();
            }
            reconcile();
        });
    }

    /**
     * Reports the media time now playing (call per displayed frame and after every seek).
     *
     * @param mediaUs media time in microseconds
     */
    public void playheadAt(long mediaUs) {
        post(() -> {
            playheadUs = mediaUs;
            reconcile();
        });
    }

    /**
     * The latest published subtitles; cheap enough to call per frame from any thread.
     *
     * @return the current immutable timeline
     */
    public SubtitleTimeline timeline() {
        return timeline;
    }

    /**
     * Stops all subtitle work; safe to call more than once and from any thread except the scheduler's own.
     */
    @Override
    public void close() {
        post(() -> {
            closed = true;
            if (source != null) {
                source.close();
            }
        });
        coordinator.shutdown();
        requests.shutdownNow();
        awaitTermination(coordinator, "subtitle-scheduler");
        awaitTermination(requests, "subtitle-request");
    }

    // -= Functions (scheduler thread only) =-
    // Opening can fail (e.g. drive missing): report it & retry on a timer instead of giving up
    private void openSource() {
        if (closed) {
            return;
        }
        try {
            source = sourceOpener.call();
            mediaProblem = null;
        } catch (Exception e) {
            log.log(System.Logger.Level.WARNING, "Subtitle audio unavailable, retrying: " + e.getMessage());
            mediaProblem = problemBehind(e);
            updateStatus();
            schedule(this::openSource, MEDIA_RETRY_DELAY);
            return;
        }
        reconcile();
    }

    // Starts as many wanted windows as the in-flight limit allows; idempotent, run after every event
    private void reconcile() {
        if (closed || source == null) {
            updateStatus();
            return;
        }
        long now = System.nanoTime();
        // Playhead reports arrive every frame: they must not each retry an unreadable file
        boolean waitingForMedia = mediaProblem != null && now < mediaRetryAtNs;
        if (enabled && !waitingForMedia) {
            try {
                wanted = wantedWindows();
                for (int index : wanted) {
                    if (inFlight >= settings.maxRequestsInFlight()) {
                        break;
                    }
                    WindowState state = windows.get(index);
                    boolean waiting = state != null && state.phase() == Phase.FAILED && state.retryAtNs() > now;
                    if (state == null || (state.phase() == Phase.FAILED && !waiting)) {
                        start(index, state == null ? 0 : state.failures());
                    }
                }
                mediaProblem = null;
            } catch (IOException e) {
                log.log(System.Logger.Level.WARNING, "Subtitle audio unreadable, retrying: " + e.getMessage());
                mediaProblem = problemBehind(e);
                mediaRetryAtNs = System.nanoTime() + MEDIA_RETRY_DELAY.toNanos();
                schedule(this::reconcile, MEDIA_RETRY_DELAY);
            }
        }
        updateStatus();
    }

    // Window under the playhead first, then the ones after it
    private List<Integer> wantedWindows() throws IOException {
        List<Integer> wanted = new ArrayList<>();
        int count = source.windowCount();
        if (count == 0) {
            return wanted;
        }
        int current = source.indexAt(playheadUs);
        for (int index = current; index <= current + settings.lookaheadWindows() && index < count; index++) {
            wanted.add(index);
        }
        return wanted;
    }

    // Decodes on this thread (the source is confined here), uploads on a request thread
    private void start(int index, int failuresSoFar) throws IOException {
        AudioWindow window = source.read(index);
        try {
            requests.execute(() -> upload(window, failuresSoFar));
        } catch (RejectedExecutionException closing) {
            return;
        }
        windows.put(index, new WindowState(Phase.REQUESTED, failuresSoFar, 0, false, null));
        inFlight++;
    }

    // Runs on a request thread; touches no scheduler state, only posts the outcome back
    private void upload(AudioWindow window, int failuresSoFar) {
        try {
            WindowTranscript transcript = client.transcribe(window);
            post(() -> onTranscribed(transcript));
        } catch (SubtitlesUnavailableException e) {
            post(() -> onFailed(window.index(), failuresSoFar + 1, e, null));
        } catch (SubtitlesRejectedException e) {
            post(() -> onFailed(window.index(), failuresSoFar + 1, e, SubtitleStatus.REJECTED));
        } catch (SubtitlesFailedException e) {
            post(() -> onFailed(window.index(), failuresSoFar + 1, e, SubtitleStatus.FAILED));
        } catch (Throwable unexpected) {
            // Errors too: without an outcome this upload's slot would never be freed
            log.log(System.Logger.Level.ERROR, "Subtitle upload failed unexpectedly", unexpected);
            post(() -> onFailed(window.index(), failuresSoFar + 1, unexpected, SubtitleStatus.FAILED));
        }
    }

    private void onTranscribed(WindowTranscript transcript) {
        if (closed) {
            return;
        }
        inFlight--;
        windows.put(transcript.index(), new WindowState(Phase.READY, 0, 0, false, transcript));
        publishTimeline();
        // A cache hit still works while the internet is down, so on its own it isn't proof of recovery
        if (!transcript.cached() || wanted.stream().allMatch(this::isReady)) {
            serviceFailing = false;
            serviceRefusal = null;
            retryWaitingWindowsNow();
        }
        reconcile();
    }

    private void onFailed(int index, int failures, Throwable cause, SubtitleStatus refusal) {
        if (closed) {
            return;
        }
        inFlight--;
        serviceFailing = true;
        serviceRefusal = refusal;
        boolean rejected = refusal != null;
        Duration delay = rejected ? settings.rejectedRetryDelay() : backoff(failures);
        windows.put(index, new WindowState(Phase.FAILED, failures, System.nanoTime() + delay.toNanos(), rejected,
                null));
        log.log(System.Logger.Level.WARNING, "Subtitle window " + index + " failed (attempt " + failures
                + "), retrying in " + delay.toMillis() + " ms: " + cause.getMessage());
        schedule(this::reconcile, delay);
        reconcile();
    }

    // The service answered or the user asked again, so old backoff delays no longer mean anything
    private void retryWaitingWindowsNow() {
        long now = System.nanoTime();
        windows.replaceAll((_, state) -> state.phase() == Phase.FAILED
                ? new WindowState(Phase.FAILED, 0, now, state.rejected(), null)
                : state);
    }

    // Capped exponential growth, then half randomised so many players don't retry in lock-step
    private Duration backoff(int failures) {
        long exponentialMs = settings.firstRetryDelay().toMillis() << Math.min(failures - 1, 16);
        long cappedMs = Math.min(exponentialMs, settings.maxRetryDelay().toMillis());
        return Duration.ofMillis(cappedMs / 2 + ThreadLocalRandom.current().nextLong(cappedMs / 2 + 1));
    }

    // Rebuilds cues from all finished windows in media order, so phrases can span window edges
    private void publishTimeline() {
        Map<Integer, WindowState> ordered = new TreeMap<>(windows);
        List<TimedWord> words = new ArrayList<>();
        for (WindowState state : ordered.values()) {
            if (state.phase() == Phase.READY) {
                words.addAll(state.transcript().words());
            }
        }
        timeline = new SubtitleTimeline(CueBuilder.build(words));
    }

    private void updateStatus() {
        SubtitleStatus next = computeStatus();
        if (next != status) {
            status = next;
            statusListener.accept(next);
        }
    }

    private SubtitleStatus computeStatus() {
        if (!enabled) {
            return SubtitleStatus.OFF;
        }
        if (mediaProblem != null) {
            return mediaProblem;
        }
        if (source == null) {
            return SubtitleStatus.LOADING;
        }
        if (source.windowCount() == 0) {
            return SubtitleStatus.NO_AUDIO;
        }
        boolean currentReady = !wanted.isEmpty() && isReady(wanted.getFirst());
        if (!serviceFailing || (!wanted.isEmpty() && wanted.stream().allMatch(this::isReady))) {
            return currentReady ? SubtitleStatus.READY : SubtitleStatus.LOADING;
        }
        if (serviceRefusal != null) {
            return serviceRefusal;
        }
        return currentReady ? SubtitleStatus.RETRYING : SubtitleStatus.OFFLINE;
    }

    private static SubtitleStatus problemBehind(Exception failure) {
        return failure instanceof AudioUnreadableException
                ? SubtitleStatus.AUDIO_UNREADABLE
                : SubtitleStatus.MEDIA_UNAVAILABLE;
    }

    private boolean isReady(int index) {
        WindowState state = windows.get(index);
        return state != null && state.phase() == Phase.READY;
    }

    // Posting after close is expected (late results, late playhead reports): dropping them is the stale-result rule
    private void post(Runnable task) {
        try {
            coordinator.execute(() -> runLoudly(task));
        } catch (RejectedExecutionException closed) {
            log.log(System.Logger.Level.DEBUG, "Subtitle scheduler closed; dropped a late task");
        }
    }

    private void schedule(Runnable task, Duration delay) {
        try {
            coordinator.schedule(() -> runLoudly(task), delay.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException closed) {
            log.log(System.Logger.Level.DEBUG, "Subtitle scheduler closed; dropped a retry");
        }
    }

    // Executors swallow task exceptions; an unexpected failure must be visible, then retried later
    private void runLoudly(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.log(System.Logger.Level.ERROR, "Subtitle scheduler task failed; retrying shortly", e);
            schedule(this::reconcile, MEDIA_RETRY_DELAY);
        }
    }

    // A thread that won't stop is a bug to see, not hide: warn loudly but never hang the player's exit
    private static void awaitTermination(ExecutorService executor, String name) {
        try {
            if (!executor.awaitTermination(SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS)) {
                log.log(System.Logger.Level.WARNING, name + " threads still running " + SHUTDOWN_WAIT_MS
                        + " ms after close");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
