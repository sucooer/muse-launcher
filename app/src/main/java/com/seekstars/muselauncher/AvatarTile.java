package com.seekstars.muselauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.icu.text.BreakIterator;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * 头像磁贴工厂。
 *
 * 文字头像：按实际字形宽度自动缩小字号（Paint.measureText），双字符不再换行/裁切，
 * CJK 与 Emoji 都按真实宽度计算；单行居中。
 * 图片头像：圆角 ImageView，CENTER_CROP 填满磁贴（与文字磁贴同圆角比例）。
 */
final class AvatarTile {

    /** 文本宽度预算（占磁贴边长比例），同时保证纵向不被裁切 */
    static final float WIDTH_BUDGET = 0.82f;
    private static final Typeface SERIF_BOLD_ITALIC =
            Typeface.create("serif", Typeface.BOLD_ITALIC);
    /** 缓存已算好的自适应字号，避免每次 renderAccounts 重复构建数十个 StaticLayout */
    private static final LruCache<String, Float> FIT_CACHE = new LruCache<>(64);

    private AvatarTile() {
    }

    static void trimMemory() {
        FIT_CACHE.evictAll();
    }

    /** 组合入口：图片头像优先，否则文字磁贴 */
    static View create(Context c, int sizePx, float maxTextSp, Account a) {
        Bitmap bmp = a != null && a.hasImage ? AvatarStore.load(c, a.id) : null;
        if (bmp != null) return image(c, sizePx, bmp);
        return text(c, sizePx, maxTextSp, displayText(a));
    }

    /** 虚拟形象无自动数据源（仅手动上传图片/文字，同 iOS 版）；未设置时用账号名首字。 */
    static String displayText(Account a) {
        if (a == null) return null;
        String av = a.avatar == null ? "" : a.avatar.trim();
        if (!av.isEmpty() && !"m".equals(av)) return av;
        String name = a.name == null ? "" : a.name.trim();
        return name.isEmpty() ? av : name;
    }

    /** 合并工作组头像磁贴：优先使用工作组自定义图片/文字头像，未配置时回退至当前活跃子号头像 */
    static View createForPool(Context c, int sizePx, float maxTextSp,
                              MergedPoolStore.MergedAccountPool pool, Account fallbackMember) {
        if (pool != null) {
            if (pool.hasImage) {
                Bitmap bmp = AvatarStore.loadPool(c, pool.id);
                if (bmp != null) return image(c, sizePx, bmp);
            }
            if (pool.avatar != null && !pool.avatar.trim().isEmpty()) {
                return text(c, sizePx, maxTextSp, pool.avatar);
            }
        }
        return create(c, sizePx, maxTextSp, fallbackMember);
    }

    /** 圆形头像（底部账号栏）：图片优先，否则文字；与 create 同数据源。 */
    static View createCircular(Context c, int sizePx, float maxTextSp, Account a) {
        Bitmap bmp = a != null && a.hasImage ? AvatarStore.load(c, a.id) : null;
        if (bmp != null) return imageCircular(c, sizePx, bmp);
        return textCircular(c, sizePx, maxTextSp, displayText(a),
                a != null ? (a.id + ":" + a.name) : "");
    }

    /** 合并池总虚拟形象圆形头像：池自定义图片/文字优先，未配置回退活跃成员。 */
    static View createCircularForPool(Context c, int sizePx, float maxTextSp,
                                      MergedPoolStore.MergedAccountPool pool, Account fallbackMember) {
        if (pool != null) {
            if (pool.hasImage) {
                Bitmap bmp = AvatarStore.loadPool(c, pool.id);
                if (bmp != null) return imageCircular(c, sizePx, bmp);
            }
            if (pool.avatar != null && !pool.avatar.trim().isEmpty()) {
                return textCircular(c, sizePx, maxTextSp, pool.avatar, pool.id + ":" + pool.name);
            }
        }
        return createCircular(c, sizePx, maxTextSp, fallbackMember);
    }

    private static final LruCache<String, Integer> COLOR_CACHE = new LruCache<>(64);

    /**
     * 头像主色（选中胶囊背景取色）：图片头像按饱和度加权采样像素平均，
     * 文字头像取首字色块的种子色。结果缓存，头像位图换新对象即失效。
     */
    static int dominantColor(Context c, Account a) {
        Bitmap bmp = a != null && a.hasImage ? AvatarStore.load(c, a.id) : null;
        int fallback = seedColor(a != null ? (a.id + ":" + a.name) : "");
        return bmp != null ? bitmapColor(bmp, fallback) : fallback;
    }

    static int dominantColorForPool(Context c, MergedPoolStore.MergedAccountPool pool,
                                    Account fallbackMember) {
        if (pool != null) {
            if (pool.hasImage) {
                Bitmap bmp = AvatarStore.loadPool(c, pool.id);
                if (bmp != null) return bitmapColor(bmp, seedColor(pool.id + ":" + pool.name));
            }
            if (pool.avatar != null && !pool.avatar.trim().isEmpty()) {
                return seedColor(pool.id + ":" + pool.name);
            }
        }
        return dominantColor(c, fallbackMember);
    }

    static int seedColor(String seed) {
        return AvatarColor.seedColor(seed);
    }

