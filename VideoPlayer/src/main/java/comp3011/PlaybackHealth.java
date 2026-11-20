/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.util.EnumSet;
import java.util.function.Consumer;

import comp3011.subtitles.SubtitleStatus;

/**
 * The one place that knows what is wrong right now and decides the single status message the user sees.
 *
 * <p>The media reader, the subtitle pipeline and playback itself report here. Priority: playback ended, media loss,
 * media unreadable, sound undecodable, key refused, request failed, service offline, retrying, no audio. A message
 * clears itself when its cause does; a recovery shows a short notice before the normal status returns. The subtitle
 * button's warning follows the subtitle issues. Thread-safety by confinement: every method is called on the JavaFX
 * thread only.
 */
public final class PlaybackHealth {

    // Declaration order is priority order
    private enum Issue {
        MEDIA_LOST("Media unavailable: waiting for the drive, playback will resume by itself"),
        SUBTITLE_MEDIA_UNREADABLE("Media unreadable: check the drive"),
        SUBTITLE_AUDIO_UNREADABLE("Subtitles unavailable: this video's sound could not be read"),
        SUBTITLES_REJECTED("Subtitles unavailable: request refused, check the server's API key"),
        SUBTITLES_FAILED("Subtitles unavailable: the subtitle service could not process the sound, retrying"),
        SUBTITLES_OFFLINE("Subtitles offline: retrying"),
        SUBTITLES_RETRYING("Subtitle service not responding: retrying"),
        NO_AUDIO("No subtitles: this video has no audio");

        private final String message;

        Issue(String message) {
            this.message = message;
        }
    }

    // -= Variables =-
    static final String MEDIA_RESTORED = "Media reconnected";
    static final String SUBTITLES_RESTORED = "Subtitles restored";

    private final Consumer<String> statusLine;
    private final Consumer<Boolean> subtitleWarning;
    private final Consumer<Runnable> afterNoticeDelay;
    private final EnumSet<Issue> active = EnumSet.noneOf(Issue.class);

    private String normalStatus = "";
    private String endedMessage;
    private String notice;
    private long noticeNumber;
    private Issue subtitleIssue;
    // What to announce once subtitles are next READY; kept while recovery passes through LOADING
    private String noticeWhenReady;
    private String shownMessage;
    private boolean shownWarning;

    // -= Constructors =-
    /**
     * Creates the monitor.
     *
     * @param statusLine       shows a message to the user
     * @param subtitleWarning  switches the subtitle button's warning on or off
     * @param afterNoticeDelay runs a task on this same thread once a recovery notice has been up long enough
     */
    public PlaybackHealth(Consumer<String> statusLine, Consumer<Boolean> subtitleWarning,
            Consumer<Runnable> afterNoticeDelay) {
        this.statusLine = statusLine;
        this.subtitleWarning = subtitleWarning;
        this.afterNoticeDelay = afterNoticeDelay;
    }

    // -= Functions =-
    /**
     * Sets the status shown while nothing is wrong; also clears the end-of-playback message.
     *
     * @param status e.g. the file name
     */
    public void normalStatus(String status) {
        normalStatus = status;
        endedMessage = null;
        publish();
    }

    /**
     * Reports playback ending, normally or on an error; outranks everything until playback starts again.
     *
     * @param message e.g. "Playback finished" or the error
     */
    public void playbackEnded(String message) {
        endedMessage = message;
        publish();
    }

    /**
     * Reports the media being lost or readable again.
     *
     * @param lost true while waiting for the media
     */
    public void mediaLost(boolean lost) {
        if (lost) {
            active.add(Issue.MEDIA_LOST);
        } else if (active.remove(Issue.MEDIA_LOST)) {
            // Playback just reopened the file, so the subtitle reader's "unreadable" report is out of date
            if (subtitleIssue == Issue.SUBTITLE_MEDIA_UNREADABLE) {
                active.remove(subtitleIssue);
                subtitleIssue = null;
            }
            announce(MEDIA_RESTORED);
        }
        publish();
    }

    /**
     * Reports the subtitle pipeline's latest status.
     *
     * @param status the new status
     */
    public void subtitleStatus(SubtitleStatus status) {
        Issue next = issueFor(status);
        Issue previous = subtitleIssue;
        subtitleIssue = next;
        if (previous != null) {
            active.remove(previous);
        }
        if (next != null) {
            active.add(next);
            noticeWhenReady = switch (next) {
                case SUBTITLE_MEDIA_UNREADABLE -> MEDIA_RESTORED;
                case SUBTITLE_AUDIO_UNREADABLE, SUBTITLES_REJECTED, SUBTITLES_FAILED, SUBTITLES_OFFLINE,
                        SUBTITLES_RETRYING -> SUBTITLES_RESTORED;
                case MEDIA_LOST, NO_AUDIO -> null;
            };
        } else if (status == SubtitleStatus.OFF) {
            noticeWhenReady = null;
        } else if (status == SubtitleStatus.READY && noticeWhenReady != null) {
            announce(noticeWhenReady);
            noticeWhenReady = null;
        }
        publish();
    }

    private static Issue issueFor(SubtitleStatus status) {
        return switch (status) {
            case MEDIA_UNAVAILABLE -> Issue.SUBTITLE_MEDIA_UNREADABLE;
            case AUDIO_UNREADABLE -> Issue.SUBTITLE_AUDIO_UNREADABLE;
            case REJECTED -> Issue.SUBTITLES_REJECTED;
            case FAILED -> Issue.SUBTITLES_FAILED;
            case OFFLINE -> Issue.SUBTITLES_OFFLINE;
            case RETRYING -> Issue.SUBTITLES_RETRYING;
            case NO_AUDIO -> Issue.NO_AUDIO;
            case OFF, LOADING, READY -> null;
        };
    }

    // Numbered, so an older notice's timer can't cut a newer notice short
    private void announce(String text) {
        notice = text;
        long number = ++noticeNumber;
        afterNoticeDelay.accept(() -> {
            if (number == noticeNumber) {
                notice = null;
                publish();
            }
        });
    }

    private void publish() {
        String message;
        if (endedMessage != null) {
            message = endedMessage;
        } else if (!active.isEmpty()) {
            message = active.iterator().next().message;
        } else {
            message = notice != null ? notice : normalStatus;
        }
        if (!message.equals(shownMessage)) {
            shownMessage = message;
            statusLine.accept(message);
        }
        boolean warning = subtitleIssue != null;
        if (warning != shownWarning) {
            shownWarning = warning;
            subtitleWarning.accept(warning);
        }
    }
}
