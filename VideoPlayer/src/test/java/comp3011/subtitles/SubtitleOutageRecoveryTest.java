/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/**
 * Player to server outage over real HTTP: the real client and scheduler against a stub server (the JDK's
 * {@link HttpServer}) that is down, then failing, then healthy. Subtitles must come back with no user action.
 */
class SubtitleOutageRecoveryTest {

    private static final String SUBTITLES = """
            {"durationSeconds":12.0,"cached":false,"segments":[{"start":0.0,"end":1.0,"text":"Back again."}],
             "words":[{"word":"Back","start":0.1,"end":0.4},{"word":"again","start":0.5,"end":0.9}]}""";

    private final List<SubtitleStatus> statuses = new CopyOnWriteArrayList<>();

    // -= Tests =-
    @Test
    void subtitlesReturnByThemselvesWhenTheServerComesBack() throws Exception {
        int port;
        // A plain socket, closed: a never-started HttpServer keeps accepting after stop, so nothing would be refused
        try (ServerSocket unused = new ServerSocket(0)) {
            port = unused.getLocalPort();
        }
        URI endpoint = URI.create("http://127.0.0.1:" + port + "/api/v1/subtitles");
        SubtitleScheduler.Settings fast = new SubtitleScheduler.Settings(2, 2,
                Duration.ofMillis(50), Duration.ofMillis(200), Duration.ofMillis(500));

        try (SubtitleScheduler scheduler = new SubtitleScheduler(() -> new StubWindowSource(1, 0),
                new HttpSubtitleClient(endpoint), statuses::add, fast, true)) {
            await(() -> statuses.contains(SubtitleStatus.OFFLINE));

            HttpServer failing = serve(port, 503, "{}");
            Thread.sleep(300);
            failing.stop(0);
            assertEquals(SubtitleStatus.OFFLINE, statuses.getLast(), "still reported while the server answers 503");

            HttpServer healthy = serve(port, 200, SUBTITLES);
            try {
                await(() -> statuses.getLast() == SubtitleStatus.READY);
                assertEquals(List.of("Back again."), scheduler.timeline().cueAt(500_000).lines());
            } finally {
                healthy.stop(0);
            }
        }
    }

    // -= Helpers =-
    private static HttpServer serve(int port, int status, String json) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/api/v1/subtitles", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "timed out");
            Thread.sleep(10);
        }
    }
}
