package com.seekstars.muselauncher;

/**
 * 底部 Dock 尺寸求解（纯逻辑，可单测），全部以 px 计、精确到像素。
 *
 * 目标：一屏刚好完整装下 5 个条目（含选中展开胶囊），第 6 个一点边都不露。
 * 旧版按 dp 求解再逐项 dp() 换算，各项舍入累积、且头像/文字封顶后剩余宽度
 * 没人吸收，5 个总宽小于视口，第六个就露一条边进来。新版直接在 px 域求解：
 *   4 * inactivePx + activePx == viewportPx   （精确相等，不多不少）
 * 头像封顶后多出的宽度分给未选中条目做间距（内容居中），文字宽吸收余数，
 * 所以任意屏宽/密度下等式都成立。
 *
 * 居中：内容两端各加 spacerPx = (viewportPx - activePx) / 2 的空白，
 * 选中条目居中时视口恰好框住 [选中-2 .. 选中+2] 五个条目（首尾账号则
 * 一侧是 spacer 空白、另一侧第三个邻居恰好贴边不露），首尾也能真正居中。
 *
 * 条目宽度模型（与 MainActivity.makeBottomAccountItem 一一对应，含左右 margin）：
 *   未选中 = avatar + inactiveRingExtra + 2*inactivePad + 2*margin (+ 宽屏间距)
 *   选中   = avatar + activeRingExtra + activePadL + activePadR + textMargin
 *            + text + 2*margin
 */
final class DockLayout {

    static final int FIT_COUNT = 5;

    static final class Metrics {
        final int avatarPx;
        final int textPx;
        final int inactivePx;
        final int activePx;
        final int totalPx;
        final int spacerPx;
        final int fitCount;
        // 条目内部几何（px），MainActivity 构建条目时直接用，保证与模型一致
        final int marginPx;
        final int inactivePadPx;
        final int inactiveRingExtraPx;
        final int activePadLeftPx;
        final int activePadRightPx;
        final int activeRingExtraPx;
        final int textMarginPx;
        final int activeAvatarPx;

        Metrics(int avatarPx, int textPx, int inactivePx, int activePx,
                int viewportPx, float density) {
            this.avatarPx = avatarPx;
            this.textPx = textPx;
            this.inactivePx = inactivePx;
            this.activePx = activePx;
            this.fitCount = FIT_COUNT;
            this.totalPx = (FIT_COUNT - 1) * inactivePx + activePx;
            this.spacerPx = Math.max(0, (viewportPx - activePx) / 2);
            this.marginPx = px(2, density);
            this.inactivePadPx = px(2, density);
            this.inactiveRingExtraPx = px(4, density);
            this.activePadLeftPx = px(4, density);
            this.activePadRightPx = px(10, density);
            this.activeRingExtraPx = px(2, density);
            this.textMarginPx = px(6, density);
            this.activeAvatarPx = avatarPx - px(4, density);
        }
    }

    private DockLayout() {
    }

    private static int px(int dp, float density) {
        return Math.round(dp * density);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /**
     * @param viewportPx   Dock 横滚视口实际宽度 px（容器左右 padding 为 0）
     * @param accountCount 账号/池条目数（尺寸始终按 5 个模型求解，少于 5 个不放大）
     * @param textPrefPx   名字/剩% 实测偏好宽 px
     * @param density      屏幕密度
     */
    static Metrics compute(int viewportPx, int accountCount, int textPrefPx, float density) {
        int margin = px(2, density);
        int extraInactive = 2 * margin + 2 * px(2, density) + px(4, density);
        int extraActive = 2 * margin + px(4, density) + px(10, density)
                + px(2, density) + px(6, density);
        // 5*avatar + text = budget
        int budget = viewportPx - (FIT_COUNT - 1) * extraInactive - extraActive;

        int textPref = clamp(textPrefPx, px(52, density), px(88, density));
        int avatar = clamp(Math.floorDiv(budget - textPref, FIT_COUNT),
                px(24, density), px(40, density));
        int text = budget - FIT_COUNT * avatar;
        if (text < px(40, density)) {
            // 窄屏：头像降到绝对下限也要先保文字可读、5 个装下
            avatar = clamp(Math.floorDiv(budget - px(40, density), FIT_COUNT),
                    px(20, density), px(40, density));
            text = budget - FIT_COUNT * avatar;
        }

        int inactiveExtra = 0;
        if (text > px(88, density)) {
            // 宽屏：头像与文字都封顶后剩余宽度分给未选中条目做间距，
            // 余数（<4px）并入文字宽，保证总宽与视口精确相等、第六个不露边
            text = px(88, density);
            int baseTotal = (FIT_COUNT - 1) * (avatar + extraInactive)
                    + (avatar + extraActive + text);
            int leftover = viewportPx - baseTotal;
            inactiveExtra = leftover / (FIT_COUNT - 1);
            text += leftover - inactiveExtra * (FIT_COUNT - 1);
        }
        if (text < px(32, density)) {
            // 极窄屏保文字下限，允许总宽超过视口横滚（第六个仍不会露边）
            text = px(32, density);
        }

        int inactive = avatar + extraInactive + inactiveExtra;
        int active = avatar + extraActive + text;
        return new Metrics(avatar, text, inactive, active, viewportPx, density);
    }

    /** 选中条目居中时的目标滚动量 px（index 为条目序号，spacer 在内容最前）。 */
    static int centerScrollPx(int index, Metrics m, int viewportPx) {
        int target = m.spacerPx + index * m.inactivePx + m.activePx / 2 - viewportPx / 2;
        return Math.max(0, target);
    }
}
