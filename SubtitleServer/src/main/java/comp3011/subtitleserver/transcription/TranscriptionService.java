/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.transcription;

/**
 * Turns WAV audio into a timed transcript.
 *
 * <p>The seam between the web layer and the cloud provider: production uses {@link OpenAiTranscriptionClient};
 * tests inject a named stub explicitly. Implementations must be safe to call from many request threads at once.
 */
public interface TranscriptionService {

    /**
     * Transcribes one audio upload; may block for the duration of a remote call.
     *
     * @param wavAudio a complete WAV file
     * @return the unfiltered transcript, timed from the start of the audio
     * @throws UpstreamUnavailableException if the provider can't be reached or is overloaded (worth retrying later)
     * @throws UpstreamRejectedException    if the provider refused the request (retrying won't help)
     */
    Transcript transcribe(byte[] wavAudio);
}
