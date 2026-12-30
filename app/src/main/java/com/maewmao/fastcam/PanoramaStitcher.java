package com.maewmao.fastcam;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Panorama stitcher implementing the core pipeline from samuelesm/Panorama-Algorithm
 * (https://github.com/samuelesm/Panorama-Algorithm) in pure Java (zero OpenCV bloat!):
 *
 *  1. Spherical projection warp with radial distortion correction (k1, k2) & cached UV LUT
 *  2. Fast corner feature extraction (Harris/gradient response) + 64-bit BRIEF-style descriptor
 *  3. Feature matching (Hamming distance + Lowe-style ratio check)
 *  4. RANSAC pairwise translation alignment + inlier least-squares refinement
 *  5. Global linear drift correction across the sweep sequence
 *  6. 4-channel float accumulator with smooth linear feather blending (blendWidth)
 *  7. Automatic inner-bounding-box crop removing black spherical borders
 *
 * Supports both Horizontal (↔) and Vertical (↕) sweeps and multi-shot PANO.
 */
public final class PanoramaStitcher {
    private boolean vertical = false;
    private final List<Bitmap> frames = new ArrayList<>();
    private final List<Bitmap> sweepKeyframes = new ArrayList<>();

    // Cached spherical warp lookup table for the active frame size
    private int cachedW = 0, cachedH = 0;
    private float cachedF = 0f;
    private int[] warpSrcIdx = null;
    private boolean[] warpValid = null;

    // Live strip preview state for SWEEP mode
    private Bitmap liveSweepPreview = null;
    private float lastSweepDelta = 0f;
    private int lastInliers = 0;

    // Parameters tuned for mobile lenses (TCL T951K ~24–26mm eq.)
    private static final float K1 = -0.10f;
    private static final float K2 = 0.12f;
    private static final int BLEND_WIDTH = 50; // matches blendwidth50 in reference repo
    private static final int MAX_SWEEP_KEYFRAMES = 28;
    private static final int RANSAC_ITERS = 180;
    private static final float INLIER_THRESH_PX = 4.0f;

    public void setVertical(boolean vertical) {
        this.vertical = vertical;
    }

    public boolean isVertical() {
        return vertical;
    }

    public void reset() {
        recycleList(frames);
        recycleList(sweepKeyframes);
        if (liveSweepPreview != null && !liveSweepPreview.isRecycled()) {
            liveSweepPreview.recycle();
        }
        liveSweepPreview = null;
        lastSweepDelta = 0f;
        lastInliers = 0;
    }

    public int getShotCount() {
        return frames.size();
    }

    public int getSweepCount() {
        return sweepKeyframes.size();
    }

    public int getLastInliers() {
        return lastInliers;
    }

    public float getSweepProgress() {
        return Math.min(1f, sweepKeyframes.size() / (float) MAX_SWEEP_KEYFRAMES);
    }

    public void addMultiShot(Bitmap src) {
        if (src == null) return;
        Bitmap scaled = downscaleMaxEdge(src, 960);
        frames.add(scaled);
    }

    /**
     * Adds a frame during continuous SWEEP mode only if it moved enough relative
     * to the previous keyframe (using fast feature/SAD shift check), avoiding
     * redundant blurry duplicates when the phone pauses.
     */
    public boolean addSweepKeyframe(Bitmap src) {
        if (src == null || sweepKeyframes.size() >= MAX_SWEEP_KEYFRAMES) return false;
        Bitmap scaled = downscaleMaxEdge(src, 640);
        if (sweepKeyframes.isEmpty()) {
            sweepKeyframes.add(scaled);
            lastSweepDelta = 0f;
            return true;
        }
        Bitmap prev = sweepKeyframes.get(sweepKeyframes.size() - 1);
        float[] shift = estimateShiftFast(prev, scaled);
        float mainMove = Math.abs(vertical ? shift[1] : shift[0]);
        float minMove = (vertical ? scaled.getHeight() : scaled.getWidth()) * 0.14f;
        if (mainMove >= minMove) {
            sweepKeyframes.add(scaled);
            lastSweepDelta = mainMove;
            return true;
        }
        scaled.recycle();
        return false;
    }

    /**
     * Legacy compatibility entry point for SWEEP timer ticks.
     */
    public void appendSweepStrip(Bitmap frame, int ignoredStripPx) {
        addSweepKeyframe(frame);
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

    public Bitmap stitchMultiShot() {
        return stitchSequence(frames);
    }

    public Bitmap getSweepResult() {
        return stitchSequence(sweepKeyframes);
    }

    /**
     * Full Panorama-Algorithm pipeline:
     * Spherical Warp -> Feature Extract -> Match -> RANSAC Align -> Drift Correct -> Feather Blend -> Crop
     */
    private Bitmap stitchSequence(List<Bitmap> inputFrames) {
        if (inputFrames == null || inputFrames.isEmpty()) return null;
        if (inputFrames.size() == 1) {
            return inputFrames.get(0).copy(Bitmap.Config.ARGB_8888, false);
        }

        // Step 1: Spherical warp every frame with cached UV LUT
        List<Bitmap> warped = new ArrayList<>(inputFrames.size());
        List<boolean[]> masks = new ArrayList<>(inputFrames.size());
        for (Bitmap src : inputFrames) {
            float focalPx = Math.max(src.getWidth(), src.getHeight()) * 0.85f;
            WarpResult wr = warpSpherical(src, focalPx, K1, K2);
            warped.add(wr.bmp);
            masks.add(wr.valid);
        }

        // Step 2 & 3 & 4: Extract features, match neighboring pairs, RANSAC translation alignment
        int n = warped.size();
        float[] cumX = new float[n];
        float[] cumY = new float[n];
        cumX[0] = 0f;
        cumY[0] = 0f;

        List<FeatureSet> feats = new ArrayList<>(n);
        for (Bitmap b : warped) {
            feats.add(extractFeatures(b));
        }

        Random rng = new Random(42L);
        for (int i = 1; i < n; i++) {
            List<Match> matches = matchFeatures(feats.get(i - 1), feats.get(i));
            float[] dt = alignPairRansac(feats.get(i - 1), feats.get(i), matches, rng);
            if (dt == null) {
                // Fallback to fast SAD translation estimate if texture is low (e.g. blank wall/sky)
                dt = estimateShiftFast(warped.get(i - 1), warped.get(i));
            }
            cumX[i] = cumX[i - 1] + dt[0];
            cumY[i] = cumY[i - 1] + dt[1];
        }

        // Step 5: Global linear drift correction (keeps horizon flat across wide sweeps!)
        if (n >= 2) {
            if (vertical) {
                float totalDriftX = cumX[n - 1] - cumX[0];
                for (int i = 0; i < n; i++) {
                    float t = i / (float) (n - 1);
                    cumX[i] -= totalDriftX * t;
                }
            } else {
                float totalDriftY = cumY[n - 1] - cumY[0];
                for (int i = 0; i < n; i++) {
                    float t = i / (float) (n - 1);
                    cumY[i] -= totalDriftY * t;
                }
            }
        }

        // Step 6: Compute accumulator bounding box
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            int w = warped.get(i).getWidth();
            int h = warped.get(i).getHeight();
            if (cumX[i] < minX) minX = cumX[i];
            if (cumY[i] < minY) minY = cumY[i];
            if (cumX[i] + w > maxX) maxX = cumX[i] + w;
            if (cumY[i] + h > maxY) maxY = cumY[i] + h;
        }

        int outW = Math.max(16, Math.round(maxX - minX));
        int outH = Math.max(16, Math.round(maxY - minY));
        // Cap canvas dimensions to prevent OOM on ultra-long sweeps
        float outScale = 1f;
        int maxCanvas = 4800;
        if (Math.max(outW, outH) > maxCanvas) {
            outScale = maxCanvas / (float) Math.max(outW, outH);
            outW = Math.max(16, Math.round(outW * outScale));
            outH = Math.max(16, Math.round(outH * outScale));
        }

        // 4-channel float accumulator (R, G, B, W)
        int totalPx = outW * outH;
        float[] accR = new float[totalPx];
        float[] accG = new float[totalPx];
        float[] accB = new float[totalPx];
        float[] accW = new float[totalPx];

        for (int i = 0; i < n; i++) {
            Bitmap b = warped.get(i);
            boolean[] valid = masks.get(i);
            int bw = b.getWidth();
            int bh = b.getHeight();
            int[] px = new int[bw * bh];
            b.getPixels(px, 0, bw, 0, 0, bw, bh);

            int ox = Math.round((cumX[i] - minX) * outScale);
            int oy = Math.round((cumY[i] - minY) * outScale);

            int blend = Math.max(12, Math.min(BLEND_WIDTH, Math.min(bw, bh) / 4));
            for (int y = 0; y < bh; y++) {
                int dstY = oy + Math.round(y * outScale);
                if (dstY < 0 || dstY >= outH) continue;
                float wy = edgeWeight(y, bh, blend);
                int row = y * bw;
                int dstRow = dstY * outW;
                for (int x = 0; x < bw; x++) {
                    int idx = row + x;
                    if (!valid[idx]) continue;
                    int dstX = ox + Math.round(x * outScale);
                    if (dstX < 0 || dstX >= outW) continue;

                    float wx = edgeWeight(x, bw, blend);
                    float w = wx * wy;
                    if (w <= 0.001f) continue;

                    int p = px[idx];
                    int dstIdx = dstRow + dstX;
                    accR[dstIdx] += ((p >> 16) & 0xFF) * w;
                    accG[dstIdx] += ((p >> 8) & 0xFF) * w;
                    accB[dstIdx] += (p & 0xFF) * w;
                    accW[dstIdx] += w;
                }
            }
        }

        // Recycle warped intermediates
        recycleList(warped);

        // Normalize accumulated channels & find valid crop bounds
        int[] outPx = new int[totalPx];
        int cMinX = outW, cMinY = outH, cMaxX = 0, cMaxY = 0;
        for (int y = 0; y < outH; y++) {
            int row = y * outW;
            for (int x = 0; x < outW; x++) {
                int idx = row + x;
                float w = accW[idx];
                if (w > 0.001f) {
                    int r = clamp255(Math.round(accR[idx] / w));
                    int g = clamp255(Math.round(accG[idx] / w));
                    int b = clamp255(Math.round(accB[idx] / w));
                    outPx[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
                    if (x < cMinX) cMinX = x;
                    if (x > cMaxX) cMaxX = x;
                    if (y < cMinY) cMinY = y;
                    if (y > cMaxY) cMaxY = y;
                } else {
                    outPx[idx] = 0xFF000000;
                }
            }
        }

        Bitmap full = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        full.setPixels(outPx, 0, outW, 0, 0, outW, outH);

        // Step 7: Crop to valid region
        if (cMaxX > cMinX + 16 && cMaxY > cMinY + 16) {
            int cw = cMaxX - cMinX + 1;
            int ch = cMaxY - cMinY + 1;
            Bitmap cropped = Bitmap.createBitmap(full, cMinX, cMinY, cw, ch);
            full.recycle();
            return cropped;
        }
        return full;
    }

    /**
     * Smooth tent/linear feather weight rising from 0 -> 1 over blendWidth from each edge.
     */
    private static float edgeWeight(int pos, int len, int blendWidth) {
        int dEdge = Math.min(pos, len - 1 - pos);
        if (dEdge >= blendWidth) return 1f;
        return Math.max(0.01f, (dEdge + 1f) / blendWidth);
    }

    // =========================================================================
    // 1. Spherical Projection Warp (exact port of warp.py from reference repo)
    // =========================================================================

    private static final class WarpResult {
        final Bitmap bmp;
        final boolean[] valid;
        WarpResult(Bitmap bmp, boolean[] valid) {
            this.bmp = bmp;
            this.valid = valid;
        }
    }

    private WarpResult warpSpherical(Bitmap src, float f, float k1, float k2) {
        int w = src.getWidth();
        int h = src.getHeight();
        int n = w * h;

        // Rebuild UV lookup table only if dimensions or focal length change
        if (cachedW != w || cachedH != h || Math.abs(cachedF - f) > 0.5f || warpSrcIdx == null) {
            cachedW = w;
            cachedH = h;
            cachedF = f;
            warpSrcIdx = new int[n];
            warpValid = new boolean[n];

            float cx = 0.5f * w;
            float cy = 0.5f * h;

            for (int y = 0; y < h; y++) {
                float yf = (y - cy) / f;
                float sinYf = (float) Math.sin(yf);
                float cosYf = (float) Math.cos(yf);
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    float xf = (x - cx) / f;
                    float sinXf = (float) Math.sin(xf);
                    float cosXf = (float) Math.cos(xf);
                    float denom = cosXf * cosYf;
                    if (Math.abs(denom) < 1e-5f) {
                        warpValid[row + x] = false;
                        continue;
                    }
                    float xn = (sinXf * cosYf) / denom;
                    float yn = sinYf / denom;
                    float r2 = xn * xn + yn * yn;
                    float k = 1f + k1 * r2 + k2 * r2 * r2;
                    int sx = Math.round(cx + xn * k * f);
                    int sy = Math.round(cy + yn * k * f);
                    if (sx >= 0 && sx < w && sy >= 0 && sy < h) {
                        warpValid[row + x] = true;
                        warpSrcIdx[row + x] = sy * w + sx;
                    } else {
                        warpValid[row + x] = false;
                    }
                }
            }
        }

        int[] srcPx = new int[n];
        src.getPixels(srcPx, 0, w, 0, 0, w, h);
        int[] dstPx = new int[n];
        boolean[] validCopy = warpValid.clone();
        for (int i = 0; i < n; i++) {
            dstPx[i] = validCopy[i] ? srcPx[warpSrcIdx[i]] : 0xFF000000;
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(dstPx, 0, w, 0, 0, w, h);
        return new WarpResult(out, validCopy);
    }

    // =========================================================================
    // 2. Corner Feature Extraction + 64-bit BRIEF-style Descriptor
    // =========================================================================

    private static final class Keypoint {
        final int x, y;
        final float score;
        final long desc; // 64-bit binary descriptor (ORB/BRIEF spirit)
        Keypoint(int x, int y, float score, long desc) {
            this.x = x;
            this.y = y;
            this.score = score;
            this.desc = desc;
        }
    }

    private static final class FeatureSet {
        final List<Keypoint> kps;
        FeatureSet(List<Keypoint> kps) { this.kps = kps; }
    }

    private static final class Match {
        final int i1, i2, dist;
        Match(int i1, int i2, int dist) {
            this.i1 = i1;
            this.i2 = i2;
            this.dist = dist;
        }
    }

    // Fixed deterministic 64-pair sampling pattern inside a 17x17 patch (radius 8)
    private static final int[] BRIEF_DX1 = new int[64];
    private static final int[] BRIEF_DY1 = new int[64];
    private static final int[] BRIEF_DX2 = new int[64];
    private static final int[] BRIEF_DY2 = new int[64];
    static {
        Random r = new Random(1337L);
        for (int i = 0; i < 64; i++) {
            BRIEF_DX1[i] = r.nextInt(15) - 7;
            BRIEF_DY1[i] = r.nextInt(15) - 7;
            BRIEF_DX2[i] = r.nextInt(15) - 7;
            BRIEF_DY2[i] = r.nextInt(15) - 7;
        }
    }

    private static FeatureSet extractFeatures(Bitmap bmp) {
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        int[] gray = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            gray[i] = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 150 + (p & 0xFF) * 29) >> 8;
        }

        // Grid-based non-maximum suppression keeps features evenly spread across the frame
        List<Keypoint> candidates = new ArrayList<>();
        int border = 10;
        int step = 4;
        for (int y = border; y < h - border; y += step) {
            int row = y * w;
            for (int x = border; x < w - border; x += step) {
                int gx = gray[row + x + 1] - gray[row + x - 1];
                int gy = gray[row + w + x] - gray[row - w + x];
                int gxx = gx * gx;
                int gyy = gy * gy;
                int gxy = gx * gy;
                // Lightweight corner response score
                float resp = (gxx + gyy) - Math.abs(gxy) * 0.4f;
                if (resp > 1200f) {
                    long desc = computeBrief(gray, w, x, y);
                    candidates.add(new Keypoint(x, y, resp, desc));
                }
            }
        }
        Collections.sort(candidates, Comparator.comparingDouble((Keypoint k) -> k.score).reversed());

        // Keep top 120 well-spaced keypoints
        List<Keypoint> selected = new ArrayList<>(120);
        for (Keypoint kp : candidates) {
            boolean tooClose = false;
            for (Keypoint ex : selected) {
                int dx = kp.x - ex.x;
                int dy = kp.y - ex.y;
                if (dx * dx + dy * dy < 144) { // min 12px spacing
                    tooClose = true;
                    break;
                }
            }
            if (!tooClose) {
                selected.add(kp);
                if (selected.size() >= 120) break;
            }
        }
        return new FeatureSet(selected);
    }

    private static long computeBrief(int[] gray, int w, int x, int y) {
        long bits = 0L;
        for (int i = 0; i < 64; i++) {
            int v1 = gray[(y + BRIEF_DY1[i]) * w + (x + BRIEF_DX1[i])];
            int v2 = gray[(y + BRIEF_DY2[i]) * w + (x + BRIEF_DX2[i])];
            if (v1 < v2) bits |= (1L << i);
        }
        return bits;
    }

    // =========================================================================
    // 3. Descriptor Matching (Hamming distance + Lowe ratio test)
    // =========================================================================

    private static List<Match> matchFeatures(FeatureSet f1, FeatureSet f2) {
        List<Match> matches = new ArrayList<>();
        for (int i = 0; i < f1.kps.size(); i++) {
            long d1 = f1.kps.get(i).desc;
            int bestDist = Integer.MAX_VALUE;
            int secondDist = Integer.MAX_VALUE;
            int bestIdx = -1;
            for (int j = 0; j < f2.kps.size(); j++) {
                int dist = Long.bitCount(d1 ^ f2.kps.get(j).desc);
                if (dist < bestDist) {
                    secondDist = bestDist;
                    bestDist = dist;
                    bestIdx = j;
                } else if (dist < secondDist) {
                    secondDist = dist;
                }
            }
            if (bestIdx >= 0 && bestDist <= 18 && bestDist < secondDist * 0.80f) {
                matches.add(new Match(i, bestIdx, bestDist));
            }
        }
        return matches;
    }

    // =========================================================================
    // 4. RANSAC Translation Alignment + Inlier Least-Squares Fit
    // =========================================================================

    private float[] alignPairRansac(FeatureSet f1, FeatureSet f2, List<Match> matches, Random rng) {
        if (matches.size() < 4) return null;
        int bestInliers = 0;
        float bestDx = 0f, bestDy = 0f;
        float threshSq = INLIER_THRESH_PX * INLIER_THRESH_PX;

        for (int iter = 0; iter < RANSAC_ITERS; iter++) {
            Match m = matches.get(rng.nextInt(matches.size()));
            Keypoint k1 = f1.kps.get(m.i1);
            Keypoint k2 = f2.kps.get(m.i2);
            float dx = k1.x - k2.x;
            float dy = k1.y - k2.y;

            int inliers = 0;
            for (Match c : matches) {
                Keypoint a = f1.kps.get(c.i1);
                Keypoint b = f2.kps.get(c.i2);
                float ex = (b.x + dx) - a.x;
                float ey = (b.y + dy) - a.y;
                if (ex * ex + ey * ey <= threshSq) inliers++;
            }
            if (inliers > bestInliers) {
                bestInliers = inliers;
                bestDx = dx;
                bestDy = dy;
            }
        }

        if (bestInliers < 3) return null;

        // Least-squares refinement (mean over all consensus inliers)
        double sumDx = 0, sumDy = 0;
        int cnt = 0;
        for (Match c : matches) {
            Keypoint a = f1.kps.get(c.i1);
            Keypoint b = f2.kps.get(c.i2);
            float ex = (b.x + bestDx) - a.x;
            float ey = (b.y + bestDy) - a.y;
            if (ex * ex + ey * ey <= threshSq) {
                sumDx += (a.x - b.x);
                sumDy += (a.y - b.y);
                cnt++;
            }
        }
        lastInliers = cnt;
        return new float[]{(float) (sumDx / cnt), (float) (sumDy / cnt)};
    }

    // Fast fallback SAD shift estimator (used for low-texture walls/skies & live sweep gating)
    private float[] estimateShiftFast(Bitmap prev, Bitmap curr) {
        int w = Math.min(prev.getWidth(), curr.getWidth());
        int h = Math.min(prev.getHeight(), curr.getHeight());
        if (vertical) {
            int minOv = Math.max(20, Math.round(h * 0.25f));
            int maxOv = Math.max(minOv + 8, Math.round(h * 0.85f));
            int bestOv = Math.round(h * 0.6f);
            int bestDx = 0;
            long bestErr = Long.MAX_VALUE;
            int stepY = Math.max(8, (maxOv - minOv) / 14);
            for (int ov = minOv; ov <= maxOv; ov += stepY) {
                for (int dx = -16; dx <= 16; dx += 8) {
                    long err = sampleSadV(prev, curr, w, h, ov, dx);
                    if (err < bestErr) {
                        bestErr = err;
                        bestOv = ov;
                        bestDx = dx;
                    }
                }
            }
            return new float[]{bestDx, h - bestOv};
        } else {
            int minOv = Math.max(20, Math.round(w * 0.25f));
            int maxOv = Math.max(minOv + 8, Math.round(w * 0.85f));
            int bestOv = Math.round(w * 0.6f);
            int bestDy = 0;
            long bestErr = Long.MAX_VALUE;
            int stepX = Math.max(8, (maxOv - minOv) / 14);
            for (int ov = minOv; ov <= maxOv; ov += stepX) {
                for (int dy = -16; dy <= 16; dy += 8) {
                    long err = sampleSadH(prev, curr, w, h, ov, dy);
                    if (err < bestErr) {
                        bestErr = err;
                        bestOv = ov;
                        bestDy = dy;
                    }
                }
            }
            return new float[]{w - bestOv, bestDy};
        }
    }

    private static long sampleSadH(Bitmap a, Bitmap b, int w, int h, int ov, int dy) {
        long err = 0;
        int cnt = 0;
        int y0 = Math.max(0, -dy) + h / 6;
        int y1 = Math.min(h, h - dy) - h / 6;
        int xs = Math.max(4, ov / 8);
        int ys = Math.max(8, (y1 - y0) / 10);
        for (int y = y0; y < y1; y += ys) {
            for (int x = 0; x < ov; x += xs) {
                int p1 = a.getPixel(w - ov + x, y);
                int p2 = b.getPixel(x, y + dy);
                err += Math.abs(((p1 >> 16) & 0xFF) - ((p2 >> 16) & 0xFF))
                        + Math.abs(((p1 >> 8) & 0xFF) - ((p2 >> 8) & 0xFF))
                        + Math.abs((p1 & 0xFF) - (p2 & 0xFF));
                cnt++;
            }
        }
        return cnt > 0 ? err / cnt : Long.MAX_VALUE;
    }

    private static long sampleSadV(Bitmap a, Bitmap b, int w, int h, int ov, int dx) {
        long err = 0;
        int cnt = 0;
        int x0 = Math.max(0, -dx) + w / 6;
        int x1 = Math.min(w, w - dx) - w / 6;
        int ys = Math.max(4, ov / 8);
        int xs = Math.max(8, (x1 - x0) / 10);
        for (int y = 0; y < ov; y += ys) {
            for (int x = x0; x < x1; x += xs) {
                int p1 = a.getPixel(x, h - ov + y);
                int p2 = b.getPixel(x + dx, y);
                err += Math.abs(((p1 >> 16) & 0xFF) - ((p2 >> 16) & 0xFF))
                        + Math.abs(((p1 >> 8) & 0xFF) - ((p2 >> 8) & 0xFF))
                        + Math.abs((p1 & 0xFF) - (p2 & 0xFF));
                cnt++;
            }
        }
        return cnt > 0 ? err / cnt : Long.MAX_VALUE;
    }

    private static Bitmap downscaleMaxEdge(Bitmap src, int maxEdge) {
        int w = src.getWidth();
        int h = src.getHeight();
        int max = Math.max(w, h);
        if (max <= maxEdge) return src.copy(Bitmap.Config.ARGB_8888, false);
        float s = maxEdge / (float) max;
        return Bitmap.createScaledBitmap(src, Math.max(16, Math.round(w * s)), Math.max(16, Math.round(h * s)), true);
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static void recycleList(List<Bitmap> list) {
        for (Bitmap b : list) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        list.clear();
    }
}
