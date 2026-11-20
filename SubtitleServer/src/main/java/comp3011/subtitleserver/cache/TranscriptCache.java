/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.cache;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import comp3011.subtitleserver.transcription.Transcript;

/**
 * Server-side transcript cache shared by every player and session.
 *
 * <p><b>Invariant:</b> for one key there is at most one upstream call in progress, and a stored transcript is never
 * changed. <b>Key:</b> SHA-256 of the model, the prompt and the uploaded audio bytes, so a renamed file or another
 * client hits, and a different model or prompt misses. On a miss the owner asks the {@link ExcerptIndex}, so a trimmed
 * or re-encoded excerpt of audio already paid for hits as well.
 *
 * <p><b>Coordination (single flight):</b> {@code putIfAbsent} atomically admits one owner per key; everyone else waits
 * on the owner's {@link CompletableFuture}. The owner reads the disk or calls upstream with no lock held. A failure is
 * handed to the waiters and removed before it completes, so it is never cached and the next request tries again.
 * Transcripts are immutable (write once), so sharing them needs no further locking. They are small (a few kilobytes
 * per 12 s window) and are kept for the life of the process and on disk.
 */
@Component
public class TranscriptCache {

    /**
     * A transcript and where it came from.
     *
     * @param transcript the unfiltered transcript
     * @param cached     true unless this caller's own request went upstream
     */
    public record Lookup(Transcript transcript, boolean cached) {
    }

    // -= Variables =-
    private static final Logger log = LoggerFactory.getLogger(TranscriptCache.class);
    private static final String KEY_VERSION = "v1";

    private final ConcurrentHashMap<String, CompletableFuture<Transcript>> entries = new ConcurrentHashMap<>();
    private final TranscriptFiles files;
    private final byte[] keyScope;
    private final ExcerptIndex excerpts;

    // -= Constructors =-
    /**
     * Creates the cache.
     *
     * @param files  the disk copy that survives restarts
     * @param model  transcription model, part of every key
     * @param prompt style prompt, part of every key
     */
    public TranscriptCache(TranscriptFiles files, @Value("${openai.model}") String model,
            @Value("${openai.prompt}") String prompt) {
        this.files = files;
        this.keyScope = (KEY_VERSION + '\0' + model + '\0' + prompt + '\0').getBytes(StandardCharsets.UTF_8);
        this.excerpts = new ExcerptIndex(files, Long.parseUnsignedLong(keyFor(new byte[0]).substring(0, 16), 16));
    }

    // -= Functions =-
    /**
     * Returns the audio's transcript, calling {@code upstream} only if nobody has transcribed or is transcribing it.
     *
     * @param audio    the uploaded audio
     * @param upstream makes the real call; runs at most once at a time per key, with no lock held
     * @return the transcript and whether it was cached
     */
    public Lookup getOrTranscribe(byte[] audio, Supplier<Transcript> upstream) {
        String key = keyFor(audio);
        CompletableFuture<Transcript> mine = new CompletableFuture<>();
        CompletableFuture<Transcript> existing = entries.putIfAbsent(key, mine);
        if (existing != null) {
            return new Lookup(resultOf(existing), true);
        }
        try {
            Optional<Transcript> stored = files.read(key);
            Optional<AudioFingerprint> outline = stored.isPresent() ? Optional.empty() : AudioFingerprint.of(audio);
            Optional<Transcript> known = stored.or(() -> outline.flatMap(excerpts::find));
            Transcript transcript = known.orElseGet(upstream);
            if (stored.isEmpty()) {
                files.write(key, transcript);
            } else {
                log.info("Transcript served from the disk cache");
            }
            if (known.isEmpty()) {
                outline.ifPresent(heard -> excerpts.add(key, heard, transcript));
            }
            mine.complete(transcript);
            return new Lookup(transcript, known.isPresent());
        } catch (RuntimeException | Error failure) {
            entries.remove(key, mine);
            mine.completeExceptionally(failure);
            throw failure;
        }
    }

    // Rethrows the owner's own exception, so waiters get the same retry-or-reject classification
    private static Transcript resultOf(CompletableFuture<Transcript> future) {
        try {
            return future.join();
        } catch (CompletionException failed) {
            if (failed.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw failed;
        }
    }

    private String keyFor(byte[] audio) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(keyScope);
            return HexFormat.of().formatHex(digest.digest(audio));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Every Java runtime must provide SHA-256", e);
        }
    }
}
