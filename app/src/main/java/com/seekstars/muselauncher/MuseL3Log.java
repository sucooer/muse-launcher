package com.seekstars.muselauncher;

import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;

/**
 * Zero-secret diagnostic logger for L3 approval pipeline ({@code adb logcat -s MuseL3}).
 * Never pass cookies, tokens, URLs, raw exception messages, response bodies, or titles.
 */
final class MuseL3Log {
    static final String TAG = "MuseL3";

    private MuseL3Log() {}

    static void i(String msg) {
        try { Log.i(TAG, msg); } catch (Throwable ignored) {}
    }

    static void w(String msg) {
        try { Log.w(TAG, msg); } catch (Throwable ignored) {}
    }

    /** Short non-reversible 8-hex prefix of an approval ID for log correlation. */
    static String shortHash(String raw) {
        if (raw == null || raw.isEmpty()) return "none";
        try {
            byte[] d = MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 4; i++) sb.append(String.format("%02x", d[i] & 0xFF));
            return sb.toString();
        } catch (GeneralSecurityException e) {
            return "err";
        }
    }
}
