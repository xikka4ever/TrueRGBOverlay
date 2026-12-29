package com.truergb.overlay;

/** Android ColorMatrix uses 8-bit channel offsets (0..255). Alpha is unchanged. */
final class RgbFilter {
    private RgbFilter() {}
    static final float[] MATRIX = {
        -1, 0, 0, 0, 255,
         0,-1, 0, 0, 255,
         0, 0,-1, 0, 255,
         0, 0, 0, 1,   0
    };
}
