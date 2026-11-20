/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Many players at once, through the real server: 200 simultaneous multipart POSTs over real HTTP into Tomcat's
 * virtual threads, each blocking 100 ms in {@link StubTranscriptionService} like a remote call (injected below as the
 * primary {@code TranscriptionService}). Proves no lost usage updates (total is exactly 200 × billed seconds) and that
 * requests really overlapped instead of queuing one at a time. Each client sends different audio there; a second test
 * sends 200 identical requests to prove the cache turns them into one billed call.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"openai.key-file=src/test/resources/test-api-key.txt",
                "subtitles.cache-dir=target/test-cache/${random.uuid}"})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
@Import(ConcurrentSubtitleRequestsTest.StubConfig.class)
class ConcurrentSubtitleRequestsTest {

    /**
     * Replaces the real OpenAI client for this test only.
     */
    @TestConfiguration
    static class StubConfig {
        @Bean
        @Primary
        StubTranscriptionService stubTranscriptionService() {
            StubTranscriptionService stub = new StubTranscriptionService();
            stub.respondAfter(Duration.ofMillis(100));
            return stub;
        }
    }

    // -= Variables =-
    private static final int CLIENTS = 200;

    @LocalServerPort
    private int port;
    @Autowired
    private StubTranscriptionService stub;

    // -= Tests =-
    @Test
    void concurrentRequestsAllSucceedAndUsageIsExact() throws Exception {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();
        long startNs;
        try (ExecutorService clients = Executors.newFixedThreadPool(CLIENTS)) {
            for (int i = 0; i < CLIENTS; i++) {
                byte[] wav = TestWav.distinct(16_000, i);
                statuses.add(clients.submit(() -> {
                    go.await();
                    return http.send(subtitleRequest(wav), HttpResponse.BodyHandlers.discarding()).statusCode();
                }));
            }
            startNs = System.nanoTime();
            go.countDown();
            for (Future<Integer> status : statuses) {
                assertThat(status.get()).isEqualTo(200);
            }
        }
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000;

        String usage = http.send(HttpRequest.newBuilder(uri("/api/v1/global/usage")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        assertThat(usage).isEqualTo("{\"usage\":" + CLIENTS * StubTranscriptionService.BILLED_SECONDS + "}");
        assertThat(stub.calls()).isEqualTo(CLIENTS);
        assertThat(stub.peakConcurrentCalls()).as("requests overlapped").isGreaterThan(1);
        System.out.printf("%d concurrent requests in %d ms (serial would be >= %d ms), peak %d in progress%n",
                CLIENTS, elapsedMs, CLIENTS * 100, stub.peakConcurrentCalls());
    }

    @Test
    void identicalRequestsAtOnceMakeOneBilledCall() throws Exception {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        byte[] wav = TestWav.silence(16_000);
        List<Future<Integer>> statuses = new ArrayList<>();
        try (ExecutorService clients = Executors.newFixedThreadPool(CLIENTS)) {
            for (int i = 0; i < CLIENTS; i++) {
                statuses.add(clients.submit(
                        () -> http.send(subtitleRequest(wav), HttpResponse.BodyHandlers.discarding()).statusCode()));
            }
            for (Future<Integer> status : statuses) {
                assertThat(status.get()).isEqualTo(200);
            }
        }

        String usage = http.send(HttpRequest.newBuilder(uri("/api/v1/global/usage")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        assertThat(stub.calls()).isEqualTo(1);
        assertThat(usage).isEqualTo("{\"usage\":" + StubTranscriptionService.BILLED_SECONDS + "}");
    }

    // -= Helpers =-
    private HttpRequest subtitleRequest(byte[] wav) {
        String boundary = "----test" + UUID.randomUUID();
        byte[] head = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"audio\"; filename=\"w.wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] body = new byte[head.length + wav.length + tail.length];
        System.arraycopy(head, 0, body, 0, head.length);
        System.arraycopy(wav, 0, body, head.length, wav.length);
        System.arraycopy(tail, 0, body, head.length + wav.length, tail.length);
        return HttpRequest.newBuilder(uri("/api/v1/subtitles"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
