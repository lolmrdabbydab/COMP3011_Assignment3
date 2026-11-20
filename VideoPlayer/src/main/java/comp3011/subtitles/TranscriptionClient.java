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
 * Sends one audio window to the subtitle service and returns its words.
 *
 * <p>Production uses {@link HttpSubtitleClient}; tests inject a stub. Must be safe to call from several request
 * threads at once.
 */
public interface TranscriptionClient {

    /**
     * Transcribes one window; blocks for the length of the remote call.
     *
     * @param window the window to upload
     * @return the window's words in media time
     * @throws SubtitlesUnavailableException if the service can't answer now (retry later)
     * @throws SubtitlesRejectedException    if the service's API key was refused (retrying soon won't help)
     * @throws SubtitlesFailedException      if the service couldn't process this request for any other reason
     */
    WindowTranscript transcribe(AudioWindow window);
}
