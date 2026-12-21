package com.cookinventions.zetaframe;

import android.graphics.Bitmap;

/** Android-side wrapper around {@link InkCodec} for the 480x800 four-ink panel. */
public final class ImagePipeline {

    public static final int W = 480;
    public static final int H = 800;

    private ImagePipeline() {}

    private static byte[] codesFor(Bitmap src) {
        Bitmap b = (src.getWidth() == W && src.getHeight() == H) ? src : Bitmap.createScaledBitmap(src, W, H, true);
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        return InkCodec.dither(px, W, H);
    }

    /** Any bitmap -> the 96000 bytes the frame expects. */
    public static byte[] buildPacked(Bitmap src) {
        return InkCodec.pack(codesFor(src), W, H);
    }

    /** What the frame will show, as an upright bitmap. */
    public static Bitmap preview(Bitmap src) {
        return Bitmap.createBitmap(InkCodec.toArgb(codesFor(src)), W, H, Bitmap.Config.ARGB_8888);
    }
}
