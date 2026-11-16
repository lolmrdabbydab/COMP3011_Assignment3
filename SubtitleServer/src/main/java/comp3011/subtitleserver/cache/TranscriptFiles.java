/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import comp3011.subtitleserver.transcription.Transcript;

/**
 * The transcript cache's disk copy: one JSON file per key, so subtitles survive a server restart.
 *
 * <p>A file appears whole or not at all (written to a temporary file, then moved atomically), so a reader or a crash
 * never sees half an entry. An unreadable entry is logged and treated as a miss; a failed write is logged and only
 * costs persistence. Files hold transcript text and timings only, never audio or the API key. Thread-safe: no mutable
 * state, and {@link TranscriptCache} admits one writer per key.
 */
@Component
public class TranscriptFiles {

    // -= Variables =-
    private static final Logger log = LoggerFactory.getLogger(TranscriptFiles.class);

    private final Path directory;
    private final ObjectMapper json = new ObjectMapper();

    // -= Constructors =-
    /**
     * Creates the store; the folder is only created on the first write.
     *
     * @param directory cache folder, text so that Spring can't read it as a servlet resource
     */
    public TranscriptFiles(@Value("${subtitles.cache-dir}") String directory) {
        this.directory = Path.of(directory);
    }

    // -= Functions =-
    /**
     * Reads one entry.
     *
     * @param key hexadecimal cache key
     * @return the transcript, or empty if absent or unreadable
     */
    public Optional<Transcript> read(String key) {
        try {
            return Optional.of(json.readValue(Files.readAllBytes(fileFor(key)), Transcript.class));
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        } catch (IOException unreadable) {
            log.warn("Ignoring unreadable transcript cache entry {}: {}", fileFor(key), unreadable.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Stores one entry atomically.
     *
     * @param key        hexadecimal cache key
     * @param transcript the unfiltered transcript
     */
    public void write(String key, Transcript transcript) {
        try {
            Files.createDirectories(directory);
            Path partial = Files.createTempFile(directory, key, ".partial");
            try {
                Files.write(partial, json.writeValueAsBytes(transcript));
                Files.move(partial, fileFor(key), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(partial);
            }
        } catch (IOException failed) {
            log.error("Cannot save transcript to {}; it stays cached only until restart", directory, failed);
        }
    }

    private Path fileFor(String key) {
        return directory.resolve(key + ".json");
    }
}
