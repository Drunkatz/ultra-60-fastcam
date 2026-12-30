package com.maewmao.fastcam;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Locale;

/**
 * Constant-memory streaming bulb stacker for LONG⭐ mode (up to 60 minutes).
 * Supports 4 composition algorithms + optional hot-pixel NR + optional H.264 Time-Lapse MP4.
 */
public final class LongExposureEngine {
    public static final int ALGO_STARS = 0;            // Mean + Hot-pixel NR + subtle sky stretch
    public static final int ALGO_TRAILS = 1;           // Lighten / Max composite (star trails, comets, fireworks)
    public static final int ALGO_SMOOTH = 2;           // Pure float mean (ND filter silky water/clouds)
    public static final int ALGO_FIREWORKS_HYBRID = 3; // Hybrid ambient mean + soft-max highlights

    public static final String[] ALGO_LABELS = {
            "STARS",
            "TRAILS",
            "SMOOTH",
            "FIREWORKS"
    };

    public static final int[] DURATION_SECONDS = {10, 30, 60, 300, 900, 1800, 3600};
    public static final String[] DURATION_LABELS = {"10s", "30s", "1m", "5m", "15m", "30m", "60m"};

    private int algo = ALGO_STARS;
    private int width = 0;
    private int height = 0;
    private int frameCount = 0;

    // Constant-memory accumulators (never grow with duration!)
    private float[] sumR;
    private float[] sumG;
    private float[] sumB;
    private int[] maxR;
    private int[] maxG;
    private int[] maxB;

    private int[] workPixels;
    private int[] outPixels;

    // Optional H.264 Time-Lapse recorder
    private MediaCodec codec;
    private MediaMuxer muxer;
    private ParcelFileDescriptor muxerPfd;
    private Uri timeLapseUri;
    private int trackIndex = -1;
    private boolean muxerStarted = false;
    private int tlWidth = 0;
    private int tlHeight = 0;
    private int tlFrameIndex = 0;
    private final int tlFps = 15;
    private int tlColorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;

    public synchronized void start(int algo) {
        this.algo = algo;
        this.width = 0;
        this.height = 0;
        this.frameCount = 0;
        this.sumR = null;
        this.sumG = null;
        this.sumB = null;
        this.maxR = null;
        this.maxG = null;
        this.maxB = null;
        this.workPixels = null;
        this.outPixels = null;
    }

    public synchronized int getFrameCount() {
        return frameCount;
    }

    public synchronized int getAlgo() {
        return algo;
    }

    public synchronized void addFrame(Bitmap src) {
        if (src == null) return;
        // Cap working buffer to keep memory constant (~18–25 MB max) even for 60 min runs
        Bitmap scaled = downscaleIfNeeded(src, 1600);
        int w = scaled.getWidth();
        int h = scaled.getHeight();
        int n = w * h;

        if (width != w || height != h) {
            width = w;
            height = h;
            frameCount = 0;
            sumR = new float[n];
            sumG = new float[n];
            sumB = new float[n];
            maxR = new int[n];
            maxG = new int[n];
            maxB = new int[n];
            workPixels = new int[n];
            outPixels = new int[n];
        }

        scaled.getPixels(workPixels, 0, w, 0, 0, w, h);
        if (scaled != src) scaled.recycle();

        frameCount++;
        for (int i = 0; i < n; i++) {
            int p = workPixels[i];
            int r = (p >> 16) & 0xFF;
            int g = (p >> 8) & 0xFF;
            int b = p & 0xFF;

            if (algo == ALGO_STARS || algo == ALGO_SMOOTH || algo == ALGO_FIREWORKS_HYBRID) {
                sumR[i] += r;
                sumG[i] += g;
                sumB[i] += b;
            }
            if (algo == ALGO_TRAILS || algo == ALGO_FIREWORKS_HYBRID) {
                if (r > maxR[i]) maxR[i] = r;
                if (g > maxG[i]) maxG[i] = g;
                if (b > maxB[i]) maxB[i] = b;
            }
        }
    }

    public synchronized Bitmap buildPreviewBitmap() {
        if (frameCount == 0 || width == 0 || height == 0) return null;
        return buildOutput(false);
    }

    public synchronized Bitmap finalizeBitmap(boolean applyNr) {
        if (frameCount == 0 || width == 0 || height == 0) return null;
        return buildOutput(applyNr);
    }

