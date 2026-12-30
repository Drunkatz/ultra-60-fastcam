package com.maewmao.fastcam;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;

import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight panorama stitcher supporting:
 * 1) Multi-Shot PANO (Horizontal & Vertical) with SAD overlap alignment + cosine feather blending.
 * 2) Continuous SWEEP Panorama (Horizontal & Vertical) with real-time central strip stitching.
 */
public final class PanoramaStitcher {
    private boolean vertical = false;
    private final List<Bitmap> frames = new ArrayList<>();
    private Bitmap sweepCanvas;
    private int sweepPos = 0;
    private int sweepCount = 0;

    public void setVertical(boolean vertical) {
        this.vertical = vertical;
    }

    public boolean isVertical() {
        return vertical;
    }

    public void reset() {
        for (Bitmap b : frames) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        frames.clear();
        if (sweepCanvas != null && !sweepCanvas.isRecycled()) {
            sweepCanvas.recycle();
        }
        sweepCanvas = null;
        sweepPos = 0;
        sweepCount = 0;
    }

    public int getShotCount() {
        return frames.size();
    }

    public int getSweepCount() {
        return sweepCount;
    }

    public void addMultiShot(Bitmap src) {
        if (src == null) return;
        int maxEdge = 1280;
        int w = src.getWidth();
        int h = src.getHeight();
        int max = Math.max(w, h);
        Bitmap scaled;
        if (max > maxEdge) {
            float s = maxEdge / (float) max;
            scaled = Bitmap.createScaledBitmap(src, Math.max(16, Math.round(w * s)), Math.max(16, Math.round(h * s)), true);
        } else {
            scaled = src.copy(Bitmap.Config.ARGB_8888, false);
        }
        frames.add(scaled);
    }

    public Bitmap getLastShotEdgeGhost() {
        if (frames.isEmpty()) return null;
        Bitmap last = frames.get(frames.size() - 1);
        int w = last.getWidth();
        int h = last.getHeight();
        if (vertical) {
            int stripH = Math.max(20, Math.round(h * 0.30f));
            return Bitmap.createBitmap(last, 0, h - stripH, w, stripH);
        } else {
            int stripW = Math.max(20, Math.round(w * 0.30f));
            return Bitmap.createBitmap(last, w - stripW, 0, stripW, h);
        }
    }

    /**
     * Stitches multi-shot frames using fast downsampled SAD correlation on the overlap band
     * and smooth linear/alpha feather blending across seams.
     */
    public Bitmap stitchMultiShot() {
        if (frames.isEmpty()) return null;
        if (frames.size() == 1) return frames.get(0).copy(Bitmap.Config.ARGB_8888, false);

        Bitmap acc = frames.get(0).copy(Bitmap.Config.ARGB_8888, true);
        for (int i = 1; i < frames.size(); i++) {
            Bitmap next = frames.get(i);
            Bitmap merged = vertical ? stitchPairVertical(acc, next) : stitchPairHorizontal(acc, next);
            acc.recycle();
            acc = merged;
        }
        return acc;
    }

