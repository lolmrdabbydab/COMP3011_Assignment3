/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.subtitles;

import org.springframework.stereotype.Service;

import comp3011.subtitleserver.api.SubtitleResponse;
import comp3011.subtitleserver.transcription.SegmentFilter;
import comp3011.subtitleserver.transcription.Transcript;
import comp3011.subtitleserver.transcription.TranscriptionService;
import comp3011.subtitleserver.usage.UsageMeter;

/**
 * Turns one uploaded audio window into subtitle words and timings.
 *
 * <p>Order matters: validate the WAV first (nothing invalid is ever billed), transcribe, record the billed seconds
 * (usage counts what the provider charged, even if every segment is later filtered out), then apply the brief's
 * non-speech filter. Holds no per-request state, so one instance serves all request threads concurrently.
 */
@Service
public class SubtitleService {

    // -= Variables =-
    private final TranscriptionService transcriptionService;
    private final UsageMeter usageMeter;

    // -= Constructors =-
    /**
     * Creates the service.
     *
     * @param transcriptionService the speech-to-text provider (OpenAI in production, a stub in tests)
     * @param usageMeter           cumulative usage counter
     */
    public SubtitleService(TranscriptionService transcriptionService, UsageMeter usageMeter) {
        this.transcriptionService = transcriptionService;
        this.usageMeter = usageMeter;
    }

    // -= Functions =-
    /**
     * Transcribes a WAV window and returns the speech that should be shown as subtitles.
     *
     * @param wavAudio the uploaded WAV file
     * @return words and segments timed from the start of the upload
     * @throws InvalidAudioException if the upload is not a WAV file
     */
    public SubtitleResponse subtitlesFor(byte[] wavAudio) {
        WavAudio.requireWav(wavAudio);
        Transcript transcript = transcriptionService.transcribe(wavAudio);
        usageMeter.record(transcript.billedSeconds());
        return SubtitleResponse.from(SegmentFilter.keepSpeech(transcript), false);
    }
}
