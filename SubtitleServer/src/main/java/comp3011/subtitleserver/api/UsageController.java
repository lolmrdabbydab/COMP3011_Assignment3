/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitleserver.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import comp3011.subtitleserver.usage.UsageMeter;

/**
 * {@code GET /api/v1/global/usage}: cumulative transcription usage in seconds.
 */
@RestController
public class UsageController {

    // -= Variables =-
    private final UsageMeter usageMeter;

    // -= Constructors =-
    /**
     * Creates the controller.
     *
     * @param usageMeter the shared usage counter
     */
    public UsageController(UsageMeter usageMeter) {
        this.usageMeter = usageMeter;
    }

    // -= Functions =-
    /**
     * Reports total usage so far.
     *
     * @return {@code {"usage": s}}
     */
    @GetMapping("/api/v1/global/usage")
    public UsageResponse usage() {
        return new UsageResponse(usageMeter.totalSeconds());
    }
}