    private Bitmap stitchPairHorizontal(Bitmap left, Bitmap right) {
        int lw = left.getWidth(), lh = left.getHeight();
        int rw = right.getWidth(), rh = right.getHeight();
        int h = Math.min(lh, rh);
        if (rh != h) right = Bitmap.createScaledBitmap(right, Math.round(rw * (h / (float) rh)), h, true);
        rw = right.getWidth();

        // Estimate horizontal overlap in [15%..45%] of right width using fast SAD search
        int minOv = Math.max(24, Math.round(rw * 0.14f));
        int maxOv = Math.min(Math.min(lw - 24, rw - 24), Math.round(rw * 0.45f));
        int bestOv = Math.round(rw * 0.25f);
        int bestDy = 0;

        if (maxOv > minOv) {
            long bestErr = Long.MAX_VALUE;
            int stepX = Math.max(8, (maxOv - minOv) / 14);
            for (int ov = minOv; ov <= maxOv; ov += stepX) {
                for (int dy = -16; dy <= 16; dy += 8) {
                    long err = sampleErrorH(left, right, lw, h, ov, dy);
                    if (err < bestErr) {
                        bestErr = err;
                        bestOv = ov;
                        bestDy = dy;
                    }
                }
            }
        }

        int outW = lw + rw - bestOv;
        // Clamp runaway canvas widths for safety
        if (outW > 6400) outW = 6400;
        Bitmap out = Bitmap.createBitmap(outW, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawBitmap(left, 0, 0, null);

        // Feather-blend right frame onto overlap region
        int rx = lw - bestOv;
        Bitmap feathered = featherLeftEdge(right, bestOv);
        c.drawBitmap(feathered, rx, bestDy, null);
        feathered.recycle();
        return out;
    }

    private Bitmap stitchPairVertical(Bitmap top, Bitmap bottom) {
        int tw = top.getWidth(), th = top.getHeight();
        int bw = bottom.getWidth(), bh = bottom.getHeight();
        int w = Math.min(tw, bw);
        if (bw != w) bottom = Bitmap.createScaledBitmap(bottom, w, Math.round(bh * (w / (float) bw)), true);
        bh = bottom.getHeight();

        int minOv = Math.max(24, Math.round(bh * 0.14f));
        int maxOv = Math.min(Math.min(th - 24, bh - 24), Math.round(bh * 0.45f));
        int bestOv = Math.round(bh * 0.25f);
        int bestDx = 0;

        if (maxOv > minOv) {
            long bestErr = Long.MAX_VALUE;
            int stepY = Math.max(8, (maxOv - minOv) / 14);
            for (int ov = minOv; ov <= maxOv; ov += stepY) {
                for (int dx = -16; dx <= 16; dx += 8) {
                    long err = sampleErrorV(top, bottom, w, th, ov, dx);
                    if (err < bestErr) {
                        bestErr = err;
                        bestOv = ov;
                        bestDx = dx;
                    }
                }
            }
        }

        int outH = th + bh - bestOv;
        if (outH > 6400) outH = 6400;
        Bitmap out = Bitmap.createBitmap(w, outH, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawBitmap(top, 0, 0, null);

        int by = th - bestOv;
        Bitmap feathered = featherTopEdge(bottom, bestOv);
        c.drawBitmap(feathered, bestDx, by, null);
        feathered.recycle();
        return out;
    }

    private static long sampleErrorH(Bitmap left, Bitmap right, int lw, int h, int ov, int dy) {
        long err = 0;
        int samples = 0;
        int yStart = Math.max(0, Math.max(0, -dy) + h / 8);
        int yEnd = Math.min(h, Math.min(h, h - dy) - h / 8);
        int xStep = Math.max(4, ov / 10);
        int yStep = Math.max(8, (yEnd - yStart) / 12);
        for (int y = yStart; y < yEnd; y += yStep) {
            for (int x = 0; x < ov; x += xStep) {
                int p1 = left.getPixel(lw - ov + x, y);
                int p2 = right.getPixel(x, y + dy);
                err += colorDiff(p1, p2);
                samples++;
            }
        }
        return samples > 0 ? err / samples : Long.MAX_VALUE;
    }

    private static long sampleErrorV(Bitmap top, Bitmap bottom, int w, int th, int ov, int dx) {
        long err = 0;
        int samples = 0;
        int xStart = Math.max(0, Math.max(0, -dx) + w / 8);
        int xEnd = Math.min(w, Math.min(w, w - dx) - w / 8);
        int yStep = Math.max(4, ov / 10);
        int xStep = Math.max(8, (xEnd - xStart) / 12);
        for (int y = 0; y < ov; y += yStep) {
            for (int x = xStart; x < xEnd; x += xStep) {
                int p1 = top.getPixel(x, th - ov + y);
                int p2 = bottom.getPixel(x + dx, y);
                err += colorDiff(p1, p2);
                samples++;
            }
        }
        return samples > 0 ? err / samples : Long.MAX_VALUE;
    }

    private static int colorDiff(int a, int b) {
        return Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF))
                + Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF))
                + Math.abs((a & 0xFF) - (b & 0xFF));
    }

    private static Bitmap featherLeftEdge(Bitmap src, int ov) {
        int w = src.getWidth(), h = src.getHeight();
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(out);
        Paint p = new Paint();
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        p.setShader(new LinearGradient(0, 0, Math.max(1, ov), 0, 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, ov, h, p);
        return out;
    }

    private static Bitmap featherTopEdge(Bitmap src, int ov) {
        int w = src.getWidth(), h = src.getHeight();
        Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(out);
        Paint p = new Paint();
        p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        p.setShader(new LinearGradient(0, 0, 0, Math.max(1, ov), 0x00000000, 0xFF000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, ov, p);
        return out;
    }

    // --- Real-Time Continuous SWEEP Panorama Strip Stitcher ---

    public void appendSweepStrip(Bitmap frame, int stripThicknessPx) {
        if (frame == null) return;
        int fw = frame.getWidth();
        int fh = frame.getHeight();
        int t = Math.max(10, Math.min(vertical ? fh / 3 : fw / 3, stripThicknessPx));

        if (sweepCanvas == null) {
            if (vertical) {
                sweepCanvas = Bitmap.createBitmap(fw, 4096, Bitmap.Config.ARGB_8888);
            } else {
                sweepCanvas = Bitmap.createBitmap(4096, fh, Bitmap.Config.ARGB_8888);
            }
            sweepPos = 0;
            sweepCount = 0;
        }

        Canvas c = new Canvas(sweepCanvas);
        if (vertical) {
            int maxLen = sweepCanvas.getHeight();
            if (sweepPos + t > maxLen) return;
            int srcTop = (fh - t) / 2;
            c.drawBitmap(frame,
                    new Rect(0, srcTop, fw, srcTop + t),
                    new Rect(0, sweepPos, fw, sweepPos + t), null);
            sweepPos += t;
        } else {
            int maxLen = sweepCanvas.getWidth();
            if (sweepPos + t > maxLen) return;
            int srcLeft = (fw - t) / 2;
            c.drawBitmap(frame,
                    new Rect(srcLeft, 0, srcLeft + t, fh),
                    new Rect(sweepPos, 0, sweepPos + t, fh), null);
            sweepPos += t;
        }
        sweepCount++;
    }

    public Bitmap getSweepResult() {
        if (sweepCanvas == null || sweepPos < 20) return null;
        if (vertical) {
            return Bitmap.createBitmap(sweepCanvas, 0, 0, sweepCanvas.getWidth(), sweepPos);
        } else {
            return Bitmap.createBitmap(sweepCanvas, 0, 0, sweepPos, sweepCanvas.getHeight());
        }
    }

    public float getSweepProgress() {
        return Math.min(1f, sweepPos / 4096f);
    }
}
