package com.seekstars.muselauncher;

/** 头像取色纯逻辑（无 Android 依赖，可单测）。 */
final class AvatarColor {

    private AvatarColor() {
    }

    private static final int[] CIRCLE_COLORS = {
            0xFF7D9B76, 0xFF5B8A9E, 0xFFA98A5B, 0xFF8A7D9B,
            0xFF9B7D7D, 0xFF6B8E8A, 0xFF7D8A5B, 0xFF9E8A6B};

    static int seedColor(String seed) {
        return CIRCLE_COLORS[Math.floorMod((seed == null ? "" : seed).hashCode(),
                CIRCLE_COLORS.length)];
    }

    /**
     * 饱和度加权平均色：鲜艳像素权重高，近白/近黑背景像素权重极低，
     * 避免白底头像取成白色。无有效像素时回退 fallback。
     */
    static int averageColor(int[] pixels, int fallback) {
        double rSum = 0, gSum = 0, bSum = 0, wSum = 0;
        float[] hsv = new float[3];
        for (int px : pixels) {
            int alpha = (px >>> 24) & 0xFF;
            if (alpha < 200) continue;
            int r = (px >> 16) & 0xFF;
            int g = (px >> 8) & 0xFF;
            int b = px & 0xFF;
            rgbToHsv(r, g, b, hsv);
            double weight = 0.15 + hsv[1] * hsv[1] * 2.0;
            if ((hsv[2] > 0.95f && hsv[1] < 0.08f) || hsv[2] < 0.05f) weight = 0.02;
            rSum += r * weight;
            gSum += g * weight;
            bSum += b * weight;
            wSum += weight;
        }
        if (wSum <= 0) return fallback;
        int r = (int) Math.round(rSum / wSum);
        int g = (int) Math.round(gSum / wSum);
        int b = (int) Math.round(bSum / wSum);
        // 压一点明度并抬饱和度，让胶囊底色鲜明而非灰蒙蒙
        rgbToHsv(r, g, b, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 1.15f + 0.04f);
        hsv[2] = Math.min(hsv[2], 0.78f);
        return hsvToColor(hsv);
    }


    /** 纯数学 RGB->HSV（h 0-360, s/v 0-1），不依赖 android.graphics.Color 以便单测。 */
    static void rgbToHsv(int r, int g, int b, float[] hsv) {
        float rf = r / 255f, gf = g / 255f, bf = b / 255f;
        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float d = max - min;
        float h;
        if (d == 0) h = 0;
        else if (max == rf) h = 60f * (((gf - bf) / d) % 6f);
        else if (max == gf) h = 60f * ((bf - rf) / d + 2f);
        else h = 60f * ((rf - gf) / d + 4f);
        if (h < 0) h += 360f;
        hsv[0] = h;
        hsv[1] = max == 0 ? 0 : d / max;
        hsv[2] = max;
    }

    static int hsvToColor(float[] hsv) {
        float h = hsv[0], sat = hsv[1], v = hsv[2];
        float c = v * sat;
        float x = c * (1f - Math.abs((h / 60f) % 2f - 1f));
        float m = v - c;
        float rf, gf, bf;
        if (h < 60) { rf = c; gf = x; bf = 0; }
        else if (h < 120) { rf = x; gf = c; bf = 0; }
        else if (h < 180) { rf = 0; gf = c; bf = x; }
        else if (h < 240) { rf = 0; gf = x; bf = c; }
        else if (h < 300) { rf = x; gf = 0; bf = c; }
        else { rf = c; gf = 0; bf = x; }
        int r = Math.round((rf + m) * 255f);
        int g = Math.round((gf + m) * 255f);
        int b = Math.round((bf + m) * 255f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

}
