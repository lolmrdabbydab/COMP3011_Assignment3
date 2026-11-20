/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
// Written by Claude to speed up the testing process
package comp3011.subtitleserver.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import comp3011.subtitleserver.StubTranscriptionService;
import comp3011.subtitleserver.TestWav;
import comp3011.subtitleserver.cache.TranscriptCache;
import comp3011.subtitleserver.cache.TranscriptFiles;
import comp3011.subtitleserver.subtitles.SubtitleService;
import comp3011.subtitleserver.transcription.TranscriptionService;
import comp3011.subtitleserver.transcription.UpstreamRejectedException;
import comp3011.subtitleserver.transcription.UpstreamRequestRefusedException;
import comp3011.subtitleserver.transcription.UpstreamUnavailableException;
import comp3011.subtitleserver.usage.UsageMeter;

/**
 * The HTTP contract of both endpoints, with OpenAI replaced by {@link StubTranscriptionService} (injected below):
 * response shape, usage accounting, non-speech filtering, and the error status for every failure type.
 */
@WebMvcTest(controllers = {SubtitleController.class, UsageController.class},
        properties = "subtitles.cache-dir=target/test-cache/${random.uuid}")
@Import({SubtitleService.class, UsageMeter.class, TranscriptCache.class, TranscriptFiles.class,
        SubtitleControllerTest.StubConfig.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class SubtitleControllerTest {

    /**
     * Supplies the stub as the only {@link TranscriptionService} in this test's context.
     */
    @TestConfiguration
    static class StubConfig {
        @Bean
        StubTranscriptionService stubTranscriptionService() {
            return new StubTranscriptionService();
        }
    }

    // -= Variables =-
    @Autowired
    private MockMvc mvc;
    @Autowired
    private StubTranscriptionService stub;

    private static MockMultipartFile wavPart(byte[] bytes) {
        return new MockMultipartFile("audio", "window.wav", "audio/wav", bytes);
    }

    // -= Tests =-
    @Test
    void returnsSpeechOnlyAndRecordsBilledUsage() throws Exception {
        mvc.perform(multipart("/api/v1/subtitles").file(wavPart(TestWav.silence(16_000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.durationSeconds").value(11.99))
                .andExpect(jsonPath("$.cached").value(false))
                .andExpect(jsonPath("$.segments.length()").value(1))
                .andExpect(jsonPath("$.segments[0].text").value("Run! Run!"))
                .andExpect(jsonPath("$.words.length()").value(2))
                .andExpect(jsonPath("$.words[0].word").value("Run"));

        mvc.perform(get("/api/v1/global/usage"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"usage\": 12.0}", true));
    }

    @Test
    void usageStartsAtZeroAsAFloatingPointNumber() throws Exception {
        mvc.perform(get("/api/v1/global/usage"))
                .andExpect(status().isOk())
                .andExpect(content().string("{\"usage\":0.0}"));
    }

    @Test
    void notAWavFileIsRejectedWithoutCallingOpenAi() throws Exception {
        mvc.perform(multipart("/api/v1/subtitles").file(wavPart("ID3 this is an mp3".getBytes())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Audio must be a WAV file with sample data"));

        assertThat(stub.calls()).isZero();
    }

    @Test
    void missingAudioPartIsABadRequest() throws Exception {
        mvc.perform(multipart("/api/v1/subtitles").file(new MockMultipartFile("file", TestWav.silence(16))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Missing multipart part 'audio'"));
    }

    @Test
    void outageIsServiceUnavailableWithRetryAfterAndNoUsage() throws Exception {
        stub.failWith(new UpstreamUnavailableException("Cannot reach OpenAI", null));

        mvc.perform(multipart("/api/v1/subtitles").file(wavPart(TestWav.silence(16_000))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(jsonPath("$.message").value("Cannot reach OpenAI"));
        mvc.perform(get("/api/v1/global/usage")).andExpect(content().string("{\"usage\":0.0}"));
    }

    @Test
    void repeatAudioIsServedFromTheCacheDuringAnOutageWithoutMoreUsage() throws Exception {
        mvc.perform(multipart("/api/v1/subtitles").file(wavPart(TestWav.silence(16_000))))
                .andExpect(jsonPath("$.cached").value(false));
        stub.failWith(new UpstreamUnavailableException("Cannot reach OpenAI", null));

        mvc.perform(multipart("/api/v1/subtitles").file(wavPart(TestWav.silence(16_000))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cached").value(true))
                .andExpect(jsonPath("$.segments[0].text").value("Run! Run!"));
        mvc.perform(get("/api/v1/global/usage")).andExpect(content().string("{\"usage\":12.0}"));
    }

    @Test
    void aRefusalThatIsNotAboutTheKeyIsUnprocessable() throws Exception {
        stub.failWith(new UpstreamRequestRefusedException("OpenAI rejected the request (HTTP 400)", null));

        mvc.perform(multipart("/api/v1/subtitles").file(wavPart(TestWav.silence(16_000))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value("OpenAI rejected the request (HTTP 400)"));
    }

    @Test
    void providerRejectionIsBadGateway() throws Exception {
        stub.failWith(new UpstreamRejectedException("OpenAI rejected the API key (HTTP 401)", null));

        mvc.perform(multipart("/api/v1/subtitles").file(wavPart(TestWav.silence(16_000))))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.message").value("OpenAI rejected the API key (HTTP 401)"));
    }
}
