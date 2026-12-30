package com.maewmao.fastcam;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java sensor-driven Equirectangular Panorama & 360° Photosphere engine
 * modeled after https://github.com/theclumsypirate/photosphere-android:
 *
 *  - CameraBasis built directly from Sensor.TYPE_ROTATION_VECTOR matrix (no gimbal lock)
 *  - PivotModel lever-arm parallax correction (0.35m arm / 10m nominal scene)
 *  - Auto-detection of single-direction Horizontal / Vertical sweep from initial pan
 *  - Full 360° equirectangular spherical capture & angular-distance frame gating
 *  - Horizontal band-by-band float accumulator with smooth radial/edge feathering
 *
 * Zero OpenCV dependency — keeps Ultra 60 Fastcam lightweight (~13 MB).
 */
public final class PhotosphereEngine {
    public static final int SUBMODE_AUTO_SWEEP = 0; // auto-locks H or V from initial pan
    public static final int SUBMODE_SPHERE_360 = 1; // full 360° equirectangular sphere

    public static final int DIR_UNDECIDED = 0;
    public static final int DIR_HORIZONTAL = 1;
    public static final int DIR_VERTICAL = 2;

    // PivotModel defaults from photosphere-android
    private static final double LEVER_ARM_RATIO = 0.35 / 10.0;

    // Typical mobile rear camera FOV (~66° H x ~51° V in 4:3 portrait/landscape at 1x)
    private static final double BASE_HFOV_DEG = 64.0;
    private static final double BASE_VFOV_DEG = 50.0;

    private int subMode = SUBMODE_AUTO_SWEEP;
    private int detectedDir = DIR_UNDECIDED;

    // Starting pose for auto-direction detection
    private boolean hasStartPose = false;
    private double startYawDeg = 0.0;
    private double startElevDeg = 0.0;

    private double zoomRatio = 1.0;

    public static final class PoseFrame {
        public final Bitmap bitmap;
        // Orthonormal camera basis vectors in world frame (X east, Y north, Z up)
        public final double fx, fy, fz; // forward (optical axis)
        public final double rx, ry, rz; // right
        public final double ux, uy, uz; // up
        public final double yawDeg;
        public final double elevDeg;
        public final int width, height;
        public final int[] pixels;

        PoseFrame(Bitmap bmp, double[] basis, double yawDeg, double elevDeg) {
            this.bitmap = bmp;
            this.rx = basis[0]; this.ry = basis[1]; this.rz = basis[2];
            this.ux = basis[3]; this.uy = basis[4]; this.uz = basis[5];
            this.fx = basis[6]; this.fy = basis[7]; this.fz = basis[8];
            this.yawDeg = yawDeg;
            this.elevDeg = elevDeg;
            this.width = bmp.getWidth();
            this.height = bmp.getHeight();
            this.pixels = null;
        }
    }

    private final List<PoseFrame> frames = new ArrayList<>();

    public void setSubMode(int mode) {
        this.subMode = mode;
    }

    public int getSubMode() {
        return subMode;
    }

    public int getDetectedDir() {
        return detectedDir;
    }

    public String getDetectedDirLabel() {
        if (subMode == SUBMODE_SPHERE_360) return "360°";
        if (detectedDir == DIR_HORIZONTAL) return "↔ HORIZ";
        if (detectedDir == DIR_VERTICAL) return "↕ VERT";
        return "AUTO";
    }

    public void setZoomRatio(double zoomRatio) {
        this.zoomRatio = Math.max(1.0, zoomRatio);
    }

    public int getFrameCount() {
        return frames.size();
    }

    public synchronized void reset() {
        for (PoseFrame pf : frames) {
            if (pf.bitmap != null && !pf.bitmap.isRecycled()) {
                pf.bitmap.recycle();
            }
        }
        frames.clear();
        hasStartPose = false;
        detectedDir = DIR_UNDECIDED;
    }

    /**
     * Converts Android SensorManager.getRotationMatrixFromVector(R, rv) (row-major 3x3)
     * into world-frame camera basis [rx, ry, rz, ux, uy, uz, fx, fy, fz] for a portrait phone
     * looking out through the back camera (-Z in device coordinates).
     */
    public static double[] basisFromRotationMatrix(float[] r) {
        // In Android device coordinates:
        //   +X = right edge of screen
        //   +Y = top edge of screen
        //   -Z = out the back camera (optical axis)
        // Columns of R transform device axes into world (East, North, Up) coordinates.
        double rx = r[0], ry = r[3], rz = r[6];
        double ux = r[1], uy = r[4], uz = r[7];
        double fx = -r[2], fy = -r[5], fz = -r[8];
        return new double[]{rx, ry, rz, ux, uy, uz, fx, fy, fz};
    }