    private Bitmap buildOutput(boolean applyNr) {
        int n = width * height;
        float invCount = 1f / frameCount;
        boolean doStretch = (algo == ALGO_STARS);

        for (int i = 0; i < n; i++) {
            int r, g, b;
            if (algo == ALGO_TRAILS) {
                r = maxR[i];
                g = maxG[i];
                b = maxB[i];
            } else if (algo == ALGO_FIREWORKS_HYBRID) {
                // Keep city/sky ambient detail via running mean, lift bright bursts via soft-max
                float mr = sumR[i] * invCount;
                float mg = sumG[i] * invCount;
                float mb = sumB[i] * invCount;
                float hr = maxR[i];
                float hg = maxG[i];
                float hb = maxB[i];
                r = clamp255(Math.round(mr * 0.42f + hr * 0.72f));
                g = clamp255(Math.round(mg * 0.42f + hg * 0.72f));
                b = clamp255(Math.round(mb * 0.42f + hb * 0.72f));
            } else {
                float mr = sumR[i] * invCount;
                float mg = sumG[i] * invCount;
                float mb = sumB[i] * invCount;
                if (doStretch) {
                    // Subtle astro black-point & gentle gamma lift so stars/Milky Way pop cleanly
                    mr = stretchAstro(mr);
                    mg = stretchAstro(mg);
                    mb = stretchAstro(mb);
                }
                r = clamp255(Math.round(mr));
                g = clamp255(Math.round(mg));
                b = clamp255(Math.round(mb));
            }
            outPixels[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        if (applyNr && width > 4 && height > 4) {
            suppressHotPixels(outPixels, width, height);
        }

        Bitmap bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bmp.setPixels(outPixels, 0, width, 0, 0, width, height);
        return bmp;
    }

    /**
     * Removes isolated hot pixels (sensor thermal noise during long exposures)
     * without blurring real stars or trails.
     */
    private static void suppressHotPixels(int[] px, int w, int h) {
        int[] copy = px.clone();
        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                int idx = row + x;
                int c = copy[idx];
                int cl = luma(c);
                int maxNb = 0;
                int sumNbR = 0, sumNbG = 0, sumNbB = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int nRow = (y + dy) * w;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int np = copy[nRow + x + dx];
                        int nl = luma(np);
                        if (nl > maxNb) maxNb = nl;
                        sumNbR += (np >> 16) & 0xFF;
                        sumNbG += (np >> 8) & 0xFF;
                        sumNbB += np & 0xFF;
                    }
                }
                // Only kill single-pixel thermal spikes much brighter than all 8 neighbors
                if (cl > maxNb + 55) {
                    int r = sumNbR >> 3;
                    int g = sumNbG >> 3;
                    int b = sumNbB >> 3;
                    px[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
            }
        }
    }

    private static float stretchAstro(float v) {
        float x = v / 255f;
        // Subtle gamma lift for dim stars without blowing highlights
        float lifted = (float) Math.pow(Math.max(0f, x), 0.86);
        return lifted * 255f;
    }

