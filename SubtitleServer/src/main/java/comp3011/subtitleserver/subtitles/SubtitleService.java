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
import comp3011.subtitleserver.cache.TranscriptCache;
import comp3011.subtitleserver.transcription.SegmentFilter;
import comp3011.subtitleserver.transcription.Transcript;
import comp3011.subtitleserver.transcription.TranscriptionService;
import comp3011.subtitleserver.usage.UsageMeter;

/**
 * Turns one uploaded audio window into subtitle words and timings.
 *
 * <p>Order matters: validate the WAV first (nothing invalid is ever billed), look in the {@link TranscriptCache}, and
 * only on a miss transcribe and record the billed seconds (usage counts what the provider charged, even if every
 * segment is later filtered out). The brief's non-speech filter runs last, on hits and misses alike. Holds no
 * per-request state, so one instance serves all request threads concurrently.
 */
@Service
public class SubtitleService {

    // -= Variables =-
    private final TranscriptionService transcriptionService;
    private final UsageMeter usageMeter;
    private final TranscriptCache cache;

    // -= Constructors =-
    /**
     * Creates the service.
     *
     * @param transcriptionService the speech-to-text provider (OpenAI in production, a stub in tests)
     * @param usageMeter           cumulative usage counter
     * @param cache                transcripts already paid for
     */
    public SubtitleService(TranscriptionService transcriptionService, UsageMeter usageMeter, TranscriptCache cache) {
        this.transcriptionService = transcriptionService;
        this.usageMeter = usageMeter;
        this.cache = cache;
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
        TranscriptCache.Lookup lookup = cache.getOrTranscribe(wavAudio, () -> transcribeAndRecord(wavAudio));
        return SubtitleResponse.from(SegmentFilter.keepSpeech(lookup.transcript()), lookup.cached());
    }

    // Runs only for the one caller that really goes upstream, so usage counts real calls only
    private Transcript transcribeAndRecord(byte[] wavAudio) {
        Transcript transcript = transcriptionService.transcribe(wavAudio);
        usageMeter.record(transcript.billedSeconds());
        return transcript;
    }
}
