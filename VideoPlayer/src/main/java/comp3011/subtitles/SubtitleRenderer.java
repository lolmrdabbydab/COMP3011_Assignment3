/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Draws subtitle cues as white sans-serif text with a black outline, sized and placed for a given frame.
 *
 * <p>Look (brief guideline 2 and the Netflix/DCMP guides it cites): bold {@code SansSerif} (Java's composite font, so
 * non-Latin scripts render too), white fill, black outline about 15% of the text height for legibility on any
 * background, centred near the bottom of the frame. Text height scales with the frame (5.5% of its height); a cue too
 * wide for 90% of the frame is shrunk to fit rather than cut. Each cue is rasterised once per frame size and cached:
 * every later frame only blends the cached {@link CueImage} (measured ≈ 0.15 ms on a 1920×800 frame vs ≈ 11 ms to
 * rasterise). Thread-safe: the cache is a {@link ConcurrentHashMap} whose {@code computeIfAbsent} renders a key once
 * while it stays cached (clearing the full cache can cause a harmless identical redraw), and Java2D draws into a
 * private image per call. One shared instance is used by every frame worker and the
 * on-screen overlay, so burned-in and overlaid subtitles look identical.
 */
public final class SubtitleRenderer {

    // -= Variables =-
    /** The instance shared by the subtitle frame processor and the overlay. */
    public static final SubtitleRenderer SHARED = new SubtitleRenderer();

    static final double TEXT_HEIGHT_FRACTION = 0.055;
    static final double BOTTOM_MARGIN_FRACTION = 0.06;
    static final double MAX_WIDTH_FRACTION = 0.9;
    private static final double OUTLINE_FRACTION = 0.15;
    private static final double LINE_SPACING = 1.15;
    private static final int MIN_TEXT_HEIGHT = 12;
    private static final int MAX_CACHED_CUES = 64;

    private final ConcurrentHashMap<Key, CueImage> cache = new ConcurrentHashMap<>();

    private record Key(SubtitleCue cue, int frameWidth, int frameHeight) {
    }

    // -= Functions =-
    /**
     * Returns the cue's image for a frame size, rendering it on first use.
     *
     * @param cue         the cue to draw
     * @param frameWidth  frame width in pixels
     * @param frameHeight frame height in pixels
     * @return the positioned image (shared, never modify it)
     */
    public CueImage render(SubtitleCue cue, int frameWidth, int frameHeight) {
        // Simple bound on memory: past cues are cheap to redraw if ever needed again
        if (cache.size() > MAX_CACHED_CUES) {
            cache.clear();
        }
        return cache.computeIfAbsent(new Key(cue, frameWidth, frameHeight),
                key -> draw(key.cue().lines(), key.frameWidth(), key.frameHeight()));
    }

    private static CueImage draw(List<String> lines, int frameWidth, int frameHeight) {
        FontRenderContext context = new FontRenderContext(null, true, true);
        float size = (float) Math.max(MIN_TEXT_HEIGHT, frameHeight * TEXT_HEIGHT_FRACTION);
        Font font = new Font(Font.SANS_SERIF, Font.BOLD, 1).deriveFont(size);
        double widest = lines.stream().mapToDouble(line -> new TextLayout(line, font, context).getAdvance()).max()
                .orElse(0);
        double maxWidth = frameWidth * MAX_WIDTH_FRACTION;
        Font fitted = widest > maxWidth ? font.deriveFont((float) (size * maxWidth / widest)) : font;
        return rasterise(lines, fitted, context, frameWidth, frameHeight);
    }

    // Outline first (stroke straddles the glyph edge), then the white fill on top
    private static CueImage rasterise(List<String> lines, Font font, FontRenderContext context, int frameWidth,
            int frameHeight) {
        double lineHeight = font.getSize2D() * LINE_SPACING;
        float outline = (float) (font.getSize2D() * OUTLINE_FRACTION);
        int padding = (int) Math.ceil(outline);
        TextLayout[] layouts = new TextLayout[lines.size()];
        double width = 0;
        for (int i = 0; i < layouts.length; i++) {
            layouts[i] = new TextLayout(lines.get(i), font, context);
            width = Math.max(width, layouts[i].getAdvance());
        }
        int imageWidth = (int) Math.ceil(width) + 2 * padding;
        int imageHeight = (int) Math.ceil(lineHeight * lines.size() + font.getSize2D() * 0.3) + 2 * padding;
        BufferedImage image = new BufferedImage(imageWidth, imageHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            graphics.setStroke(new BasicStroke(outline, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (int i = 0; i < layouts.length; i++) {
                double left = padding + (width - layouts[i].getAdvance()) / 2;
                double baseline = padding + lineHeight * i + layouts[i].getAscent();
                Shape glyphs = layouts[i].getOutline(AffineTransform.getTranslateInstance(left, baseline));
                graphics.setColor(Color.BLACK);
                graphics.draw(glyphs);
                graphics.setColor(Color.WHITE);
                graphics.fill(glyphs);
            }
        } finally {
            graphics.dispose();
        }
        int x = (frameWidth - imageWidth) / 2;
        int y = frameHeight - imageHeight - (int) Math.round(frameHeight * BOTTOM_MARGIN_FRACTION);
        int[] argb = image.getRGB(0, 0, imageWidth, imageHeight, null, 0, imageWidth);
        return new CueImage(x, y, imageWidth, imageHeight, argb);
    }
}
