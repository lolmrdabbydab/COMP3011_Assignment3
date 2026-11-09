/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Finds the OpenAI API key once at start-up and keeps it out of code, config files and logs.
 *
 * <p>Order: the file named by {@code --openai.key-file=<path>} (the viva's {@code key.txt}, read in place off the
 * USB drive), otherwise the {@code OPENAI_API_KEY} environment variable (TITAN). A missing key stops the server at
 * start-up with instructions, rather than failing later on the first transcription. Only the key's source is ever
 * logged or printed. Immutable after construction, so safe to share across request threads.
 */
@Component
public class ApiKeySource {

    // -= Variables =-
    static final String ENVIRONMENT_VARIABLE = "OPENAI_API_KEY";
    private static final Logger log = LoggerFactory.getLogger(ApiKeySource.class);

    private final String apiKey;
    private final String source;

    // -= Constructors =-
    /**
     * Resolves the key from the configured file or the process environment.
     *
     * @param properties bound {@code openai.*} settings, used for {@code openai.key-file}
     */
    @Autowired
    public ApiKeySource(OpenAiProperties properties) {
        this(properties.keyFile() == null ? null : Path.of(properties.keyFile()),
                System.getenv(ENVIRONMENT_VARIABLE));
    }

    /**
     * Resolves the key from an explicit file, else an explicit environment value; the seam tests use, because the
     * real environment can't be changed from inside a running JVM.
     *
     * @param keyFile        key file to read, or null to use {@code environmentKey}
     * @param environmentKey value of {@code OPENAI_API_KEY}, or null if unset
     * @throws IllegalStateException if the file is unreadable or empty, or neither source provides a key
     */
    public ApiKeySource(Path keyFile, String environmentKey) {
        if (keyFile != null) {
            this.apiKey = readKeyFile(keyFile);
            this.source = "key file " + keyFile.getFileName();
        } else if (environmentKey != null && !environmentKey.isBlank()) {
            this.apiKey = environmentKey.strip();
            this.source = "environment variable " + ENVIRONMENT_VARIABLE;
        } else {
            throw new IllegalStateException("No OpenAI API key: start with --openai.key-file=<path to key.txt> "
                    + "or set the " + ENVIRONMENT_VARIABLE + " environment variable");
        }
        log.info("OpenAI API key loaded from {}", source);
    }

    // -= Functions =-
    /**
     * Returns the key for the {@code Authorization} header; never log or echo the returned value.
     *
     * @return the API key, without surrounding whitespace
     */
    public String apiKey() {
        return apiKey;
    }

    /**
     * Describes where the key came from without revealing it.
     *
     * @return e.g. {@code "key file key.txt"} or {@code "environment variable OPENAI_API_KEY"}
     */
    public String source() {
        return source;
    }

    // Keeps the key out of any accidental log line or debugger print of this object
    @Override
    public String toString() {
        return "ApiKeySource[" + source + "]";
    }

    // An explicitly named file that is missing or empty fails loudly instead of silently using another key
    private static String readKeyFile(Path keyFile) {
        try {
            String key = Files.readString(keyFile, StandardCharsets.UTF_8).strip();
            if (key.isEmpty()) {
                throw new IllegalStateException("OpenAI key file is empty: " + keyFile);
            }
            return key;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read OpenAI key file " + keyFile + ": " + e.getMessage(), e);
        }
    }
}
