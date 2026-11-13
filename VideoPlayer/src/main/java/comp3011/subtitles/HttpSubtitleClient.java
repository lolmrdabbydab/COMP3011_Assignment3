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
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Uploads audio windows to the local subtitle server ({@code POST http://localhost:8080/api/v1/subtitles}).
 *
 * <p>Time limits sit on the HTTP client itself: 2 s to connect, 60 s per request (the server's own retry budget is
 * 25 s). Outcome classes follow the server's contract: 200 = words; 503, 429, other 5xx, timeouts and refused
 * connections = {@link SubtitlesUnavailableException} (retry later); 502 and 4xx = {@link SubtitlesRejectedException}.
 * The JDK client and Jackson mapper are thread-safe, so one instance serves every request thread.
 */
public final class HttpSubtitleClient implements TranscriptionClient {

    // -= Variables =-
    /** The endpoint the brief specifies. */
    public static final URI DEFAULT_ENDPOINT = URI.create("http://localhost:8080/api/v1/subtitles");
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private final URI endpoint;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();

    // -= Constructors =-
    /**
     * Creates a client for a subtitle server endpoint.
     *
     * @param endpoint full URL of the subtitles endpoint
     */
    public HttpSubtitleClient(URI endpoint) {
        this.endpoint = endpoint;
        this.http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
    }

    // -= Functions =-
    @Override
    public WindowTranscript transcribe(AudioWindow window) {
        String boundary = "subtitle-window-" + UUID.randomUUID();
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(multipartBody(boundary, window)))
                .build();
        HttpResponse<byte[]> response = send(request);
        int status = response.statusCode();
        if (status == 200) {
            return WindowTranscript.from(window, parse(response.body()));
        }
        String reason = "Subtitle server answered HTTP " + status + " for window " + window.index();
        if (status == 502 || (status >= 400 && status < 500 && status != 429)) {
            throw new SubtitlesRejectedException(reason);
        }
        throw new SubtitlesUnavailableException(reason, null);
    }

    // Interrupt = the scheduler is shutting down: keep the flag and report the window as not done
    private HttpResponse<byte[]> send(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new SubtitlesUnavailableException("Cannot reach the subtitle server: " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SubtitlesUnavailableException("Subtitle request interrupted", e);
        }
    }

    private SubtitleResponse parse(byte[] body) {
        try {
            return json.readValue(body, SubtitleResponse.class);
        } catch (IOException e) {
            throw new SubtitlesRejectedException("Unreadable subtitle server response: " + e.getMessage());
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
