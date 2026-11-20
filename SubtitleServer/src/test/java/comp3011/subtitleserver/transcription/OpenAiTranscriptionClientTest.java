/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.transcription;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.ExpectedCount.once;
import static org.springframework.test.web.client.ExpectedCount.times;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import comp3011.subtitleserver.TestWav;
import comp3011.subtitleserver.config.ApiKeySource;
import comp3011.subtitleserver.config.OpenAiProperties;

/**
 * Offline tests of the real OpenAI adapter against a mock HTTP server: the request matches the brief, a real captured
 * {@code verbose_json} response parses, failures are classified (retry vs reject) correctly, the concurrency cap holds,
 * and the API key never reaches the logs.
 */
class OpenAiTranscriptionClientTest {

    // -= Variables =-
    private static final String URL = "https://api.openai.test/v1/audio/transcriptions";
    private static final String FAKE_KEY = "test-key-not-a-real-secret";
    private static final String PROMPT = "Hello, welcome. This is a movie transcript.";

    private MockRestServiceServer server;
    private OpenAiTranscriptionClient client;
    private String fixture;

    // -= Set-up =-
    @BeforeEach
    void setUp() throws IOException {
        client = clientWithSlots(4, Duration.ofSeconds(1));
        fixture = new ClassPathResource("openai/verbose-json-response.json").getContentAsString(StandardCharsets.UTF_8);
    }

    // No real sleeping: retries are instant so the tests stay fast & deterministic
    private OpenAiTranscriptionClient clientWithSlots(int slots, Duration permitWait) {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        OpenAiProperties properties = new OpenAiProperties(URI.create(URL), "whisper-1", PROMPT, null,
                Duration.ofSeconds(5), Duration.ofSeconds(25), Duration.ofSeconds(45), 3, Duration.ofMillis(500),
                Duration.ofSeconds(4), slots, permitWait);
        RetryPolicy noWaitRetries = new RetryPolicy(3, Duration.ofMillis(500), Duration.ofSeconds(4),
                Duration.ofSeconds(45), delay -> { }, () -> 0.5, System::nanoTime);
        return new OpenAiTranscriptionClient(builder.build(), new ApiKeySource(null, FAKE_KEY), properties,
                noWaitRetries);
    }

    // -= Tests =-
    @Test
    void requestHasTheShapeTheBriefRequires() {
        server.expect(once(), requestTo(URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer " + FAKE_KEY))
                .andExpect(request -> {
                    String body = ((MockClientHttpRequest) request).getBodyAsString();
                    assertPart(body, "model", "whisper-1");
                    assertPart(body, "response_format", "verbose_json");
                    assertPart(body, "timestamp_granularities\\[\\]", "word");
                    assertPart(body, "timestamp_granularities\\[\\]", "segment");
                    assertPart(body, "prompt", PROMPT);
                    assertThat(body).contains("name=\"file\"; filename=\"audio.wav\"");
                })
                .andRespond(withSuccess(fixture, MediaType.APPLICATION_JSON));

        client.transcribe(TestWav.silence(16_000));

        server.verify();
    }

    @Test
    void parsesARealVerboseJsonResponse() {
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(fixture, MediaType.APPLICATION_JSON));

        Transcript transcript = client.transcribe(TestWav.silence(16_000));

        assertThat(transcript.durationSeconds()).isEqualTo(23.0);
        assertThat(transcript.billedSeconds()).isEqualTo(23.0);
        assertThat(transcript.segments()).hasSize(9);
        assertThat(transcript.segments().getFirst().text()).isEqualTo("in yellow.");
        assertThat(transcript.segments().getFirst().noSpeechProbability()).isBetween(0.0, 1.0);
        assertThat(transcript.words()).hasSize(52);
        assertThat(transcript.words().getFirst()).isEqualTo(new Transcript.Word("in", 0.0, 1.0));
    }

    @Test
    void serverErrorIsRetriedThenSucceeds() {
        server.expect(once(), requestTo(URL)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(fixture, MediaType.APPLICATION_JSON));

        assertThat(client.transcribe(TestWav.silence(16_000)).billedSeconds()).isEqualTo(23.0);
        server.verify();
    }

    @Test
    void networkTimeoutIsRetriedThenSucceeds() {
        server.expect(once(), requestTo(URL)).andRespond(withException(new SocketTimeoutException("read timed out")));
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(fixture, MediaType.APPLICATION_JSON));

        assertThat(client.transcribe(TestWav.silence(16_000)).words()).isNotEmpty();
        server.verify();
    }

