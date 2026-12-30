package com.maewmao.fastcam;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Custom Watermark + Timestamp engine for Ultra 60 Fastcam.
 * Supports uploaded logo image (PNG/JPG/WebP), custom text, DMY/YMD timestamp formats,
 * system font picker, position placement, scale, opacity, and subtle readable backing.
 * Zero overhead when disabled.
 */
public final class WatermarkProcessor {
    private static final String PREF = "fastcam_watermark";
    private static final String LOGO_FILE = "custom_watermark_logo.png";

    public static final String[] POS_KEYS = {
            "BOTTOM_LEFT", "BOTTOM_RIGHT", "BOTTOM_CENTER",
            "TOP_LEFT", "TOP_RIGHT", "CENTER"
    };
    public static final String[] POS_LABELS = {
            "มุมซ้ายล่าง", "มุมขวาล่าง", "ล่างกลาง",
            "มุมซ้ายบน", "มุมขวาบน", "กลางภาพ"
    };
    public static final String[] POS_LABELS_EN = {
            "Bottom Left", "Bottom Right", "Bottom Center",
            "Top Left", "Top Right", "Center"
    };
    public static String[] posLabels() { return Lang.isEn() ? POS_LABELS_EN : POS_LABELS; }

    public static final String[] DATE_FORMATS = {
            "OFF",
            "dd/MM/yyyy HH:mm",
            "dd/MM/yyyy HH:mm:ss",
            "dd-MM-yyyy HH:mm",
            "dd MMM yyyy HH:mm",
            "yyyy-MM-dd HH:mm:ss",
            "dd/MM/yyyy",
            "HH:mm:ss"
    };
    public static final String[] DATE_LABELS = {
            "ไม่ใส่วันที่",
            "DMY 29/12/2026 22:33",
            "DMY+วินาที 29/12/2026 22:33:05",
            "DMY ขีด 29-12-2026 22:33",
            "DMY เดือนย่อ 29 ธ.ค. 2026 22:33",
            "YMD 2026-12-29 22:33:05",
            "เฉพาะวันที่ 29/12/2026",
            "เฉพาะเวลา 22:33:05"
    };
    public static final String[] DATE_LABELS_EN = {
            "Off (No timestamp)",
            "DMY 29/12/2026 22:33",
            "DMY+Sec 29/12/2026 22:33:05",
            "DMY Dash 29-12-2026 22:33",
            "DMY Short Month 29 Dec 2026 22:33",
            "YMD 2026-12-29 22:33:05",
            "Date Only 29/12/2026",
            "Time Only 22:33:05"
    };
    public static String[] dateLabels() { return Lang.isEn() ? DATE_LABELS_EN : DATE_LABELS; }

    public static final String[] FONT_KEYS = {
            "DEFAULT", "BOLD", "SERIF", "MONOSPACE", "BOLD_ITALIC", "CONDENSED"
    };
    public static final String[] FONT_LABELS = {
            "Sans-Serif ปกติ", "Sans-Serif หนา", "Serif คลาสสิก",
            "Monospace (เท่/เทคนิค)", "หนาเอียง (Italic Bold)", "Condensed แคบคม"
    };
    public static final String[] FONT_LABELS_EN = {
            "Sans-Serif Regular", "Sans-Serif Bold", "Serif Classic",
            "Monospace (Technical)", "Bold Italic", "Condensed Crisp"
    };
    public static String[] fontLabels() { return Lang.isEn() ? FONT_LABELS_EN : FONT_LABELS; }

    private final Context ctx;
    private final SharedPreferences sp;

