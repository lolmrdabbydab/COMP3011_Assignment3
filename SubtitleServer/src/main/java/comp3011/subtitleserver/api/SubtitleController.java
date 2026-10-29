/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.api;

import java.io.IOException;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import comp3011.subtitleserver.subtitles.SubtitleService;

/**
 * {@code POST /api/v1/subtitles}: receives a window of the media's audio from the player, returns subtitle timings.
 *
 * <p>Stateless: each request runs on its own virtual thread and all shared state lives in thread-safe services.
 */
@RestController
public class SubtitleController {

    // -= Variables =-
    private final SubtitleService subtitleService;

    // -= Constructors =-
    /**
     * Creates the controller.
     *
     * @param subtitleService turns audio into subtitles
     */
    public SubtitleController(SubtitleService subtitleService) {
        this.subtitleService = subtitleService;
    }

    // -= Functions =-
    /**
     * Transcribes one uploaded WAV window.
     *
     * @param audio multipart part {@code audio}: a WAV file of the media's original audio
     * @return segments and words timed from the start of the upload
     * @throws IOException if the upload can't be read
     */
    @PostMapping(path = "/api/v1/subtitles", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SubtitleResponse subtitles(@RequestPart("audio") MultipartFile audio) throws IOException {
        return subtitleService.subtitlesFor(audio.getBytes());
    }
}
