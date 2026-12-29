package com.maewmao.fastcam;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Lightweight zero-dependency GitHub Releases OTA Update Checker.
 * Checks https://api.github.com/repos/Drunkatz/ultra-60-fastcam/releases/latest
 */
public final class OtaUpdater {
    public static final String REPO = "Drunkatz/ultra-60-fastcam";
    public static final String ENHANCER_URL = "https://github.com/Drunkatz/maewmao-photo-enhancer";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";
    private static final String API_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";

    private OtaUpdater() {}

    public static void check(Activity activity, String currentVersion, boolean silentIfLatest) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(API_URL);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "Ultra60Fastcam-OTA");

                int code = conn.getResponseCode();
                if (code == 404) {
                    if (!silentIfLatest) {
                        activity.runOnUiThread(() ->
                                Toast.makeText(activity, "ยังไม่มี release ใหม่บน GitHub", Toast.LENGTH_SHORT).show()
                        );
                    }
                    return;
                }
                if (code != 200) {
                    throw new RuntimeException("HTTP " + code);
                }

                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }

                JSONObject json = new JSONObject(sb.toString());
                String tag = json.optString("tag_name", "").trim();
                String body = json.optString("body", "อัปเดตประสิทธิภาพและฟีเจอร์ใหม่");
                String downloadUrl = json.optString("html_url", RELEASES_PAGE);

                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name", "").toLowerCase();
                        if (name.endsWith(".apk")) {
                            downloadUrl = a.optString("browser_download_url", downloadUrl);
                            break;
                        }
                    }
                }

                String latestNorm = normalizeVersion(tag);
                String currNorm = normalizeVersion(currentVersion);
                boolean newer = isNewer(latestNorm, currNorm);
                final String finalUrl = downloadUrl;
                final String finalTag = tag.isEmpty() ? latestNorm : tag;

                activity.runOnUiThread(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    if (newer) {
                        new AlertDialog.Builder(activity)
                                .setTitle("🚀 พบอัปเดตใหม่: " + finalTag)
                                .setMessage("เวอร์ชันปัจจุบัน: v" + currNorm + "\n\n" + trimNotes(body))
                                .setPositiveButton("ดาวน์โหลด APK", (d, w) -> openUrl(activity, finalUrl))
                                .setNeutralButton("เปิดหน้า GitHub", (d, w) -> openUrl(activity, RELEASES_PAGE))
                                .setNegativeButton("ไว้ทีหลัง", null)
                                .show();
                    } else if (!silentIfLatest) {
                        Toast.makeText(activity, "✅ คุณใช้เวอร์ชันล่าสุดแล้ว (v" + currNorm + ")", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                if (!silentIfLatest) {
                    activity.runOnUiThread(() ->
                            Toast.makeText(activity, "เช็กอัปเดตไม่สำเร็จ: " + e.getMessage(), Toast.LENGTH_SHORT).show()
                    );
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "Ultra60-OTA").start();
    }

    public static void openUrl(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(activity, "ไม่สามารถเปิดลิงก์ได้", Toast.LENGTH_SHORT).show();
        }
    }

    private static String normalizeVersion(String v) {
        if (v == null) return "0.0.0";
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1);
        int dash = s.indexOf('-');
        if (dash >= 0) s = s.substring(0, dash);
        return s.trim();
    }

    private static boolean isNewer(String latest, String current) {
        String[] l = latest.split("\\.");
        String[] c = current.split("\\.");
        int n = Math.max(l.length, c.length);
        for (int i = 0; i < n; i++) {
            int lv = i < l.length ? parseIntSafe(l[i]) : 0;
            int cv = i < c.length ? parseIntSafe(c[i]) : 0;
            if (lv != cv) return lv > cv;
        }
        return false;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String trimNotes(String s) {
        if (s == null || s.trim().isEmpty()) return "ไม่มีรายละเอียดเพิ่มเติม";
        String t = s.trim();
        return t.length() > 600 ? t.substring(0, 600) + "..." : t;
    }
}
