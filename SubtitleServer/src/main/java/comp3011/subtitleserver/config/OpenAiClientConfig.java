/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.config;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import comp3011.subtitleserver.transcription.RetryPolicy;

/**
 * Builds the HTTP client and retry policy used to reach OpenAI, from {@link OpenAiProperties}.
 *
 * <p>Both timeouts are set on the HTTP client itself because a timed-out wait elsewhere would not stop the request.
 * HTTP/1.1 is deliberate: over HTTP/2 every retry shared the one connection that died with the network and never
 * recovered (measured), whereas HTTP/1.1 abandons a timed-out connection and the retry opens a new one.
 */
@Configuration
public class OpenAiClientConfig {

    /**
     * HTTP client for OpenAI with per-attempt connect and read timeouts.
     *
     * @param builder    Spring Boot's builder (JSON and multipart converters already registered)
     * @param properties timeout settings
     * @return a thread-safe client shared by all requests
     */
    @Bean
    public RestClient openAiRestClient(RestClient.Builder builder, OpenAiProperties properties) {
        HttpClient httpClient = httpClient(properties.connectTimeout());
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        return builder.requestFactory(requestFactory).build();
    }

    // One connection per request in flight, discarded on timeout, so an outage can't poison later requests
    static HttpClient httpClient(Duration connectTimeout) {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build();
    }

    /**
     * Retry rules for unavailable failures, shared by all requests.
     *
     * @param properties attempt count, delays and overall budget
     * @return the retry policy
     */
    @Bean
    public RetryPolicy openAiRetryPolicy(OpenAiProperties properties) {
        return new RetryPolicy(properties.maxAttempts(), properties.retryBaseDelay(), properties.retryMaxDelay(),
                properties.totalBudget());
    }
}
