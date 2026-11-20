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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import comp3011.subtitles.SubtitleStatus;

/**
 * The issue monitor: one message by priority, cleared on recovery, with the subtitle button's warning following it.
 */
class PlaybackHealthTest {

    // -= Variables =-
    private final List<String> messages = new ArrayList<>();
    private final List<Boolean> warnings = new ArrayList<>();
    private final List<Runnable> noticeTimers = new ArrayList<>();
    private final PlaybackHealth health = new PlaybackHealth(messages::add, warnings::add, noticeTimers::add);

    @BeforeEach
    void startPlaying() {
        health.normalStatus("movie.mp4");
    }

    // -= Tests =-
    @Test
    void mediaLossOutranksOfflineWhichOutranksNormalStatus() {
        health.subtitleStatus(SubtitleStatus.OFFLINE);
        assertEquals("Subtitles offline: retrying", messages.getLast());

        health.mediaLost(true);
        assertEquals("Media unavailable: waiting for the drive, playback will resume by itself", messages.getLast());

        health.mediaLost(false);
        assertEquals("Subtitles offline: retrying", messages.getLast());
    }

    @Test
    void recoveryClearsTheMessageAfterAShortNotice() {
        health.subtitleStatus(SubtitleStatus.OFFLINE);
        health.subtitleStatus(SubtitleStatus.READY);
        assertEquals(PlaybackHealth.SUBTITLES_RESTORED, messages.getLast());

        noticeTimers.getLast().run();
        assertEquals("movie.mp4", messages.getLast());
        assertEquals(List.of(true, false), warnings);
    }

    @Test
    void recoveryThroughLoadingIsStillAnnouncedOnceSubtitlesAreBack() {
        health.subtitleStatus(SubtitleStatus.OFFLINE);
        health.subtitleStatus(SubtitleStatus.LOADING);
        health.subtitleStatus(SubtitleStatus.READY);

        assertEquals(PlaybackHealth.SUBTITLES_RESTORED, messages.getLast());
    }

    @Test
    void aReturnedDriveIsNotHiddenByTheSubtitleReadersStaleMediaWarning() {
        health.mediaLost(true);
        health.subtitleStatus(SubtitleStatus.MEDIA_UNAVAILABLE);
        health.mediaLost(false);
        assertEquals(PlaybackHealth.MEDIA_RESTORED, messages.getLast());

        health.subtitleStatus(SubtitleStatus.READY);
        assertEquals(PlaybackHealth.MEDIA_RESTORED, messages.getLast());
    }

    @Test
    void switchingSubtitlesOffClearsTheIssueWithoutClaimingRecovery() {
        health.subtitleStatus(SubtitleStatus.REJECTED);
        health.subtitleStatus(SubtitleStatus.OFF);

        assertEquals("movie.mp4", messages.getLast());
        assertEquals(List.of(true, false), warnings);
    }

    @Test
    void anOlderNoticeTimerCannotCutANewerNoticeShort() {
        health.mediaLost(true);
        health.mediaLost(false);
        health.subtitleStatus(SubtitleStatus.OFFLINE);
        health.subtitleStatus(SubtitleStatus.READY);

        noticeTimers.getFirst().run();
        assertEquals(PlaybackHealth.SUBTITLES_RESTORED, messages.getLast());
    }

    @Test
    void onlyARefusedKeyBlamesTheKeyAndOnlyUnreadableMediaBlamesTheDrive() {
        health.subtitleStatus(SubtitleStatus.FAILED);
        assertFalse(messages.getLast().contains("key"), messages.getLast());

        health.subtitleStatus(SubtitleStatus.AUDIO_UNREADABLE);
        assertFalse(messages.getLast().contains("drive"), messages.getLast());

        health.subtitleStatus(SubtitleStatus.REJECTED);
        assertTrue(messages.getLast().contains("API key"), messages.getLast());
    }

    @Test
    void theEndOfPlaybackIsNotHiddenBehindASubtitleIssue() {
        health.subtitleStatus(SubtitleStatus.NO_AUDIO);
        health.playbackEnded("Playback finished");

        assertEquals("Playback finished", messages.getLast());
    }

    @Test
    void aPlaybackErrorOutranksEverythingUntilPlaybackRestarts() {
        health.subtitleStatus(SubtitleStatus.OFFLINE);
        health.playbackEnded("Error: bad codec");
        health.mediaLost(true);
        assertEquals("Error: bad codec", messages.getLast());

        health.normalStatus("movie.mp4");
        assertEquals("Media unavailable: waiting for the drive, playback will resume by itself", messages.getLast());
    }
}
