package com.maewmao.fastcam;

import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.util.Range;
import android.util.Size;

import java.util.Arrays;
import java.util.Set;

public final class Camera2Probe {
    private Camera2Probe() {}

    public static String hwLevelName(Integer level) {
        if (level == null) return "UNKNOWN";
        switch (level) {
            case CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY: return "LEGACY";
            case CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED: return "LIMITED";
            case CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL: return "FULL";
            case CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3: return "LEVEL_3";
            case CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL: return "EXTERNAL";
            default: return "LEVEL_" + level;
        }
    }

    public static String buildReport(
            Context ctx,
            boolean zslSupported,
            boolean hdrExt,
            boolean nightExt,
            boolean bokehExt,
            boolean autoExt,
            boolean ultraHdrSupported,
            float minZoom,
            float maxZoom,
            long lastShutterMs,
            long lastSaveMs
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Ultra 60 Fastcam — Camera2 Probe\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n");
        sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Hardware: ").append(Build.HARDWARE).append(" | SoC: ")
          .append(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "N/A").append("\n");
        sb.append("────────────────────────────────\n");
        sb.append("CameraX ZSL Supported: ").append(zslSupported ? "YES ✅" : "NO (use MINIMIZE_LATENCY)").append("\n");
        sb.append("Ultra HDR (10-bit Gainmap): ").append(ultraHdrSupported ? "YES ✅" : "NO").append("\n");
        sb.append("CameraX Extensions:\n");
        sb.append("  • HDR:   ").append(hdrExt ? "AVAILABLE ✅" : "NOT EXPOSED").append("\n");
        sb.append("  • NIGHT: ").append(nightExt ? "AVAILABLE ✅" : "NOT EXPOSED").append("\n");
        sb.append("  • BOKEH: ").append(bokehExt ? "AVAILABLE ✅" : "NOT EXPOSED").append("\n");
        sb.append("  • AUTO:  ").append(autoExt ? "AVAILABLE ✅" : "NOT EXPOSED").append("\n");
        sb.append(String.format("Zoom Ratio Range: %.2f× – %.2f×\n", minZoom, maxZoom));
        if (lastShutterMs > 0) {
            sb.append("Last Capture: Shutter→Shot ").append(lastShutterMs)
              .append(" ms | Save ").append(lastSaveMs).append(" ms\n");
        }
        sb.append("────────────────────────────────\n");

        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            sb.append("Exposed Camera IDs (").append(ids.length).append("): ").append(Arrays.toString(ids)).append("\n\n");
            for (String id : ids) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                String fName = facing == null ? "?" :
                        facing == CameraCharacteristics.LENS_FACING_BACK ? "BACK" :
                        facing == CameraCharacteristics.LENS_FACING_FRONT ? "FRONT" : "EXT";
                Integer level = cc.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                float[] focals = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                int[] ois = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
                boolean hasOis = false;
                if (ois != null) {
                    for (int m : ois) if (m == CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) hasOis = true;
                }
                int[] caps = cc.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
                boolean hasRaw = false, hasLogical = false, hasPrivateReproc = false;
                if (caps != null) {
                    for (int c : caps) {
                        if (c == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW) hasRaw = true;
                        if (c == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) hasLogical = true;
                        if (c == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_PRIVATE_REPROCESSING) hasPrivateReproc = true;
                    }
                }
                StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                String maxJpeg = "-";
                String maxHiJpeg = "-";
                String maxYuv = "-";
                String maxRaw = "-";
                if (map != null) {
                    maxJpeg = formatMaxSize(map.getOutputSizes(ImageFormat.JPEG));
                    maxHiJpeg = formatMaxSize(map.getHighResolutionOutputSizes(ImageFormat.JPEG));
                    maxYuv = formatMaxSize(map.getOutputSizes(ImageFormat.YUV_420_888));
                    maxRaw = formatMaxSize(map.getOutputSizes(ImageFormat.RAW_SENSOR));
                }
                Range<Integer> isoRange = cc.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                Range<Long> expRange = cc.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
                Range<Integer> evRange = cc.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);

