/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

/**
 * What the subtitle pipeline is doing, as reported to the user interface.
 */
public enum SubtitleStatus {
    /** Subtitles are switched off; no audio is sent anywhere. */
    OFF,
    /** Fetching the subtitles for the current position. */
    LOADING,
    /** Subtitles for the current position are available. */
    READY,
    /** The subtitle service is failing, but the current position already has subtitles; retrying automatically. */
    RETRYING,
    /** The subtitle service is failing and the current position has no subtitles; retrying automatically. */
    OFFLINE,
    /** The subtitle service's API key was refused; retrying slowly. */
    REJECTED,
    /** The subtitle service couldn't process the requests for some other reason; retrying slowly. */
    FAILED,
    /** The media file can't be read (e.g. the drive was removed); retrying automatically. */
    MEDIA_UNAVAILABLE,
    /** The media file is readable but its sound can't be decoded; retrying automatically. */
    AUDIO_UNREADABLE,
    /** The media has no audio track, so there is nothing to subtitle. */
    NO_AUDIO
}
