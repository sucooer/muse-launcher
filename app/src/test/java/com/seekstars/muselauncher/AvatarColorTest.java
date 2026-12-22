package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AvatarColorTest {

    @Test
    public void averageColor_whiteBackgroundDoesNotWashOut() {
        int[] pixels = new int[100];
        for (int i = 0; i < 90; i++) pixels[i] = 0xFFFFFFFF;
        for (int i = 90; i < 100; i++) pixels[i] = 0xFFD64545;
        int color = AvatarColor.averageColor(pixels, 0xFF000000);
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        assertTrue("red should dominate, got " + Integer.toHexString(color), r > g + 40);
    }

    @Test
    public void averageColor_noValidPixelsFallsBack() {
        assertEquals(0xFF123456,
                AvatarColor.averageColor(new int[]{0x00FFFFFF, 0x10FF0000}, 0xFF123456));
        assertEquals(0xFF123456, AvatarColor.averageColor(new int[0], 0xFF123456));
    }

    @Test
    public void seedColor_stable() {
        assertEquals(AvatarColor.seedColor("3:主账号"), AvatarColor.seedColor("3:主账号"));
    }
}
