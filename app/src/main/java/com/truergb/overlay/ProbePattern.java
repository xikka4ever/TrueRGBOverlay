package com.truergb.overlay;

import java.nio.ByteBuffer;

/** Static marker used only before enabling the filter. No screen frames are stored. */
final class ProbePattern {
    static final int[] COLORS = {
        0xffff00ff, 0xff00ff00, 0xff00ffff,
        0xffffff00, 0xff0000ff, 0xffff0000,
        0xff00ff00, 0xffff00ff, 0xffffff00
    };
    static final float SIZE_FRACTION = 0.26f;
    private ProbePattern() {}

    static boolean matches(ByteBuffer pixels, int width, int height, int rowStride, int pixelStride) {
        if (pixels == null || pixelStride < 4 || width < 30 || height < 30) return false;
        // The overlay is centered in the display's usable area. Allow margins and scaling.
        int expected = Math.max(3, Math.round(Math.min(width, height) * SIZE_FRACTION / 3f));
        int minStep = Math.max(3, (int)(expected * 0.55));
        int maxStep = Math.max(minStep, (int)(expected * 1.35));
        for (int step = minStep; step <= maxStep; step += 2) {
            int increment = Math.max(1, step / 5);
            for (int y = (int)(height * .36); y < height * .64; y += increment) {
                for (int x = (int)(width * .32); x < width * .68; x += increment) {
                    // The central blue square is a quick early rejection.
                    if (!pixelMatches(pixels, width, height, rowStride, pixelStride, x, y, COLORS[4])) continue;
                    int hits = 0;
                    for (int i = 0; i < 9; i++) {
                        int px = x + (i % 3 - 1) * step;
                        int py = y + (i / 3 - 1) * step;
                        if (pixelMatches(pixels, width, height, rowStride, pixelStride, px, py, COLORS[i])) hits++;
                    }
                    if (hits >= 8) return true;
                }
            }
        }
        return false;
    }

    private static boolean pixelMatches(ByteBuffer b, int w, int h, int row, int pixel, int x, int y, int color) {
        if (x < 0 || y < 0 || x >= w || y >= h) return false;
        int offset = y * row + x * pixel;
        if (offset < 0 || offset + 2 >= b.limit()) return false;
        int r = b.get(offset) & 255, g = b.get(offset + 1) & 255, blue = b.get(offset + 2) & 255;
        return matchChannel(r, (color >> 16) & 255)
            && matchChannel(g, (color >> 8) & 255) && matchChannel(blue, color & 255);
    }

    private static boolean matchChannel(int actual, int expected) {
        return expected == 0 ? actual < 110 : actual > 145;
    }
}
