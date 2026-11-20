/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Uploads audio windows to the local subtitle server ({@code POST http://localhost:8080/api/v1/subtitles}).
 *
 * <p>Time limits: 2 s to connect, and 60 s for the whole exchange including the response body, which the HTTP
 * client's own request timeout doesn't cover (measured). Outcome classes follow the server's contract: 200 = words;
 * 503, 429, other 5xx, timeouts and refused connections = {@link SubtitlesUnavailableException} (retry later); 502 = a
 * refused key, {@link SubtitlesRejectedException}; other 4xx and unreadable answers = {@link SubtitlesFailedException}.
 * A window with under 0.1 s of sound (the sound track is shorter than the video) is answered without uploading.
 * The JDK client and Jackson mapper are thread-safe, so one instance serves every request thread.
 */
public final class HttpSubtitleClient implements TranscriptionClient {

    // -= Variables =-
    /** The endpoint the brief specifies. */
    public static final URI DEFAULT_ENDPOINT = URI.create("http://localhost:8080/api/v1/subtitles");
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    // whisper-1 refuses anything shorter, and there are no words in it to find
    private static final int SHORTEST_UPLOAD_BYTES =
            WavEncoder.HEADER_BYTES + SpeechResampler.OUTPUT_RATE / 10 * Short.BYTES;

    private final URI endpoint;
    private final Duration timeout;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();

    // -= Constructors =-
    /**
     * Creates a client for a subtitle server endpoint.
     *
     * @param endpoint full URL of the subtitles endpoint
     */
    public HttpSubtitleClient(URI endpoint) {
        this(endpoint, REQUEST_TIMEOUT);
    }

    // Seam for tests: a short limit keeps the stalled-response test fast
    HttpSubtitleClient(URI endpoint, Duration timeout) {
        this.endpoint = endpoint;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    }

    // -= Functions =-
    @Override
    public WindowTranscript transcribe(AudioWindow window) {
        if (window.wav().length < SHORTEST_UPLOAD_BYTES) {
            return new WindowTranscript(window.index(), List.of(), true);
        }
        String boundary = "subtitle-window-" + UUID.randomUUID();
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(timeout)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody(boundary, window)))
                .build();
        HttpResponse<byte[]> response = send(request);
        int status = response.statusCode();
        if (status == 200) {
            return WindowTranscript.from(window, parse(response.body()));
        }
        String reason = "Subtitle server answered HTTP " + status + " for window " + window.index();
        if (status == 502) {
            throw new SubtitlesRejectedException(reason);
        }
        if (status >= 400 && status < 500 && status != 429) {
            throw new SubtitlesFailedException(reason);
        }
        throw new SubtitlesUnavailableException(reason, null);
    }

    // Interrupt = the scheduler is shutting down: keep the flag and report the window as not done
    private HttpResponse<byte[]> send(HttpRequest request) {
        CompletableFuture<HttpResponse<byte[]>> exchange =
                http.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
        try {
            return exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            throw new SubtitlesUnavailableException("The subtitle server did not finish answering in time", e);
        } catch (ExecutionException e) {
            throw new SubtitlesUnavailableException("Cannot reach the subtitle server: " + e.getCause(), e.getCause());
        } catch (InterruptedException e) {
            exchange.cancel(true);
            Thread.currentThread().interrupt();
            throw new SubtitlesUnavailableException("Subtitle request interrupted", e);
        }
    }

    private SubtitleResponse parse(byte[] body) {
        try {
            return json.readValue(body, SubtitleResponse.class);
        } catch (IOException e) {
            throw new SubtitlesFailedException("Unreadable subtitle server response: " + e.getMessage());
        }
    }

    // One part named "audio", as the server's endpoint expects
    private static byte[] multipartBody(String boundary, AudioWindow window) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(window.wav().length + 256);
        String head = "--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"audio\"; filename=\"window-" + window.index() + ".wav\"\r\n"
                + "Content-Type: audio/wav\r\n\r\n";
        body.writeBytes(head.getBytes(StandardCharsets.US_ASCII));
        body.writeBytes(window.wav());
        body.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.US_ASCII));
        return body.toByteArray();
    }
}