    @Test
    void rateLimitOnEveryAttemptBecomesUnavailableAfterThreeAttempts() {
        server.expect(times(3), requestTo(URL)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> client.transcribe(TestWav.silence(16_000)))
                .isInstanceOf(UpstreamUnavailableException.class)
                .hasMessageContaining("HTTP 429");
        server.verify();
    }

    @Test
    void badKeyIsRejectedOnceWithoutEchoingTheProviderBody() {
        String providerBody = "{\"error\":{\"message\":\"Incorrect API key provided: sk-proj-****WXYZ\","
                + "\"type\":\"invalid_request_error\"}}";
        server.expect(once(), requestTo(URL))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body(providerBody)
                        .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.transcribe(TestWav.silence(16_000)))
                .isExactlyInstanceOf(UpstreamRejectedException.class)
                .hasMessage("OpenAI rejected the API key (HTTP 401)")
                .hasNoCause();
        server.verify();
    }

    @Test
    void badRequestIsRejectedOnceWithTheProviderReason() {
        server.expect(once(), requestTo(URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .body("{\"error\":{\"message\":\"Invalid file format.\",\"type\":\"invalid_request_error\"}}")
                        .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.transcribe(TestWav.silence(16_000)))
                .isInstanceOf(UpstreamRequestRefusedException.class)
                .hasMessageContaining("Invalid file format.");
        server.verify();
    }

    @Test
    void callsBeyondTheConcurrencyCapFailFastAsUnavailable() throws Exception {
        client = clientWithSlots(1, Duration.ofMillis(100));
        CountDownLatch firstCallInside = new CountDownLatch(1);
        CountDownLatch releaseFirstCall = new CountDownLatch(1);
        server.expect(once(), requestTo(URL)).andRespond(request -> {
            firstCallInside.countDown();
            try {
                releaseFirstCall.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return withSuccess(fixture, MediaType.APPLICATION_JSON).createResponse(request);
        });
        CompletableFuture<Transcript> first =
                CompletableFuture.supplyAsync(() -> client.transcribe(TestWav.silence(16)));
        assertThat(firstCallInside.await(5, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> client.transcribe(TestWav.silence(16)))
                .isInstanceOf(UpstreamUnavailableException.class)
                .hasMessageContaining("slots are busy");

        releaseFirstCall.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS).billedSeconds()).isEqualTo(23.0);
        server.verify();
    }

    @Test
    void aFailureToBuildTheRequestNeverPassesOnTheHeaderItQuotes() {
        server.expect(once(), requestTo(URL)).andRespond(request -> {
            throw new IllegalArgumentException("invalid header value: \"Bearer " + FAKE_KEY + "\"");
        });

        assertThatThrownBy(() -> client.transcribe(TestWav.silence(16_000)))
                .hasMessageNotContaining(FAKE_KEY)
                .hasNoCause();
    }

    @Test
    void apiKeyNeverAppearsInLogs() {
        // Events, not console text: console logging is asynchronous, so absence there would prove nothing
        Logger clientLogger = (Logger) LoggerFactory.getLogger(OpenAiTranscriptionClient.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        clientLogger.addAppender(logged);
        server.expect(once(), requestTo(URL)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(once(), requestTo(URL)).andRespond(withSuccess(fixture, MediaType.APPLICATION_JSON));

        client.transcribe(TestWav.silence(16_000));
        clientLogger.detachAppender(logged);

        String text = String.join("\n", logged.list.stream().map(ILoggingEvent::getFormattedMessage).toList());
        assertThat(text).contains("OpenAI transcribed").doesNotContain(FAKE_KEY);
    }

    // -= Helpers =-
    // A multipart part: its name in Content-Disposition, then headers, a blank line & the exact value
    private static void assertPart(String body, String nameRegex, String value) {
        Pattern part = Pattern.compile("name=\"" + nameRegex + "\"[^\\n]*\\r\\n(?:[^\\r\\n]+\\r\\n)*\\r\\n"
                + Pattern.quote(value) + "\\r\\n");
        assertThat(part.matcher(body).find()).as("multipart part %s = %s", nameRegex, value).isTrue();
    }
}
