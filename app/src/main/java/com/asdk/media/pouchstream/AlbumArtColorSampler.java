package com.asdk.media.pouchstream;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * Extracts a deep, muted ambient background color from album artwork without extra dependencies.
 */
final class AlbumArtColorSampler {

    static final int DEFAULT_DARK = 0xFF121212;

    private AlbumArtColorSampler() {
    }

    static int sampleDarkBackground(Bitmap source) {
        if (source == null || source.isRecycled()) {
            return DEFAULT_DARK;
        }
        Bitmap tiny = Bitmap.createScaledBitmap(source, 8, 8, true);
        long rSum = 0L;
        long gSum = 0L;
        long bSum = 0L;
        int count = 0;
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int pixel = tiny.getPixel(x, y);
                rSum += Color.red(pixel);
                gSum += Color.green(pixel);
                bSum += Color.blue(pixel);
                count++;
            }
        }
        if (tiny != source) {
            tiny.recycle();
        }
        if (count == 0) {
            return DEFAULT_DARK;
        }
        int avgColor = Color.rgb((int) (rSum / count), (int) (gSum / count), (int) (bSum / count));
        float[] hsv = new float[3];
        Color.colorToHSV(avgColor, hsv);
        hsv[1] = Math.min(0.65f, Math.max(0.25f, hsv[1]));
        hsv[2] = 0.16f;
        return Color.HSVToColor(hsv);
    }
}
