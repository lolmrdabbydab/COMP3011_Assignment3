/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
    void aByteOrderMarkFromWindowsEditorsIsNotPartOfTheKey() throws IOException {
        Path utf8 = Files.write(folder.resolve("utf8.txt"), ("\uFEFF" + FILE_KEY).getBytes(StandardCharsets.UTF_8));
        Path utf16 = Files.write(folder.resolve("utf16.txt"), FILE_KEY.getBytes(StandardCharsets.UTF_16));

        assertThat(new ApiKeySource(utf8, null).apiKey()).isEqualTo(FILE_KEY);
        assertThat(new ApiKeySource(utf16, null).apiKey()).isEqualTo(FILE_KEY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\nsecond-line", " second-word", "\u0001", "\u2019"})
    void aMalformedKeyStopsStartUpWithoutShowingIt(String stray) throws IOException {
        Path keyFile = Files.writeString(folder.resolve("key.txt"), FILE_KEY + stray);

        assertThatThrownBy(() -> new ApiKeySource(keyFile, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(FILE_KEY)
                .hasNoCause();
        assertThatThrownBy(() -> new ApiKeySource(null, ENVIRONMENT_KEY + stray))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(ENVIRONMENT_KEY);
    }

    @Test
    void toStringNeverRevealsTheKey() {
        assertThat(new ApiKeySource(null, ENVIRONMENT_KEY).toString()).doesNotContain(ENVIRONMENT_KEY);
    }
}