                sb.append("ID ").append(id).append(" [").append(fName).append("] — ").append(hwLevelName(level)).append("\n");
                sb.append("  Max JPEG: ").append(maxJpeg).append("\n");
                sb.append("  HiRes JPEG: ").append(maxHiJpeg).append(" | YUV: ").append(maxYuv).append("\n");
                sb.append("  RAW_SENSOR: ").append(maxRaw).append("\n");
                sb.append("  Focal: ").append(focals == null ? "-" : Arrays.toString(focals)).append(" mm | OIS: ").append(hasOis ? "YES" : "NO").append("\n");
                Float minFocusD = cc.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
                if (minFocusD != null && minFocusD > 0f) {
                    sb.append(String.format("  Min Focus: %.1f D (~%.0f cm)\n", minFocusD, 100.0 / minFocusD));
                } else {
                    sb.append("  Min Focus: FIXED\n");
                }
                sb.append("  LogicalMultiCam: ").append(hasLogical ? "YES" : "NO")
                  .append(" | RAW: ").append(hasRaw ? "YES" : "NO")
                  .append(" | ZSL-Reproc: ").append(hasPrivateReproc ? "YES" : "NO").append("\n");
                if (Build.VERSION.SDK_INT >= 28 && hasLogical) {
                    Set<String> phys = cc.getPhysicalCameraIds();
                    sb.append("  Physical IDs: ").append(phys).append("\n");
                }
                sb.append("  ISO: ").append(isoRange == null ? "-" : isoRange.toString())
                  .append(" | EV: ").append(evRange == null ? "-" : evRange.toString()).append("\n");
                if (expRange != null) {
                    double minS = expRange.getLower() / 1_000_000_000.0;
                    double maxS = expRange.getUpper() / 1_000_000_000.0;
                    sb.append(String.format("  Shutter: 1/%.0fs – %.2fs\n", 1.0 / Math.max(minS, 1e-6), maxS));
                }
                sb.append("\n");
            }

            // Directly probe hidden Aux Camera IDs (2..9) used by com.tcl.camera (MTK/TCT)
            sb.append("── Hidden Aux Camera Probe (IDs 2..9) ──\n");
            java.util.Set<String> publicIds = new java.util.HashSet<>(Arrays.asList(ids));
            boolean foundAnyHidden = false;
            for (int num = 2; num <= 9; num++) {
                String hid = String.valueOf(num);
                if (publicIds.contains(hid)) continue;
                try {
                    CameraCharacteristics cc = cm.getCameraCharacteristics(hid);
                    foundAnyHidden = true;
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    String fName = facing == null ? "?" :
                            facing == CameraCharacteristics.LENS_FACING_BACK ? "BACK" :
                            facing == CameraCharacteristics.LENS_FACING_FRONT ? "FRONT" : "EXT";
                    float[] focals = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                    Integer level = cc.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                    StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    String maxJ = map != null ? formatMaxSize(map.getOutputSizes(ImageFormat.JPEG)) : "-";
                    String tag = "";
                    if (focals != null && focals.length > 0 && facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                        if (focals[0] < 3.8f) tag = " [ULTRAWIDE 0.6×!]";
                        else if (focals[0] > 7.5f) tag = " [TELEPHOTO 3×!]";
                    }
                    sb.append("HIDDEN ID ").append(hid).append(" [").append(fName).append("]")
                      .append(tag).append(" — ").append(hwLevelName(level)).append("\n");
                    sb.append("  Focal: ").append(focals == null ? "-" : Arrays.toString(focals))
                      .append(" mm | Max JPEG: ").append(maxJ).append("\n");
                } catch (IllegalArgumentException ignored) {
                    // Camera ID doesn't exist
                } catch (SecurityException se) {
                    foundAnyHidden = true;
                    sb.append("HIDDEN ID ").append(hid).append(" — BLOCKED (SecurityException)\n");
                } catch (Exception ex) {
                    sb.append("HIDDEN ID ").append(hid).append(" — ERR: ").append(ex.getClass().getSimpleName()).append("\n");
                }
            }
            if (!foundAnyHidden) {
                sb.append("No extra IDs accessible (OEM/HAL hides aux IDs 2..9)\n");
            }
            sb.append("\n");
        } catch (Exception e) {
            sb.append("Error querying CameraManager: ").append(e.getMessage()).append("\n");
        }
        return sb.toString();
    }

    /**
     * Find the shortest-focal-length back-facing aux camera ID (Ultrawide 0.6x) if accessible.
     */
    public static String findUltrawideId(Context ctx) {
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            String bestId = null;
            float bestFocal = 999f;
            for (int num = 0; num <= 9; num++) {
                String id = String.valueOf(num);
                if ("0".equals(id) || "1".equals(id)) continue;
                try {
                    CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    float[] focals = cc.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                    if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK
                            && focals != null && focals.length > 0 && focals[0] < bestFocal) {
                        bestFocal = focals[0];
                        bestId = id;
                    }
                } catch (Exception ignored) {
                }
            }
            return (bestId != null && bestFocal < 4.5f) ? bestId : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Return all accessible back-facing aux camera IDs (2..9) for direct testing/shooting.
     */
    public static java.util.List<String> listAccessibleAuxIds(Context ctx) {
        java.util.List<String> list = new java.util.ArrayList<>();
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            for (int num = 2; num <= 9; num++) {
                String id = String.valueOf(num);
                try {
                    cm.getCameraCharacteristics(id);
                    list.add(id);
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static String formatMaxSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return "-";
        Size best = sizes[0];
        for (Size s : sizes) {
            if ((long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()) {
                best = s;
            }
        }
        return best.getWidth() + "×" + best.getHeight()
                + String.format(" (%.1f MP)", (best.getWidth() * best.getHeight()) / 1_000_000.0);
    }
}
