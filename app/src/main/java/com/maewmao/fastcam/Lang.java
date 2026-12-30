package com.maewmao.fastcam;

import android.content.Context;

/**
 * Runtime language helper driven by flavor resource R.bool.force_english.
 * Ensures the -en.apk build always renders English UI even on Thai-locale devices.
 */
public final class Lang {
    private static boolean en = false;

    private Lang() {}

    public static void init(Context ctx) {
        if (ctx == null) return;
        try {
            en = ctx.getResources().getBoolean(R.bool.force_english);
        } catch (Exception ignored) {
            en = false;
        }
    }

    public static boolean isEn() {
        return en;
    }

    public static String t(String th, String enText) {
        return en ? enText : th;
    }
}
