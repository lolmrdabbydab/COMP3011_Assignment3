/*
 * Created for Adelaide University COMP3011 Assignment 3.
 *
 * Authors:
 *   1. Thai Le, a1919965
 *
 * Copyright 2026 Thai Le
 */
package comp3011.subtitles;

import java.nio.ByteBuffer;

/**
 * A rendered subtitle: white outlined text on a transparent background, and where it sits on the frame.
 *
 * <p>Immutable after construction (the pixel array is never written again), so one instance is shared by every frame
 * worker and by the on-screen overlay. Coordinates are in frame pixels.
 *
 * @param x      left edge on the frame
 * @param y      top edge on the frame
 * @param width  image width in pixels
 * @param height image height in pixels
 * @param argb   non-premultiplied ARGB pixels, row by row
 */
public record CueImage(int x, int y, int width, int height, int[] argb) {

    /**
     * Alpha-blends this image onto an 8-bit BGR frame in place.
     *
     * @param pixels   the frame's pixel buffer (absolute access only; its position is not changed)
     * @param stride   bytes per frame row
     * @param channels bytes per pixel (3 for BGR)
     * @param frameWidth  frame width, to clip anything outside the frame
     * @param frameHeight frame height, to clip anything outside the frame
     */
    public void drawOnto(ByteBuffer pixels, int stride, int channels, int frameWidth, int frameHeight) {
        for (int row = 0; row < height; row++) {
            int frameY = y + row;
            if (frameY < 0 || frameY >= frameHeight) {
                continue;
            }
            for (int column = 0; column < width; column++) {
                int frameX = x + column;
                int pixel = argb[row * width + column];
                int alpha = pixel >>> 24;
                if (alpha == 0 || frameX < 0 || frameX >= frameWidth) {
                    continue;
                }
                int base = frameY * stride + frameX * channels;
                blend(pixels, base, pixel & 0xff, alpha);
                blend(pixels, base + 1, (pixel >> 8) & 0xff, alpha);
                blend(pixels, base + 2, (pixel >> 16) & 0xff, alpha);
            }
        }
    }

    private static void blend(ByteBuffer pixels, int index, int source, int alpha) {
        int destination = pixels.get(index) & 0xff;
        pixels.put(index, (byte) ((source * alpha + destination * (255 - alpha) + 127) / 255));
    }
}