    private static int bitmapColor(Bitmap bmp, int fallback) {
        String key = "bmp:" + System.identityHashCode(bmp);
        Integer hit = COLOR_CACHE.get(key);
        if (hit != null) return hit;
        int w = bmp.getWidth();
        int h = bmp.getHeight();
        int step = Math.max(1, Math.min(w, h) / 32);
        int cols = Math.max(1, w / step);
        int rows = Math.max(1, h / step);
        int[] pixels = new int[cols * rows];
        int i = 0;
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cols; x++) {
                pixels[i++] = bmp.getPixel(Math.min(w - 1, x * step), Math.min(h - 1, y * step));
            }
        }
        int color = AvatarColor.averageColor(pixels, fallback);
        COLOR_CACHE.put(key, color);
        return color;
    }

    /** 彩色圆 + 首字（同 iOS 版未设头像时）；颜色按账号种子稳定分配。 */
    static TextView textCircular(Context c, int sizePx, float maxTextSp, String raw, String seed) {
        TextView t = text(c, sizePx, maxTextSp, limit(raw == null ? "" : raw.trim(), 1));
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(seedColor(seed));
        t.setBackground(bg);
        t.setTextColor(0xFFFFFFFF);
        return t;
    }

    static ImageView imageCircular(Context c, int sizePx, Bitmap bmp) {
        ImageView iv = image(c, sizePx, bmp);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xFFFFFFFF);
        iv.setBackground(bg);
        iv.setClipToOutline(true);
        return iv;
    }

    static TextView text(Context c, int sizePx, float maxTextSp, String raw) {
        TextView t = new TextView(c);
        String s = normalize(raw);
        t.setText(s);
        t.setTypeface(SERIF_BOLD_ITALIC);
        t.setTextColor(c.getColor(R.color.text_primary));
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                fitTextSizePx(c, s, maxTextSp, sizePx));
        t.setSingleLine(true);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackgroundResource(R.drawable.bg_mtile);
        t.setLayoutParams(new ViewGroup.LayoutParams(sizePx, sizePx));
        return t;
    }

    static ImageView image(Context c, int sizePx, Bitmap bmp) {
        ImageView iv = new ImageView(c);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setImageBitmap(bmp);
        // 与 bg_mtile（40dp 圆角 11dp）一致的比例裁圆角，并裁掉透明角
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFFFFFFFF);
        bg.setCornerRadius(sizePx * 0.275f);
        iv.setBackground(bg);
        iv.setClipToOutline(true);
        iv.setLayoutParams(new ViewGroup.LayoutParams(sizePx, sizePx));
        return iv;
    }

    /** 头像文本归一化：去掉首尾空白，按字形（grapheme）截到 2 个，空则回退 "m" */
    static String normalize(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return "m";
        s = limit(s, 2);
        return s.isEmpty() ? "m" : s;
    }

    /** 按字形截断（surrogate pair / 组合字符不劈半），比按 char 截断安全 */
    static String limit(String s, int max) {
        if (s == null || s.isEmpty()) return "";
        BreakIterator it = BreakIterator.getCharacterInstance();
        it.setText(s);
        int end = it.first();
        for (int i = 0; i < max; i++) {
            int next = it.next();
            if (next == BreakIterator.DONE) break;
            end = next;
        }
        return s.substring(0, end);
    }

    /** 使用最终像素字号测量宽高，包含系统字体缩放及 Emoji 的回退字体行高（二分查找 + 结果缓存）。 */
    private static float fitTextSizePx(Context c, String s, float maxTextSp, int sizePx) {
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        String cacheKey = s + "|" + sizePx + "|" + maxTextSp + "|" + dm.density + "|" + dm.scaledDensity;
        Float cached = FIT_CACHE.get(cacheKey);
        if (cached != null) return cached;

        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        p.setTypeface(SERIF_BOLD_ITALIC);
        float maxPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, maxTextSp, dm);
        float budget = sizePx * WIDTH_BUDGET;
        Rect bounds = new Rect();

        float best;
        if (maxPx <= 1f || fits(s, sizePx, maxPx, budget, p, bounds)) {
            best = Math.max(maxPx, 1f);
        } else {
            float lo = 1f;
            float hi = maxPx;
            while (hi - lo > 0.5f) {
                float mid = (lo + hi) * 0.5f;
                if (fits(s, sizePx, mid, budget, p, bounds)) {
                    lo = mid;
                } else {
                    hi = mid;
                }
            }
            best = Math.max(lo, 1f);
        }
        FIT_CACHE.put(cacheKey, best);
        return best;
    }

    private static boolean fits(String s, int sizePx, float px, float budget,
                                TextPaint p, Rect bounds) {
        p.setTextSize(px);
        p.getTextBounds(s, 0, s.length(), bounds);
        if (Math.max(p.measureText(s), bounds.width()) > budget) return false;
        StaticLayout layout = StaticLayout.Builder.obtain(s, 0, s.length(), p,
                        Math.max(1, sizePx))
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setIncludePad(false)
                .setUseLineSpacingFromFallbacks(true)
                .build();
        return layout.getLineCount() == 1 && layout.getHeight() <= budget;
    }
}
