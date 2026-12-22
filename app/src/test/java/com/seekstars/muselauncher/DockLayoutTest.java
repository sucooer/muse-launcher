package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Dock 尺寸求解（px 精确）：一屏刚好 5 个、第六个不露边，选中居中。
 * viewport = 屏宽 - Dock 左右 margin 24dp（容器左右 padding 为 0）。
 */
public class DockLayoutTest {

    private static int viewport(int screenDp, float density) {
        return Math.round((screenDp - 24) * density);
    }

    @Test
    public void fiveItemsExactlyFillViewportAcrossScreensAndDensities() {
        float[] densities = {2f, 2.625f, 3f, 3.5f};
        int[] screens = {320, 360, 393, 412, 480, 600};
        for (float d : densities) {
            for (int s : screens) {
                int vp = viewport(s, d);
                DockLayout.Metrics m = DockLayout.compute(vp, 8, Math.round(52 * d), d);
                assertEquals("screen " + s + " density " + d
                        + " total " + m.totalPx + " viewport " + vp, vp, m.totalPx);
                assertEquals(4 * m.inactivePx + m.activePx, m.totalPx);
            }
        }
    }

    @Test
    public void centeredActiveShowsExactlyFiveNoSixthPeek() {
        float d = 3f;
        int vp = viewport(360, d);
        DockLayout.Metrics m = DockLayout.compute(vp, 10, Math.round(52 * d), d);
        // 选中第 3 个（index 2）居中：视口恰好框住 index 0..4
        int scroll = DockLayout.centerScrollPx(2, m, vp);
        int firstLeft = -scroll;
        int sixthLeft = 2 * m.inactivePx + m.activePx
                + 2 * m.inactivePx - scroll;
        assertEquals(0, firstLeft);
        assertEquals(vp, sixthLeft);
    }

    @Test
    public void noSpacerBlankAtEdges() {
        float d = 2.625f;
        int vp = viewport(412, d);
        DockLayout.Metrics m = DockLayout.compute(vp, 8, Math.round(60 * d), d);
        assertEquals(0, m.spacerPx);
        // 第一个选中：滚动量 0，第一个账号贴左、无空白，视口恰好 5 个
        assertEquals(0, DockLayout.centerScrollPx(0, m, vp));
        assertEquals(vp, m.activePx + 4 * m.inactivePx);
        // 最后一个选中：居中目标不超过内容可滚范围（调用方再钳制）
        int contentPx = m.activePx + 7 * m.inactivePx + 2 * m.inactivePx;
        int scrollLast = Math.min(contentPx - vp,
                DockLayout.centerScrollPx(7, m, vp));
        assertTrue(scrollLast >= 0 && scrollLast <= contentPx - vp);
        // 钳制后内容右缘贴视口右缘，右侧无空白
        assertEquals(vp, contentPx - scrollLast);
    }

    @Test
    public void wideScreenCapsAvatarAndTextButStillExact() {
        float d = 2f;
        int vp = viewport(600, d);
        DockLayout.Metrics m = DockLayout.compute(vp, 8, Math.round(52 * d), d);
        assertEquals(Math.round(40 * d), m.avatarPx);
        assertTrue(m.textPx <= Math.round(88 * d) + 3);
        assertEquals(vp, m.totalPx);
    }

    @Test
    public void smallScreenShrinksButFitsFive() {
        float d = 3f;
        for (int screen : new int[]{320, 300, 280}) {
            int vp = viewport(screen, d);
            DockLayout.Metrics m = DockLayout.compute(vp, 6, Math.round(70 * d), d);
            assertEquals("screen " + screen, vp, m.totalPx);
            assertTrue(m.avatarPx >= Math.round(20 * d));
        }
    }

    @Test
    public void longNameTextTruncatesWithinBudget() {
        float d = 3f;
        int vp = viewport(360, d);
        DockLayout.Metrics m = DockLayout.compute(vp, 5, Math.round(200 * d), d);
        assertTrue(m.textPx <= Math.round(88 * d) + 3);
        assertEquals(vp, m.totalPx);
    }

    @Test
    public void fewerAccountsUseSameFiveModel() {
        float d = 3f;
        int vp = viewport(360, d);
        DockLayout.Metrics m = DockLayout.compute(vp, 3, Math.round(52 * d), d);
        assertEquals(5, m.fitCount);
        assertEquals(vp, m.totalPx);
    }
}