    public static double yawDegFromBasis(double[] b) {
        // Compass bearing in degrees [-180, 180]
        return Math.toDegrees(Math.atan2(b[6], b[7]));
    }

    public static double elevDegFromBasis(double[] b) {
        // Positive above horizon [-90, 90]
        double fz = Math.max(-1.0, Math.min(1.0, b[8]));
        return Math.toDegrees(Math.asin(fz));
    }

    private static double angleDiffDeg(double a, double b) {
        double d = a - b;
        while (d > 180.0) d -= 360.0;
        while (d < -180.0) d += 360.0;
        return d;
    }

    private static double angularSepDeg(PoseFrame pf, double[] basis) {
        double dot = pf.fx * basis[6] + pf.fy * basis[7] + pf.fz * basis[8];
        dot = Math.max(-1.0, Math.min(1.0, dot));
        return Math.toDegrees(Math.acos(dot));
    }

    /**
     * Evaluates whether a new frame at the given sensor basis should be captured.
     * In AUTO_SWEEP mode, automatically locks Horizontal vs Vertical once pan >= 6°.
     */
    public synchronized boolean shouldCapture(double[] basis) {
        double yaw = yawDegFromBasis(basis);
        double elev = elevDegFromBasis(basis);

        if (!hasStartPose) {
            hasStartPose = true;
            startYawDeg = yaw;
            startElevDeg = elev;
            return true; // always grab frame 0 immediately
        }

        // Auto-detect Horizontal vs Vertical from initial pan gesture
        if (subMode == SUBMODE_AUTO_SWEEP && detectedDir == DIR_UNDECIDED) {
            double dYaw = Math.abs(angleDiffDeg(yaw, startYawDeg));
            double dElev = Math.abs(elev - startElevDeg);
            if (Math.max(dYaw, dElev) >= 6.0) {
                detectedDir = (dYaw >= dElev) ? DIR_HORIZONTAL : DIR_VERTICAL;
            }
        }

        int maxFrames = (subMode == SUBMODE_SPHERE_360) ? 34 : 18;
        if (frames.size() >= maxFrames) return false;

        // Effective spacing shrinks naturally as user zooms in
        double minStepDeg = (subMode == SUBMODE_SPHERE_360 ? 28.0 : 18.0) / Math.min(3.5, zoomRatio);

        if (subMode == SUBMODE_SPHERE_360) {
            // Accept if far enough from ALL previously captured frames on the sphere
            for (PoseFrame pf : frames) {
                if (angularSepDeg(pf, basis) < minStepDeg) {
                    return false;
                }
            }
            return true;
        } else {
            // Single-direction sweep: compare against the last frame along the locked axis
            PoseFrame last = frames.get(frames.size() - 1);
            if (detectedDir == DIR_VERTICAL) {
                return Math.abs(elev - last.elevDeg) >= minStepDeg;
            } else if (detectedDir == DIR_HORIZONTAL) {
                return Math.abs(angleDiffDeg(yaw, last.yawDeg)) >= minStepDeg;
            } else {
                return angularSepDeg(last, basis) >= minStepDeg;
            }
        }
    }

    public synchronized void addFrame(Bitmap src, double[] basis) {
        if (src == null || basis == null) return;
        int maxEdge = (subMode == SUBMODE_SPHERE_360) ? 640 : 800;
        int w = src.getWidth(), h = src.getHeight();
        int m = Math.max(w, h);
        Bitmap scaled;
        if (m > maxEdge) {
            float s = maxEdge / (float) m;
            scaled = Bitmap.createScaledBitmap(src, Math.max(16, Math.round(w * s)), Math.max(16, Math.round(h * s)), true);
        } else {
            scaled = src.copy(Bitmap.Config.ARGB_8888, false);
        }
        double yaw = yawDegFromBasis(basis);
        double elev = elevDegFromBasis(basis);
        frames.add(new PoseFrame(scaled, basis, yaw, elev));
    }

