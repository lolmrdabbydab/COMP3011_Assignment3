/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011;

import java.nio.ByteBuffer;

import org.bytedeco.javacv.Frame;

import comp3011.subtitles.SubtitleCue;
import comp3011.subtitles.SubtitleFeed;
import comp3011.subtitles.SubtitleRenderer;

/**
 * The {@code -S, --subtitle-frames} effect: draws the subtitle spoken at each frame's media time onto the frame.
 *
 * <p>It is an ordinary frame processor, applied in command-line order like the others, so effects after it change
 * the subtitles too ({@code -SbS} draws bleed-aged subtitles under crisp ones). Because frame workers run ahead of the
 * screen, switching subtitles off or on reaches this effect's output about 0.85 s later (measured); the model therefore
 * draws {@code -S} instances at the END of the stack at display time instead, where toggling is instant. Only the frame
 * number after it still counts as the end, because the number sits clear of the subtitles ({@code -Sn} = {@code -nS}).
 *
 * <p>Thread-safety: shared by all frame workers. It keeps no per-frame state; the feed is read through a
 * {@code volatile} field and the renderer is thread-safe, so concurrent {@link #process} calls are independent.
 * Deterministic for a given feed: the cue depends only on the frame's media timestamp.
 */
public class SubtitleFrameProcessor extends FrameProcessor {

    // -= Variables =-
    private volatile SubtitleFeed feed;

    // -= Functions =-
    /**
     * Connects the processor to the player's subtitles; must happen before playback starts.
     *
     * @param subtitleFeed the switch state and cues
     */
    public void bind(SubtitleFeed subtitleFeed) {
        this.feed = subtitleFeed;
    }

    // An unbound processor would silently draw nothing, so starting without a feed fails loudly
    @Override
    public void initialise(InfoVideo videoInfo) throws Exception {
        if (feed == null) {
            throw new IllegalStateException("SubtitleFrameProcessor used without a subtitle feed: call bind first");
        }
        super.initialise(videoInfo);
    }

    @Override
    public void process(Frame frame, InfoFrame info) {
        SubtitleFeed current = feed;
        if (!current.isShowing()) {
            return;
        }
        SubtitleCue cue = current.cueAt(info.timestampUs());
        if (cue == null) {
            return;
        }
        SubtitleRenderer.SHARED.render(cue, videoInfo.imageWidth(), videoInfo.imageHeight())
                .drawOnto((ByteBuffer) frame.image[0], videoInfo.imageStride(), videoInfo.imageChannels(),
                        videoInfo.imageWidth(), videoInfo.imageHeight());
    }
}
