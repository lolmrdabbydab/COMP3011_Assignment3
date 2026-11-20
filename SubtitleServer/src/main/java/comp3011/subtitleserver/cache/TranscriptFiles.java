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
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import comp3011.subtitleserver.transcription.Transcript;

/**
 * The transcript cache's disk copy: one JSON file per key, plus a loudness outline to recognise excerpts by, so
 * subtitles survive a server restart.
 *
 * <p>A file appears whole or not at all (written to a temporary file, then moved atomically), so a reader or a crash
 * never sees half an entry. An unreadable entry is logged and treated as a miss; a failed write is logged and only
 * costs persistence. Files hold text, timings and that outline only, never audio or the API key. Thread-safe: no
 * mutable state, and {@link TranscriptCache} admits one writer per key.
 */
@Component
public class TranscriptFiles {

    // -= Variables =-
    private static final String FINGERPRINT = ".fingerprint";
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
            writeWhole(key, fileFor(key), json.writeValueAsBytes(transcript));
        } catch (IOException failed) {
            log.error("Cannot save transcript to {}; it stays cached only until restart", directory, failed);
        }
    }

    /**
     * Stores the outline that lets excerpts of this entry's audio be recognised.
     *
     * @param key   hexadecimal cache key
     * @param bytes the outline
     */
    public void writeFingerprint(String key, byte[] bytes) {
        try {
            writeWhole(key, directory.resolve(key + FINGERPRINT), bytes);
        } catch (IOException failed) {
            log.error("Cannot save audio outline to {}; excerpts match only until restart", directory, failed);
        }
    }

    /**
     * Reads every stored outline.
     *
     * @return outlines by cache key; empty if there are none or the folder can't be read
     */
    public Map<String, byte[]> readFingerprints() {
        if (!Files.isDirectory(directory)) {
            return Map.of();
        }
        Map<String, byte[]> outlines = new HashMap<>();
        try (DirectoryStream<Path> saved = Files.newDirectoryStream(directory, "*" + FINGERPRINT)) {
            for (Path file : saved) {
                String name = file.getFileName().toString();
                outlines.put(name.substring(0, name.length() - FINGERPRINT.length()), Files.readAllBytes(file));
            }
        } catch (IOException unreadable) {
            log.warn("Cannot read every audio outline in {}: {}", directory, unreadable.getMessage());
        }
        return outlines;
    }

    private void writeWhole(String key, Path target, byte[] bytes) throws IOException {
        Files.createDirectories(directory);
        Path partial = Files.createTempFile(directory, key, ".partial");
        try {
            Files.write(partial, bytes);
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    private Path fileFor(String key) {
        return directory.resolve(key + ".json");
    }
}