    /**
     * Approximate coverage percentage for UI feedback.
     */
    public synchronized int getProgressPercent() {
        if (frames.isEmpty()) return 0;
        if (subMode == SUBMODE_SPHERE_360) {
            return Math.min(100, Math.round(frames.size() * 100f / 26f));
        }
        if (frames.size() == 1) return 10;
        double span = 0;
        double minA = 0, maxA = 0;
        for (int i = 0; i < frames.size(); i++) {
            double val = (detectedDir == DIR_VERTICAL)
                    ? (frames.get(i).elevDeg - startElevDeg)
                    : angleDiffDeg(frames.get(i).yawDeg, startYawDeg);
            if (i == 0) { minA = val; maxA = val; }
            else {
                if (val < minA) minA = val;
                if (val > maxA) maxA = val;
            }
        }
        span = maxA - minA;
        double targetSpan = (detectedDir == DIR_VERTICAL) ? 100.0 : 180.0;
        return Math.min(100, Math.round((float) (span / targetSpan * 100.0)));
    }

    /**
     * Renders all captured frames onto an Equirectangular canvas using:
     *  - CameraBasis spherical reprojection
     *  - PivotModel lever-arm parallax adjustment
     *  - Horizontal band-by-band accumulation (low peak RAM!)
     *  - Smooth interior cosine/tent feathering across overlaps
     */
    public synchronized Bitmap renderEquirectangular() {
        if (frames.isEmpty()) return null;
        if (frames.size() == 1) {
            return frames.get(0).bitmap.copy(Bitmap.Config.ARGB_8888, false);
        }

        // Compute effective FOV (portrait frame: HFOV narrower than VFOV)
        double hFovRad = Math.toRadians(Math.min(90.0, BASE_VFOV_DEG / zoomRatio));
        double vFovRad = Math.toRadians(Math.min(110.0, BASE_HFOV_DEG / zoomRatio));
        double tanHalfH = Math.tan(hFovRad * 0.5);
        double tanHalfV = Math.tan(vFovRad * 0.5);

        // Full sphere equirectangular canvas size (2:1)
        int fullW = (subMode == SUBMODE_SPHERE_360) ? 2048 : 2400;
        int fullH = fullW / 2;

        // Pre-read frame pixel arrays once (recycled after render)
        int n = frames.size();
        int[][] allPx = new int[n][];
        for (int i = 0; i < n; i++) {
            PoseFrame pf = frames.get(i);
            int[] px = new int[pf.width * pf.height];
            pf.bitmap.getPixels(px, 0, pf.width, 0, 0, pf.width, pf.height);
            allPx[i] = px;
        }

        // Center longitude around frame 0 so single-direction sweeps never split across ±180°
        double lonCenterRad = Math.toRadians(frames.get(0).yawDeg);

        // Determine output row/col range to skip empty sky/floor in single-direction sweeps
        int outX0 = 0, outX1 = fullW;
        int outY0 = 0, outY1 = fullH;
        if (subMode == SUBMODE_AUTO_SWEEP) {
            double minLon = 1e9, maxLon = -1e9, minLat = 1e9, maxLat = -1e9;
            for (PoseFrame pf : frames) {
                double relYaw = angleDiffDeg(pf.yawDeg, frames.get(0).yawDeg);
                double padH = Math.toDegrees(hFovRad) * 0.58;
                double padV = Math.toDegrees(vFovRad) * 0.58;
                minLon = Math.min(minLon, relYaw - padH);
                maxLon = Math.max(maxLon, relYaw + padH);
                minLat = Math.min(minLat, pf.elevDeg - padV);
                maxLat = Math.max(maxLat, pf.elevDeg + padV);
            }
            minLon = Math.max(-180.0, minLon);
            maxLon = Math.min(180.0, maxLon);
            minLat = Math.max(-88.0, minLat);
            maxLat = Math.min(88.0, maxLat);

            outX0 = Math.max(0, (int) Math.floor(((minLon + 180.0) / 360.0) * fullW));
            outX1 = Math.min(fullW, (int) Math.ceil(((maxLon + 180.0) / 360.0) * fullW));
            outY0 = Math.max(0, (int) Math.floor(((90.0 - maxLat) / 180.0) * fullH));
            outY1 = Math.min(fullH, (int) Math.ceil(((90.0 - minLat) / 180.0) * fullH));
            if (outX1 - outX0 < 32 || outY1 - outY0 < 32) {
                outX0 = 0; outX1 = fullW; outY0 = 0; outY1 = fullH;
            }
        }

        int outW = outX1 - outX0;
        int outH = outY1 - outY0;
        int[] outPixels = new int[outW * outH];

        // Band-by-band accumulation (keeps peak float RAM tiny!)
        final int BAND_H = 64;
        float[] accR = new float[outW * BAND_H];
        float[] accG = new float[outW * BAND_H];
        float[] accB = new float[outW * BAND_H];
        float[] accW = new float[outW * BAND_H];

        double[] cosLon = new double[outW];
        double[] sinLon = new double[outW];
        for (int xi = 0; xi < outW; xi++) {
            int gx = outX0 + xi;
            double lon = lonCenterRad + ((gx / (double) fullW) - 0.5) * 2.0 * Math.PI;
            sinLon[xi] = Math.sin(lon);
            cosLon[xi] = Math.cos(lon);
        }

        for (int by = 0; by < outH; by += BAND_H) {
            int bh = Math.min(BAND_H, outH - by);
            int bandLen = outW * bh;
            java.util.Arrays.fill(accR, 0, bandLen, 0f);
            java.util.Arrays.fill(accG, 0, bandLen, 0f);
            java.util.Arrays.fill(accB, 0, bandLen, 0f);
            java.util.Arrays.fill(accW, 0, bandLen, 0f);

            for (int ry = 0; ry < bh; ry++) {
                int gy = outY0 + by + ry;
                double lat = (0.5 - (gy / (double) fullH)) * Math.PI;
                double cosLat = Math.cos(lat);
                double sinLat = Math.sin(lat);
                int rowOff = ry * outW;

                for (int xi = 0; xi < outW; xi++) {
                    // World unit ray (X east, Y north, Z up)
                    double dx = sinLon[xi] * cosLat;
                    double dy = cosLon[xi] * cosLat;
                    double dz = sinLat;

                    int idx = rowOff + xi;
                    for (int fi = 0; fi < n; fi++) {
                        PoseFrame pf = frames.get(fi);
                        // Dot with optical axis (forward), subtract PivotModel lever-arm ratio
                        double depth = dx * pf.fx + dy * pf.fy + dz * pf.fz - LEVER_ARM_RATIO;
                        if (depth <= 0.12) continue;

                        double latComp = dx * pf.rx + dy * pf.ry + dz * pf.rz;
                        double uNorm = (latComp / depth) / tanHalfH;
                        if (uNorm < -1.0 || uNorm > 1.0) continue;

                        double verComp = dx * pf.ux + dy * pf.uy + dz * pf.uz;
                        double vNorm = -(verComp / depth) / tanHalfV;
                        if (vNorm < -1.0 || vNorm > 1.0) continue;

                        int sx = (int) Math.round((uNorm * 0.5 + 0.5) * (pf.width - 1));
                        int sy = (int) Math.round((vNorm * 0.5 + 0.5) * (pf.height - 1));
                        if (sx < 0 || sx >= pf.width || sy < 0 || sy >= pf.height) continue;

                        // Smooth cosine-squared interior feather weight (highest at optical center)
                        double wx = 1.0 - Math.abs(uNorm);
                        double wy = 1.0 - Math.abs(vNorm);
                        float w = (float) (wx * wy);
                        w = w * w + 0.002f;

                        int p = allPx[fi][sy * pf.width + sx];
                        accR[idx] += ((p >> 16) & 0xFF) * w;
                        accG[idx] += ((p >> 8) & 0xFF) * w;
                        accB[idx] += (p & 0xFF) * w;
                        accW[idx] += w;
                    }
                }
            }

            int dstOff = by * outW;
            for (int i = 0; i < bandLen; i++) {
                float w = accW[i];
                if (w > 0.0005f) {
                    int r = clamp255(Math.round(accR[i] / w));
                    int g = clamp255(Math.round(accG[i] / w));
                    int b = clamp255(Math.round(accB[i] / w));
                    outPixels[dstOff + i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                } else {
                    outPixels[dstOff + i] = 0xFF000000;
                }
            }
        }

        Bitmap out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
        out.setPixels(outPixels, 0, outW, 0, 0, outW, outH);
        return out;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
