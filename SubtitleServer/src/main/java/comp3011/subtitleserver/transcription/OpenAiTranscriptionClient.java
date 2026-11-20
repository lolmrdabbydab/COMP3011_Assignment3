/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.transcription;

import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import comp3011.subtitleserver.config.ApiKeySource;
import comp3011.subtitleserver.config.OpenAiProperties;

/**
 * Production {@link TranscriptionService}: calls OpenAI {@code whisper-1} with the request shape the brief requires.
 *
 * <p>Every request uses {@code response_format=verbose_json} with both {@code timestamp_granularities[]=word} and
 * {@code =segment}, plus a constant style prompt. Concurrency: a fair {@link Semaphore} caps simultaneous upstream
 * calls (excess requests wait up to {@code openai.permit-wait}, then get a retryable failure), and the slot is held
 * across retries so retries can't exceed the cap. Failures are classified once, here: network errors, timeouts, 429
 * and 5xx are {@link UpstreamUnavailableException} (retried by {@link RetryPolicy}); 401 and 403 are
 * {@link UpstreamRejectedException}; other 4xx are {@link UpstreamRequestRefusedException}. The API key goes only into
 * the {@code Authorization} header and is never logged.
 */
@Component
public class OpenAiTranscriptionClient implements TranscriptionService {

    // -= Variables =-
    static final String UPLOAD_FILENAME = "audio.wav";
    private static final Logger log = LoggerFactory.getLogger(OpenAiTranscriptionClient.class);

    private final RestClient restClient;
    private final ApiKeySource apiKeySource;
    private final OpenAiProperties properties;
    private final RetryPolicy retryPolicy;
    private final Semaphore upstreamSlots;

    // -= Constructors =-
    /**
     * Creates the client around a pre-configured HTTP client (timeouts set in {@code OpenAiClientConfig}).
     *
     * @param openAiRestClient HTTP client with connect and read timeouts
     * @param apiKeySource     where the key comes from
     * @param properties       endpoint, model, prompt and concurrency settings
     * @param openAiRetryPolicy retry rules for unavailable failures
     */
    public OpenAiTranscriptionClient(RestClient openAiRestClient, ApiKeySource apiKeySource,
            OpenAiProperties properties, RetryPolicy openAiRetryPolicy) {
        this.restClient = openAiRestClient;
        this.apiKeySource = apiKeySource;
        this.properties = properties;
        this.retryPolicy = openAiRetryPolicy;
        this.upstreamSlots = new Semaphore(properties.maxConcurrentCalls(), true);
    }

    // -= Functions =-
    @Override
    public Transcript transcribe(byte[] wavAudio) {
        acquireUpstreamSlot();
        try {
            return retryPolicy.call(() -> requestOnce(wavAudio));
        } finally {
            upstreamSlots.release();
        }
    }

    // Bounded wait for a slot: a saturated provider becomes a retryable 503, never an unbounded queue
    private void acquireUpstreamSlot() {
        try {
            if (!upstreamSlots.tryAcquire(properties.permitWait().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new UpstreamUnavailableException(
                        "All " + properties.maxConcurrentCalls() + " transcription slots are busy", null);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new UpstreamUnavailableException("Interrupted while waiting for a transcription slot", interrupted);
        }
    }

    // One HTTP attempt; maps every failure to retryable or rejected exactly once
    private Transcript requestOnce(byte[] wavAudio) {
        long startNs = System.nanoTime();
        try {
            OpenAiTranscriptionResponse response = restClient.post()
                    .uri(properties.transcriptionsUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKeySource.apiKey())
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(requestBody(wavAudio))
                    .retrieve()
                    .body(OpenAiTranscriptionResponse.class);
            if (response == null) {
                throw new UpstreamUnavailableException("OpenAI returned an empty response", null);
            }
            Transcript transcript = response.toTranscript();
            log.info("OpenAI transcribed {} bytes in {} ms: {} s audio, {} s billed, {} segments, {} words",
                    wavAudio.length, (System.nanoTime() - startNs) / 1_000_000, transcript.durationSeconds(),
                    transcript.billedSeconds(), transcript.segments().size(), transcript.words().size());
            return transcript;
        } catch (RestClientResponseException httpError) {
            throw classify(httpError);
        } catch (ResourceAccessException networkError) {
            throw new UpstreamUnavailableException("Cannot reach OpenAI: " + networkError.getMessage(), networkError);
        } catch (IllegalArgumentException unbuildable) {
            // Its message can quote the Authorization header, so neither message nor cause is passed on
            throw new IllegalStateException(
                    "Could not build the request to OpenAI (details withheld, may hold the key)");
        } catch (RestClientException responseError) {
            // Network lost while the response body was arriving: retryable, unlike an unreadable response
            if (responseError.getMostSpecificCause() instanceof IOException) {
                throw new UpstreamUnavailableException("Lost the connection to OpenAI mid-response", responseError);
            }
            throw responseError;
        }
    }

    // Multipart fields exactly as the brief specifies; the filename's extension tells OpenAI the format
    private MultiValueMap<String, Object> requestBody(byte[] wavAudio) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(wavAudio) {
            @Override
            public String getFilename() {
                return UPLOAD_FILENAME;
            }
        });
        body.add("model", properties.model());
        body.add("response_format", "verbose_json");
        body.add("timestamp_granularities[]", "word");
        body.add("timestamp_granularities[]", "segment");
        body.add("prompt", properties.prompt());
        return body;
    }

    // Key errors drop the cause: OpenAI's 401 body echoes part of the key, which must never reach a log
    private RuntimeException classify(RestClientResponseException httpError) {
        int status = httpError.getStatusCode().value();
        if (status == 429 || httpError.getStatusCode().is5xxServerError()) {
            return new UpstreamUnavailableException("OpenAI is temporarily unavailable (HTTP " + status + ")",
                    httpError);
        }
        if (status == 401 || status == 403) {
            return new UpstreamRejectedException("OpenAI rejected the API key (HTTP " + status + ")", null);
        }
        return new UpstreamRequestRefusedException(
                "OpenAI rejected the request (HTTP " + status + "): " + upstreamMessage(httpError), httpError);
    }

    // OpenAI errors look like {"error": {"message": ...}}; fall back to the status text if not
    private static String upstreamMessage(RestClientResponseException httpError) {
        try {
            OpenAiError body = httpError.getResponseBodyAs(OpenAiError.class);
            if (body != null && body.error() != null && body.error().message() != null) {
                return body.error().message();
            }
        } catch (RuntimeException unreadable) {
            log.debug("OpenAI error body was not JSON", unreadable);
        }
        return httpError.getStatusText();
    }

    /**
     * OpenAI's error envelope.
     *
     * @param error the error details
     */
    record OpenAiError(Detail error) {

        /**
         * Error details.
         *
         * @param message human-readable reason
         * @param type    error category
         */
        record Detail(String message, String type) {
        }
    }
}
