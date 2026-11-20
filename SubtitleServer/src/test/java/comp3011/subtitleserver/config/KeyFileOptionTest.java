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

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * {@code --openai.key-file} is an operating system path, even inside the web server: a path climbing out of the working
 * directory must start the server, not be read as a servlet resource.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class KeyFileOptionTest {

    // -= Variables =-
    @Autowired
    private ApiKeySource apiKeySource;

    // -= Set-up =-
    // Must START with "..", so it is built from whatever this project's folder is called
    @DynamicPropertySource
    static void keyFileOutsideTheWorkingDirectory(DynamicPropertyRegistry registry) {
        String projectFolder = Path.of("").toAbsolutePath().getFileName().toString();
        registry.add("openai.key-file", () -> "../" + projectFolder + "/src/test/resources/test-api-key.txt");
    }

    // -= Tests =-
    @Test
    void parentRelativeKeyPathStartsTheServer() {
        assertThat(apiKeySource.source()).isEqualTo("key file test-api-key.txt");
    }
}