    public WatermarkProcessor(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.sp = this.ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public boolean isEnabled() { return sp.getBoolean("enabled", false); }
    public void setEnabled(boolean v) { sp.edit().putBoolean("enabled", v).apply(); }

    public String getText() { return sp.getString("text", "Ultra 60 Fastcam"); }
    public void setText(String v) { sp.edit().putString("text", v == null ? "" : v).apply(); }

    public int getDateFormatIdx() { return Math.max(0, Math.min(DATE_FORMATS.length - 1, sp.getInt("date_idx", 1))); }
    public void setDateFormatIdx(int idx) { sp.edit().putInt("date_idx", idx).apply(); }

    public int getFontIdx() { return Math.max(0, Math.min(FONT_KEYS.length - 1, sp.getInt("font_idx", 0))); }
    public void setFontIdx(int idx) { sp.edit().putInt("font_idx", idx).apply(); }

    public int getPosIdx() { return Math.max(0, Math.min(POS_KEYS.length - 1, sp.getInt("pos_idx", 0))); }
    public void setPosIdx(int idx) { sp.edit().putInt("pos_idx", idx).apply(); }

    public int getScalePct() { return Math.max(50, Math.min(200, sp.getInt("scale_pct", 100))); }
    public void setScalePct(int v) { sp.edit().putInt("scale_pct", v).apply(); }

    public int getOpacityPct() { return Math.max(25, Math.min(100, sp.getInt("opacity_pct", 88))); }
    public void setOpacityPct(int v) { sp.edit().putInt("opacity_pct", v).apply(); }

    public boolean isDarkBgEnabled() { return sp.getBoolean("dark_bg", true); }
    public void setDarkBgEnabled(boolean v) { sp.edit().putBoolean("dark_bg", v).apply(); }

    public File getLogoFile() { return new File(ctx.getFilesDir(), LOGO_FILE); }
    public boolean hasLogo() { return getLogoFile().exists() && getLogoFile().length() > 0; }

    public boolean saveLogoFromUri(Uri uri) {
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return false;
            Bitmap bmp = BitmapFactory.decodeStream(is);
            if (bmp == null) return false;
            // Cap logo width to 640px for fast compositing & low RAM
            int maxDim = 640;
            if (bmp.getWidth() > maxDim || bmp.getHeight() > maxDim) {
                float s = Math.min((float) maxDim / bmp.getWidth(), (float) maxDim / bmp.getHeight());
                Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                        Math.max(16, Math.round(bmp.getWidth() * s)),
                        Math.max(16, Math.round(bmp.getHeight() * s)), true);
                bmp.recycle();
                bmp = scaled;
            }
            try (FileOutputStream fos = new FileOutputStream(getLogoFile())) {
                bmp.compress(Bitmap.CompressFormat.PNG, 95, fos);
            }
            bmp.recycle();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public void clearLogo() {
        File f = getLogoFile();
        if (f.exists()) f.delete();
    }

    public Typeface resolveTypeface() {
        String k = FONT_KEYS[getFontIdx()];
        switch (k) {
            case "BOLD": return Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
            case "SERIF": return Typeface.create(Typeface.SERIF, Typeface.NORMAL);
            case "MONOSPACE": return Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
            case "BOLD_ITALIC": return Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD_ITALIC);
            case "CONDENSED": return Typeface.create("sans-serif-condensed", Typeface.BOLD);
            default: return Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL);
        }
    }

    public String buildTimestamp() {
        int idx = getDateFormatIdx();
        if (idx <= 0 || idx >= DATE_FORMATS.length) return "";
        try {
            return new SimpleDateFormat(DATE_FORMATS[idx], Locale.getDefault()).format(new Date());
        } catch (Exception e) {
            return new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US).format(new Date());
        }
    }

    public Bitmap apply(Bitmap src) {
        if (!isEnabled() || src == null) return src;
        String customText = getText().trim();
        String tsText = buildTimestamp();
        Bitmap logo = hasLogo() ? BitmapFactory.decodeFile(getLogoFile().getAbsolutePath()) : null;
        if (customText.isEmpty() && tsText.isEmpty() && logo == null) return src;

        Bitmap out = src.isMutable() ? src : src.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(out);
        int w = out.getWidth();
        int h = out.getHeight();
        float baseUnit = Math.min(w, h);
        float scale = getScalePct() / 100f;
        int alpha = Math.round((getOpacityPct() / 100f) * 255f);
        float margin = baseUnit * 0.035f;

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTypeface(resolveTypeface());
        textPaint.setColor(0xFFFFFFFF);
        textPaint.setAlpha(alpha);
        textPaint.setTextSize(baseUnit * 0.032f * scale);
        textPaint.setShadowLayer(4f, 1.5f, 1.5f, 0xCC000000);

        Paint subPaint = new Paint(textPaint);
        subPaint.setTextSize(baseUnit * 0.024f * scale);

        float lineGap = baseUnit * 0.010f * scale;
        float textW = 0f;
        float textH = 0f;
        if (!customText.isEmpty()) {
            textW = Math.max(textW, textPaint.measureText(customText));
            textH += textPaint.getTextSize();
        }
        if (!tsText.isEmpty()) {
            if (textH > 0) textH += lineGap;
            textW = Math.max(textW, subPaint.measureText(tsText));
            textH += subPaint.getTextSize();
        }

        float logoW = 0f, logoH = 0f;
        float logoGap = (logo != null && textH > 0) ? baseUnit * 0.018f * scale : 0f;
        if (logo != null && logo.getWidth() > 0 && logo.getHeight() > 0) {
            float targetLogoH = baseUnit * 0.085f * scale;
            logoH = targetLogoH;
            logoW = logo.getWidth() * (targetLogoH / logo.getHeight());
        }

        float pad = baseUnit * 0.018f * scale;
        float boxW = logoW + logoGap + textW + pad * 2f;
        float boxH = Math.max(logoH, textH) + pad * 2f;

        String pos = POS_KEYS[getPosIdx()];
        float bx, by;
        switch (pos) {
            case "BOTTOM_RIGHT": bx = w - boxW - margin; by = h - boxH - margin; break;
            case "BOTTOM_CENTER": bx = (w - boxW) * 0.5f; by = h - boxH - margin; break;
            case "TOP_LEFT": bx = margin; by = margin; break;
            case "TOP_RIGHT": bx = w - boxW - margin; by = margin; break;
            case "CENTER": bx = (w - boxW) * 0.5f; by = (h - boxH) * 0.5f; break;
            default: bx = margin; by = h - boxH - margin; break; // BOTTOM_LEFT
        }

        if (isDarkBgEnabled()) {
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(0xFF000000);
            bg.setAlpha(Math.round(alpha * 0.45f));
            float rad = baseUnit * 0.016f * scale;
            canvas.drawRoundRect(new RectF(bx, by, bx + boxW, by + boxH), rad, rad, bg);
        }

        float curX = bx + pad;
        if (logo != null) {
            Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            imgPaint.setAlpha(alpha);
            float ly = by + (boxH - logoH) * 0.5f;
            canvas.drawBitmap(logo, null, new RectF(curX, ly, curX + logoW, ly + logoH), imgPaint);
            curX += logoW + logoGap;
            logo.recycle();
        }

        float curY = by + (boxH - textH) * 0.5f;
        if (!customText.isEmpty()) {
            curY += textPaint.getTextSize() * 0.85f;
            canvas.drawText(customText, curX, curY, textPaint);
            curY += textPaint.getTextSize() * 0.15f + lineGap;
        }
        if (!tsText.isEmpty()) {
            curY += subPaint.getTextSize() * 0.85f;
            canvas.drawText(tsText, curX, curY, subPaint);
        }
        return out;
    }
}
