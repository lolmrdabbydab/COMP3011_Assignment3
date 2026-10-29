/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Key loading: the key file wins over the environment, a named-but-bad file fails loudly, no key stops start-up,
 * and the key never shows up in messages or {@code toString}.
 */
class ApiKeySourceTest {

    private static final String FILE_KEY = "file-key-not-a-real-secret";
    private static final String ENVIRONMENT_KEY = "environment-key-not-a-real-secret";

    @TempDir
    Path folder;

    @Test
    void keyFileWinsOverTheEnvironmentAndIsTrimmed() throws IOException {
        Path keyFile = Files.writeString(folder.resolve("key.txt"), "  " + FILE_KEY + "\r\n");

        ApiKeySource source = new ApiKeySource(keyFile, ENVIRONMENT_KEY);

        assertThat(source.apiKey()).isEqualTo(FILE_KEY);
        assertThat(source.source()).isEqualTo("key file key.txt");
    }

    @Test
    void environmentIsUsedWhenNoFileIsNamed() {
        ApiKeySource source = new ApiKeySource(null, ENVIRONMENT_KEY);

        assertThat(source.apiKey()).isEqualTo(ENVIRONMENT_KEY);
        assertThat(source.source()).isEqualTo("environment variable OPENAI_API_KEY");
    }

    @Test
    void missingKeyFileFailsLoudlyInsteadOfFallingBack() {
        assertThatThrownBy(() -> new ApiKeySource(folder.resolve("absent.txt"), ENVIRONMENT_KEY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Cannot read OpenAI key file");
    }

    @Test
    void emptyKeyFileFailsLoudly() throws IOException {
        Path keyFile = Files.writeString(folder.resolve("key.txt"), "\n");

        assertThatThrownBy(() -> new ApiKeySource(keyFile, null)).hasMessageContaining("empty");
    }

    @Test
    void noKeyAnywhereExplainsBothOptions() {
        assertThatThrownBy(() -> new ApiKeySource(null, "  "))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("--openai.key-file")
                .hasMessageContaining("OPENAI_API_KEY");
    }

    @Test
    void toStringNeverRevealsTheKey() {
        assertThat(new ApiKeySource(null, ENVIRONMENT_KEY).toString()).doesNotContain(ENVIRONMENT_KEY);
    }
}
