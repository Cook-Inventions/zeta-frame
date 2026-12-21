package com.cookinventions.zetaframe;

/**
 * Turns a picture into the bytes a 4-ink e-paper panel expects. Pure Java, no Android
 * classes, so it can be unit-tested on a desktop JVM.
 *
 * Ink codes on the wire: 0 = black, 1 = white, 2 = yellow, 3 = red.
 * Packing: the panel is mounted upside-down relative to the picture, so the image is
 * rotated 180 degrees, then sent column by column, four pixels per byte, first pixel
 * in the two highest bits.
 */
public final class InkCodec {

    public static final int BLACK = 0, WHITE = 1, YELLOW = 2, RED = 3;

    /** RGB of each ink code, indexed by code. */
    private static final int[][] INK_RGB = { { 0, 0, 0 }, { 255, 255, 255 }, { 255, 255, 0 }, { 255, 0, 0 } };

    /** Pre-dither tone tuning. 1.0 = leave the picture as it is. */
    public static final float SATURATION = 1.6f, CONTRAST = 1.35f;

    private InkCodec() {}

    /**
     * Floyd-Steinberg error diffusion to the four inks, scanning rows in alternating
     * directions (serpentine) to avoid diagonal streaks.
     *
     * @param argb row-major pixels, length w*h
     * @return one ink code per pixel, row-major, same orientation as the input
     */
    public static byte[] dither(int[] argb, int w, int h) {
        byte[] codes = new byte[w * h];
        // error carried into the current row and the next one, 3 channels per pixel
        float[] cur = new float[(w + 2) * 3], next = new float[(w + 2) * 3];
        for (int y = 0; y < h; y++) {
            boolean ltr = (y & 1) == 0;
            int dir = ltr ? 1 : -1;
            for (int i = 0; i < w; i++) {
                int x = ltr ? i : w - 1 - i;
                int p = argb[y * w + x];
                int e = (x + 1) * 3;
                // punch the picture up first: four inks cannot show subtle tones, so a flat
                // conversion looks washed out on the panel
                float pr = (p >> 16) & 0xFF, pg = (p >> 8) & 0xFF, pb = p & 0xFF;
                float lum = 0.299f * pr + 0.587f * pg + 0.114f * pb;
                pr = (lum + (pr - lum) * SATURATION - 128f) * CONTRAST + 128f;
                pg = (lum + (pg - lum) * SATURATION - 128f) * CONTRAST + 128f;
                pb = (lum + (pb - lum) * SATURATION - 128f) * CONTRAST + 128f;
                float r = clamp(clamp(pr) + cur[e]);
                float g = clamp(clamp(pg) + cur[e + 1]);
                float b = clamp(clamp(pb) + cur[e + 2]);
                int best;
                float er, eg, eb;
                int sr = (p >> 16) & 0xFF, sg = (p >> 8) & 0xFF, sb = p & 0xFF;
                if (sr == sg && sg == sb) {
                    // A neutral (grey) source pixel is rendered with black and white only, and passes
                    // on a grey error, so greyscale pictures never pick up red or yellow speckle.
                    float l = 0.299f * r + 0.587f * g + 0.114f * b;
                    best = l < 128f ? BLACK : WHITE;
                    er = eg = eb = l - (best == BLACK ? 0f : 255f);
                } else {
                    best = 0;
                    float bestD = Float.MAX_VALUE;
                    for (int c = 0; c < 4; c++) {
                        float dr = r - INK_RGB[c][0], dg = g - INK_RGB[c][1], db = b - INK_RGB[c][2];
                        float d = dr * dr + dg * dg + db * db;
                        if (d < bestD) { bestD = d; best = c; }
                    }
                    er = r - INK_RGB[best][0]; eg = g - INK_RGB[best][1]; eb = b - INK_RGB[best][2];
                }
                codes[y * w + x] = (byte) best;
                spread(cur, e + dir * 3, er, eg, eb, 7f / 16f);
                spread(next, e - dir * 3, er, eg, eb, 3f / 16f);
                spread(next, e, er, eg, eb, 5f / 16f);
                spread(next, e + dir * 3, er, eg, eb, 1f / 16f);
            }
            float[] t = cur; cur = next; next = t;
            java.util.Arrays.fill(next, 0f);
        }
        return codes;
    }

    private static void spread(float[] buf, int at, float er, float eg, float eb, float k) {
        buf[at] += er * k; buf[at + 1] += eg * k; buf[at + 2] += eb * k;
    }
    private static float clamp(float v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    /** Pack ink codes (row-major, upright) into the panel's byte order. Height must be a multiple of 4. */
    public static byte[] pack(byte[] codes, int w, int h) {
        byte[] out = new byte[w * h / 4];
        int o = 0;
        for (int col = 0; col < w; col++) {
            int sx = w - 1 - col;                       // 180-degree rotation
            for (int row = 0; row < h; row += 4) {
                int b = 0;
                for (int j = 0; j < 4; j++) {
                    int sy = h - 1 - (row + j);
                    b = (b << 2) | (codes[sy * w + sx] & 3);
                }
                out[o++] = (byte) b;
            }
        }
        return out;
    }

    /** Ink codes back to displayable ARGB pixels (for the on-screen preview). */
    public static int[] toArgb(byte[] codes) {
        int[] px = new int[codes.length];
        for (int i = 0; i < codes.length; i++) {
            int[] c = INK_RGB[codes[i] & 3];
            px[i] = 0xFF000000 | (c[0] << 16) | (c[1] << 8) | c[2];
        }
        return px;
    }
}
