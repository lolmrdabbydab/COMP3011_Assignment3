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

import java.net.http.HttpClient;
import java.time.Duration;

import org.junit.jupiter.api.Test;

/**
 * Guards the network-outage fix: over HTTP/2 one silently dead connection was reused by every retry and never
 * recovered (measured), so the OpenAI client must stay on HTTP/1.1.
 */
class OpenAiClientConfigTest {

    @Test
    void openAiCallsUseHttpOneSoATimeoutAbandonsADeadConnection() {
        try (HttpClient client = OpenAiClientConfig.httpClient(Duration.ofSeconds(1))) {
            assertThat(client.version()).isEqualTo(HttpClient.Version.HTTP_1_1);
        }
    }
}
