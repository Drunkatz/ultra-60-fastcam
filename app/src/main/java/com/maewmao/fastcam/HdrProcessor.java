package com.maewmao.fastcam;

import android.graphics.Bitmap;

import java.util.List;

/**
 * Fast LUT-based multi-frame processor tailored for TCL T951K (MT6878 / Cortex-A78).
 * - HDR Fusion: blends 3 EV-bracketed frames (-EV, 0, +EV) using precomputed well-exposedness LUT.
 * - Night Stack: averages 3-4 rapid frames (OIS ON) with optional shadow-lift LUT to suppress noise.
 */
public final class HdrProcessor {
    private static final float[] WELL_EXPOSED_LUT = new float[256];
    private static final int[] SHADOW_LIFT_LUT = new int[256];
    private static final int[] SOFT_S_LUT = new int[256];

    static {
        // Gaussian well-exposedness weight centered at mid-tone (128), sigma ~64
        for (int i = 0; i < 256; i++) {
            double d = (i - 128.0) / 68.0;
            WELL_EXPOSED_LUT[i] = (float) (Math.exp(-0.5 * d * d) + 0.04);

            // Gentle shadow lift for Night mode (gamma ~0.82)
            double x = i / 255.0;
            SHADOW_LIFT_LUT[i] = clampByte((int) Math.round(Math.pow(x, 0.82) * 255.0));

            // Mild S-curve contrast for HDR fusion output
            double s = x * x * (3.0 - 2.0 * x);
            double mixed = x * 0.72 + s * 0.28;
            SOFT_S_LUT[i] = clampByte((int) Math.round(mixed * 255.0));
        }
    }

    private HdrProcessor() {}

    private static int clampByte(int v) {
        return v < 0 ? 0 : Math.min(255, v);
    }

    /**
     * Blend 3 bracketed bitmaps (dark, mid, bright) into a single tone-balanced HDR bitmap.
     */
    public static Bitmap fuseHdr(List<Bitmap> frames, float strength) {
        if (frames == null || frames.isEmpty()) return null;
        if (frames.size() == 1) return frames.get(0);

        int count = frames.size();
        Bitmap ref = frames.get(0);
        int w = ref.getWidth();
        int h = ref.getHeight();
        int n = w * h;

        int[][] px = new int[count][n];
        for (int f = 0; f < count; f++) {
            Bitmap b = frames.get(f);
            if (b.getWidth() != w || b.getHeight() != h) {
                Bitmap scaled = Bitmap.createScaledBitmap(b, w, h, true);
                scaled.getPixels(px[f], 0, w, 0, 0, w, h);
                scaled.recycle();
            } else {
                b.getPixels(px[f], 0, w, 0, 0, w, h);
            }
        }

        int[] out = new int[n];
        float s = Math.max(0f, Math.min(1f, strength));
        float invS = 1f - s;
        int midIdx = count / 2;

        for (int i = 0; i < n; i++) {
            float wr = 0f, wg = 0f, wb = 0f, wSum = 0f;
            for (int f = 0; f < count; f++) {
                int c = px[f][i];
                int r = (c >> 16) & 0xFF;
                int g = (c >> 8) & 0xFF;
                int b = c & 0xFF;
                int luma = (r * 77 + g * 150 + b * 29) >> 8;
                float wt = WELL_EXPOSED_LUT[luma];
                // Slight bonus for mid frame to reduce ghosting on moving edges
                if (f == midIdx) wt *= 1.15f;
                wr += r * wt;
                wg += g * wt;
                wb += b * wt;
                wSum += wt;
            }
            float invW = 1f / wSum;
            int fr = clampByte(Math.round(wr * invW));
            int fg = clampByte(Math.round(wg * invW));
            int fb = clampByte(Math.round(wb * invW));

            // Apply mild S-curve contrast and blend with mid frame by strength
            int mc = px[midIdx][i];
            int mr = (mc >> 16) & 0xFF;
            int mg = (mc >> 8) & 0xFF;
            int mb = mc & 0xFF;

            int or = clampByte(Math.round(SOFT_S_LUT[fr] * s + mr * invS));
            int og = clampByte(Math.round(SOFT_S_LUT[fg] * s + mg * invS));
            int ob = clampByte(Math.round(SOFT_S_LUT[fb] * s + mb * invS));
            out[i] = 0xFF000000 | (or << 16) | (og << 8) | ob;
        }

        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        result.setPixels(out, 0, w, 0, 0, w, h);
        return result;
    }

    /**
     * Average 2-4 rapid frames for low-light noise reduction with optional shadow lift.
     */
    public static Bitmap stackNight(List<Bitmap> frames, boolean applyShadowLift) {
        if (frames == null || frames.isEmpty()) return null;
        if (frames.size() == 1) return frames.get(0);

        int count = frames.size();
        Bitmap ref = frames.get(0);
        int w = ref.getWidth();
        int h = ref.getHeight();
        int n = w * h;

        int[] sumR = new int[n];
        int[] sumG = new int[n];
        int[] sumB = new int[n];
        int[] tmp = new int[n];

        for (int f = 0; f < count; f++) {
            Bitmap b = frames.get(f);
            if (b.getWidth() != w || b.getHeight() != h) {
                Bitmap scaled = Bitmap.createScaledBitmap(b, w, h, true);
                scaled.getPixels(tmp, 0, w, 0, 0, w, h);
                scaled.recycle();
            } else {
                b.getPixels(tmp, 0, w, 0, 0, w, h);
            }
            for (int i = 0; i < n; i++) {
                int c = tmp[i];
                sumR[i] += (c >> 16) & 0xFF;
                sumG[i] += (c >> 8) & 0xFF;
                sumB[i] += c & 0xFF;
            }
        }

        for (int i = 0; i < n; i++) {
            int r = sumR[i] / count;
            int g = sumG[i] / count;
            int b = sumB[i] / count;
            if (applyShadowLift) {
                r = SHADOW_LIFT_LUT[r];
                g = SHADOW_LIFT_LUT[g];
                b = SHADOW_LIFT_LUT[b];
            }
            tmp[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        result.setPixels(tmp, 0, w, 0, 0, w, h);
        return result;
    }
}
