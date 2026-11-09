/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.config;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings for calling the OpenAI transcription endpoint, bound from {@code openai.*} properties.
 *
 * <p>Immutable once bound, so it is safe to share between request threads. Defaults live in
 * {@code application.properties}; the API key itself is deliberately not a property (see {@link ApiKeySource}).
 *
 * @param transcriptionsUrl  OpenAI audio transcriptions endpoint
 * @param model              transcription model, {@code whisper-1} per the brief
 * @param prompt             constant style prompt sent with every request
 * @param keyFile            optional operating system path to a file holding the API key; text rather than a
 *                           {@code Path}, which Spring would resolve as a servlet resource (breaking {@code ../})
 * @param connectTimeout     TCP connect timeout per attempt
 * @param readTimeout        response timeout per attempt
 * @param totalBudget        overall time budget for one transcription across all retries
 * @param maxAttempts        attempts per transcription, including the first
 * @param retryBaseDelay     first retry delay before exponential growth and jitter
 * @param retryMaxDelay      cap on a single retry delay
 * @param maxConcurrentCalls simultaneous upstream calls allowed
 * @param permitWait         how long a request waits for an upstream slot before failing with 503
 */
@ConfigurationProperties(prefix = "openai")
public record OpenAiProperties(URI transcriptionsUrl, String model, String prompt, String keyFile,
        Duration connectTimeout, Duration readTimeout, Duration totalBudget, int maxAttempts,
        Duration retryBaseDelay, Duration retryMaxDelay, int maxConcurrentCalls, Duration permitWait) {
}
