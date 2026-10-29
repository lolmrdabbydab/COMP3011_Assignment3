/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point of the subtitle web service used by the COMP3011 video player.
 *
 * <p>Serves {@code POST /api/v1/subtitles} (player audio in, subtitle words and timings out, via OpenAI
 * {@code whisper-1}) and {@code GET /api/v1/global/usage} (cumulative transcription seconds). Run with
 * {@code java -jar SubtitleServer.jar --openai.key-file=<path to key.txt>}, or with {@code OPENAI_API_KEY} set.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SubtitleServerApplication {

    /**
     * Starts the embedded Tomcat server on 127.0.0.1:8080.
     *
     * @param args Spring Boot command-line arguments, e.g. {@code --openai.key-file=/Volumes/USB/key.txt}
     */
    public static void main(String[] args) {
        SpringApplication.run(SubtitleServerApplication.class, args);
    }
}