    private static int luma(int p) {
        int r = (p >> 16) & 0xFF;
        int g = (p >> 8) & 0xFF;
        int b = p & 0xFF;
        return (r * 77 + g * 150 + b * 29) >> 8;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static Bitmap downscaleIfNeeded(Bitmap src, int maxEdge) {
        int w = src.getWidth();
        int h = src.getHeight();
        int max = Math.max(w, h);
        if (max <= maxEdge) return src;
        float s = maxEdge / (float) max;
        int nw = Math.max(16, (Math.round(w * s) & ~1));
        int nh = Math.max(16, (Math.round(h * s) & ~1));
        return Bitmap.createScaledBitmap(src, nw, nh, true);
    }

    // --- Optional Time-Lapse MP4 Recorder (MediaCodec + MediaMuxer H.264) ---

    public synchronized boolean startTimeLapse(Context ctx, int srcW, int srcH) {
        stopTimeLapse(false);
        try {
            // Keep dimensions even and bounded to 1080p-ish for reliable MTK hardware encoding
            int maxEdge = 1280;
            float s = Math.max(srcW, srcH) > maxEdge ? (maxEdge / (float) Math.max(srcW, srcH)) : 1f;
            tlWidth = Math.max(320, Math.round(srcW * s) & ~15);
            tlHeight = Math.max(240, Math.round(srcH * s) & ~15);

            String name = "FCX_TL_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".mp4";
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DCIM + "/FastCamX");
            timeLapseUri = ctx.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv);
            if (timeLapseUri == null) return false;

            muxerPfd = ctx.getContentResolver().openFileDescriptor(timeLapseUri, "rw");
            if (muxerPfd == null) return false;

            muxer = new MediaMuxer(muxerPfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            MediaFormat fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, tlWidth, tlHeight);
            tlColorFormat = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar;
            fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT, tlColorFormat);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 4_500_000);
            fmt.setInteger(MediaFormat.KEY_FRAME_RATE, tlFps);
            fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            trackIndex = -1;
            muxerStarted = false;
            tlFrameIndex = 0;
            return true;
        } catch (Exception e) {
            stopTimeLapse(false);
            return false;
        }
    }

    public synchronized void appendTimeLapseFrame(Bitmap bmp) {
        if (codec == null || bmp == null) return;
        try {
            Bitmap frame = (bmp.getWidth() == tlWidth && bmp.getHeight() == tlHeight)
                    ? bmp : Bitmap.createScaledBitmap(bmp, tlWidth, tlHeight, true);
            byte[] yuv = argbToNv12(frame, tlWidth, tlHeight);
            if (frame != bmp) frame.recycle();

            int inIdx = codec.dequeueInputBuffer(10_000);
            if (inIdx >= 0) {
                ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                if (inBuf != null) {
                    inBuf.clear();
                    inBuf.put(yuv, 0, Math.min(yuv.length, inBuf.remaining()));
                    long ptsUs = (tlFrameIndex * 1_000_000L) / tlFps;
                    codec.queueInputBuffer(inIdx, 0, Math.min(yuv.length, inBuf.capacity()), ptsUs, 0);
                    tlFrameIndex++;
                }
            }
            drainCodec(false);
        } catch (Exception ignored) {
        }
    }

    public synchronized Uri stopTimeLapse(boolean keepFile) {
        Uri result = null;
        try {
            if (codec != null) {
                drainCodec(true);
                codec.stop();
                codec.release();
            }
        } catch (Exception ignored) {
        }
        codec = null;

        try {
            if (muxer != null) {
                if (muxerStarted) {
                    muxer.stop();
                }
                muxer.release();
            }
        } catch (Exception ignored) {
        }
        muxer = null;

        try {
            if (muxerPfd != null) muxerPfd.close();
        } catch (Exception ignored) {
        }
        muxerPfd = null;

        if (keepFile && muxerStarted && tlFrameIndex > 0) {
            result = timeLapseUri;
        }
        timeLapseUri = null;
        muxerStarted = false;
        trackIndex = -1;
        return result;
    }

    private void drainCodec(boolean eos) {
        if (codec == null) return;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int outIdx = codec.dequeueOutputBuffer(info, eos ? 10_000 : 0);
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                break;
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxerStarted && muxer != null) {
                    trackIndex = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                }
            } else if (outIdx >= 0) {
                ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                if (outBuf != null && info.size > 0 && muxerStarted && muxer != null
                        && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    outBuf.position(info.offset);
                    outBuf.limit(info.offset + info.size);
                    muxer.writeSampleData(trackIndex, outBuf, info);
                }
                codec.releaseOutputBuffer(outIdx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            } else {
                break;
            }
        }
    }

    private static byte[] argbToNv12(Bitmap bmp, int w, int h) {
        int[] argb = new int[w * h];
        bmp.getPixels(argb, 0, w, 0, 0, w, h);
        byte[] nv12 = new byte[w * h * 3 / 2];
        int yIndex = 0;
        int uvIndex = w * h;
        for (int j = 0; j < h; j++) {
            for (int i = 0; i < w; i++) {
                int p = argb[j * w + i];
                int r = (p >> 16) & 0xFF;
                int g = (p >> 8) & 0xFF;
                int b = p & 0xFF;
                int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
                nv12[yIndex++] = (byte) clamp255(y);
                if ((j & 1) == 0 && (i & 1) == 0 && uvIndex + 1 < nv12.length) {
                    int u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                    int v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                    nv12[uvIndex++] = (byte) clamp255(u);
                    nv12[uvIndex++] = (byte) clamp255(v);
                }
            }
        }
        return nv12;
    }

    public synchronized void release() {
        stopTimeLapse(false);
        sumR = null;
        sumG = null;
        sumB = null;
        maxR = null;
        maxG = null;
        maxB = null;
        workPixels = null;
        outPixels = null;
        width = 0;
        height = 0;
        frameCount = 0;
    }
}
