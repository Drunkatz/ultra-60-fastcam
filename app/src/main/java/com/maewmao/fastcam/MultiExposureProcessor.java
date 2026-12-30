package com.maewmao.fastcam;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;

/**
 * Multi-Exposure (Double/Multiple Exposure) blender with 4 classic film blend modes.
 */
public final class MultiExposureProcessor {
    public static final int BLEND_SCREEN = 0;
    public static final int BLEND_LIGHTEN = 1;
    public static final int BLEND_AVERAGE = 2;
    public static final int BLEND_MULTIPLY = 3;

    public static final String[] BLEND_LABELS = {"SCREEN", "LIGHTEN", "AVERAGE", "MULTIPLY"};
    public static final int[] SHOT_COUNTS = {2, 3, 4, 5};

    private final List<Bitmap> shots = new ArrayList<>();
    private int blendMode = BLEND_SCREEN;

    public void setBlendMode(int mode) {
        this.blendMode = mode;
    }

    public int getBlendMode() {
        return blendMode;
    }

    public int getShotCount() {
        return shots.size();
    }

    public void addShot(Bitmap src) {
        if (src == null) return;
        shots.add(downscale(src, 2048));
    }

    public void undo() {
        if (!shots.isEmpty()) {
            Bitmap removed = shots.remove(shots.size() - 1);
            if (!removed.isRecycled()) removed.recycle();
        }
    }

    public void clear() {
        for (Bitmap b : shots) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        shots.clear();
    }

    public Bitmap buildComposite() {
        if (shots.isEmpty()) return null;
        Bitmap base = shots.get(0);
        int w = base.getWidth();
        int h = base.getHeight();
        int n = w * h;

        if (shots.size() == 1) {
            return base.copy(Bitmap.Config.ARGB_8888, false);
        }

        int[] out = new int[n];
        base.getPixels(out, 0, w, 0, 0, w, h);

        int[] next = new int[n];
        int count = shots.size();

        if (blendMode == BLEND_AVERAGE) {
            int[] accR = new int[n];
            int[] accG = new int[n];
            int[] accB = new int[n];
            for (int s = 0; s < count; s++) {
                Bitmap b = shots.get(s);
                Bitmap aligned = (b.getWidth() == w && b.getHeight() == h)
                        ? b : Bitmap.createScaledBitmap(b, w, h, true);
                aligned.getPixels(next, 0, w, 0, 0, w, h);
                if (aligned != b) aligned.recycle();
                for (int i = 0; i < n; i++) {
                    int p = next[i];
                    accR[i] += (p >> 16) & 0xFF;
                    accG[i] += (p >> 8) & 0xFF;
                    accB[i] += p & 0xFF;
                }
            }
            for (int i = 0; i < n; i++) {
                out[i] = 0xFF000000 | ((accR[i] / count) << 16) | ((accG[i] / count) << 8) | (accB[i] / count);
            }
        } else {
            for (int s = 1; s < count; s++) {
                Bitmap b = shots.get(s);
                Bitmap aligned = (b.getWidth() == w && b.getHeight() == h)
                        ? b : Bitmap.createScaledBitmap(b, w, h, true);
                aligned.getPixels(next, 0, w, 0, 0, w, h);
                if (aligned != b) aligned.recycle();

                for (int i = 0; i < n; i++) {
                    int a = out[i];
                    int p = next[i];
                    int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
                    int br = (p >> 16) & 0xFF, bg = (p >> 8) & 0xFF, bb = p & 0xFF;
                    int r, g, bl;
                    if (blendMode == BLEND_LIGHTEN) {
                        r = Math.max(ar, br);
                        g = Math.max(ag, bg);
                        bl = Math.max(ab, bb);
                    } else if (blendMode == BLEND_MULTIPLY) {
                        r = (ar * br) / 255;
                        g = (ag * bg) / 255;
                        bl = (ab * bb) / 255;
                    } else { // SCREEN (classic film double exposure)
                        r = 255 - (((255 - ar) * (255 - br)) / 255);
                        g = 255 - (((255 - ag) * (255 - bg)) / 255);
                        bl = 255 - (((255 - ab) * (255 - bb)) / 255);
                    }
                    out[i] = 0xFF000000 | (r << 16) | (g << 8) | bl;
                }
            }
        }

        Bitmap result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        result.setPixels(out, 0, w, 0, 0, w, h);
        return result;
    }

    private static Bitmap downscale(Bitmap src, int maxEdge) {
        int w = src.getWidth();
        int h = src.getHeight();
        int max = Math.max(w, h);
        if (max <= maxEdge) return src.copy(Bitmap.Config.ARGB_8888, false);
        float s = maxEdge / (float) max;
        return Bitmap.createScaledBitmap(src, Math.max(16, Math.round(w * s)), Math.max(16, Math.round(h * s)), true);
    }
}
