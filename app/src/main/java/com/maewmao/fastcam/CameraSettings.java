package com.maewmao.fastcam;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.camera2.CaptureRequest;

public final class CameraSettings {
    private static final String PREF_NAME = "fastcam_prefs";

    public static final String MODE_FAST = "FAST";
    public static final String MODE_ACTION = "ACTION";
    public static final String MODE_MACRO = "MACRO";
    public static final String MODE_HDR = "HDR";
    public static final String MODE_NIGHT = "NIGHT";
    public static final String MODE_RAW = "RAW";
    public static final String MODE_PRO = "PRO";
    public static final String MODE_LONG = "LONG";
    public static final String MODE_MULTIEXP = "MULTIEXP";
    public static final String MODE_PANO = "PANO";
    public static final String MODE_SWEEP = "SWEEP";
    public static final String MODE_VIDEO = "VIDEO";

    public static final int GRID_OFF = 0;
    public static final int GRID_3X3 = 1;
    public static final int GRID_9X9 = 2;

    public static final int NR_FAST = CaptureRequest.NOISE_REDUCTION_MODE_FAST;
    public static final int NR_OFF = CaptureRequest.NOISE_REDUCTION_MODE_OFF;
    public static final int NR_HIGH = CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY;
    public static final int NR_MINIMAL = CaptureRequest.NOISE_REDUCTION_MODE_MINIMAL;

    public static final int EDGE_FAST = CaptureRequest.EDGE_MODE_FAST;
    public static final int EDGE_OFF = CaptureRequest.EDGE_MODE_OFF;
    public static final int EDGE_HIGH = CaptureRequest.EDGE_MODE_HIGH_QUALITY;

    public static final int RES_BINNED_12MP = 0; // Standard fast Camera2 JPEG stream (lowest latency)
    public static final int RES_MAX = 1;         // HiRes JPEG stream: 4096x3072 (12.6MP) back / 3264x2448 (8.0MP) front

    public static final int FMT_JPEG = 0;
    public static final int FMT_ULTRA_HDR = 1;   // Android 14+ 10-bit Gainmap Ultra HDR

    private final SharedPreferences sp;

    public CameraSettings(Context ctx) {
        sp = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public boolean isZslEnabled() { return sp.getBoolean("zsl", true); }
    public void setZslEnabled(boolean v) { sp.edit().putBoolean("zsl", v).apply(); }

    public int getNrMode() { return sp.getInt("nr_mode_v2", NR_MINIMAL); }
    public void setNrMode(int v) { sp.edit().putInt("nr_mode_v2", v).apply(); }

    public int getEdgeMode() { return sp.getInt("edge_mode", EDGE_FAST); }
    public void setEdgeMode(int v) { sp.edit().putInt("edge_mode", v).apply(); }

    public boolean isOisEnabled() { return sp.getBoolean("ois", true); }
    public void setOisEnabled(boolean v) { sp.edit().putBoolean("ois", v).apply(); }

    public int getResolutionMode() { return sp.getInt("res_mode", RES_BINNED_12MP); }
    public void setResolutionMode(int v) { sp.edit().putInt("res_mode", v).apply(); }

    public int getOutputFormat() { return sp.getInt("out_fmt", FMT_JPEG); }
    public void setOutputFormat(int v) { sp.edit().putInt("out_fmt", v).apply(); }

    public int getJpegQuality() { return sp.getInt("jpeg_q", 98); }
    public void setJpegQuality(int v) { sp.edit().putInt("jpeg_q", Math.max(70, Math.min(100, v))).apply(); }

    public boolean isLosslessPngSave() { return sp.getBoolean("lossless_png", false); }
    public void setLosslessPngSave(boolean v) { sp.edit().putBoolean("lossless_png", v).apply(); }

    public boolean isMaxDetailMode() { return sp.getBoolean("max_detail", false); }
    public void setMaxDetailMode(boolean v) { sp.edit().putBoolean("max_detail", v).apply(); }

    public boolean isAfHoldEnabled() { return sp.getBoolean("af_hold", true); }
    public void setAfHoldEnabled(boolean v) { sp.edit().putBoolean("af_hold", v).apply(); }

    public int getGridMode() {
        if (sp.contains("grid_mode")) return sp.getInt("grid_mode", GRID_3X3);
        return sp.getBoolean("grid", true) ? GRID_3X3 : GRID_OFF;
    }
    public void setGridMode(int mode) {
        sp.edit().putInt("grid_mode", mode).putBoolean("grid", mode != GRID_OFF).apply();
    }
    public boolean isGridEnabled() { return getGridMode() != GRID_OFF; }
    public void setGridEnabled(boolean v) { setGridMode(v ? GRID_3X3 : GRID_OFF); }
    public String getGridLabel() {
        int m = getGridMode();
        if (m == GRID_9X9) return "9×9";
        if (m == GRID_3X3) return "3×3";
        return "OFF";
    }

    public boolean isVolumeShutterEnabled() { return sp.getBoolean("vol_shutter", true); }
    public void setVolumeShutterEnabled(boolean v) { sp.edit().putBoolean("vol_shutter", v).apply(); }

    public boolean isHudEnabled() { return sp.getBoolean("hud", true); }
    public void setHudEnabled(boolean v) { sp.edit().putBoolean("hud", v).apply(); }

    public boolean isHapticEnabled() { return sp.getBoolean("haptic", true); }
    public void setHapticEnabled(boolean v) { sp.edit().putBoolean("haptic", v).apply(); }

    public boolean isVideo4k() { return sp.getBoolean("video_4k", false); }
    public void setVideo4k(boolean v) { sp.edit().putBoolean("video_4k", v).apply(); }

    public int getTimerSeconds() { return sp.getInt("timer_s", 0); }
    public void setTimerSeconds(int v) { sp.edit().putInt("timer_s", v).apply(); }

    public int getHdrEvStep() { return sp.getInt("hdr_ev_step", 6); } // ±6 out of [-12,12] (~±2 EV)
    public void setHdrEvStep(int v) { sp.edit().putInt("hdr_ev_step", v).apply(); }

    public float getHdrStrength() { return sp.getFloat("hdr_strength", 0.80f); }
    public void setHdrStrength(float v) { sp.edit().putFloat("hdr_strength", v).apply(); }

    public int getNightFrames() { return sp.getInt("night_frames", 3); }
    public void setNightFrames(int v) { sp.edit().putInt("night_frames", v).apply(); }

    public boolean isNightLiftEnabled() { return sp.getBoolean("night_lift", true); }
    public void setNightLiftEnabled(boolean v) { sp.edit().putBoolean("night_lift", v).apply(); }

    public String getNrLabel() {
        int m = getNrMode();
        if (m == NR_OFF) return Lang.t("OFF (คมดิบสุด)", "OFF (Raw Grain)");
        if (m == NR_MINIMAL) return Lang.t("MINIMAL (แนะนำ/คมชัด)", "MINIMAL (Sharp/Natural)");
        if (m == NR_HIGH) return Lang.t("HQ (เนียน/อาจฟุ้ง)", "HQ (Smooth/Soft)");
        return Lang.t("FAST (สมดุล)", "FAST (Balanced)");
    }

    public String getEdgeLabel() {
        int m = getEdgeMode();
        if (m == EDGE_OFF) return Lang.t("OFF (เร็วสุด)", "OFF (Fastest)");
        if (m == EDGE_HIGH) return Lang.t("HQ (คมสุด)", "HQ (Sharpest)");
        return Lang.t("FAST (สมดุล)", "FAST (Balanced)");
    }
}
