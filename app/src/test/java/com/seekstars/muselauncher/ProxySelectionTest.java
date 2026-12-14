package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** ProxySelection 纯决策：账号 > 全局 > 直连，VPN 模式保持全局，失败不回退。 */
public class ProxySelectionTest {

    private static final String ACC = "vless://account.example.com:443";
    private static final String GLB = "socks5://global.example.com:1080";

    @Test
    public void bothPresentPicksAccount() {
        ProxySelection.Decision d = ProxySelection.resolve(ACC, GLB, false);
        assertEquals("account", d.source);
        assertEquals(ACC, d.link);
        assertFalse(d.accountIgnoredForVpn);
    }

    @Test
    public void onlyGlobalPicksGlobal() {
        ProxySelection.Decision d = ProxySelection.resolve("", GLB, false);
        assertEquals("global", d.source);
        assertEquals(GLB, d.link);
        assertFalse(d.accountIgnoredForVpn);
    }

    @Test
    public void onlyAccountPicksAccount() {
        ProxySelection.Decision d = ProxySelection.resolve(ACC, null, false);
        assertEquals("account", d.source);
        assertEquals(ACC, d.link);
    }

    @Test
    public void emptyNullBlankIsDirect() {
        for (String a : new String[]{null, "", "   "}) {
            for (String g : new String[]{null, "", "  "}) {
                ProxySelection.Decision d = ProxySelection.resolve(a, g, false);
                assertEquals("direct", d.source);
                assertEquals("", d.link);
                assertFalse(d.accountIgnoredForVpn);
            }
        }
    }

    @Test
    public void vpnModeKeepsGlobalAndFlagsIgnoredAccount() {
        ProxySelection.Decision d = ProxySelection.resolve(ACC, GLB, true);
        assertEquals("global", d.source);
        assertEquals(GLB, d.link);
        assertTrue(d.accountIgnoredForVpn);
    }

    @Test
    public void vpnModeSameLinkNotFlagged() {
        ProxySelection.Decision d = ProxySelection.resolve(GLB, GLB, true);
        assertEquals("global", d.source);
        assertFalse(d.accountIgnoredForVpn);
    }

    @Test
    public void vpnModeGlobalEmptyFallsBackToAccount() {
        // 无全局链接 VPN 跑不起来；清空全局时 running 标志可能滞后，不能挡账号
        ProxySelection.Decision d = ProxySelection.resolve(ACC, "  ", true);
        assertEquals("account", d.source);
        assertEquals(ACC, d.link);
        assertFalse(d.accountIgnoredForVpn);
    }

    @Test
    public void trimsLinks() {
        assertEquals(ACC, ProxySelection.resolve("  " + ACC + " ", " " + GLB, false).link);
        assertEquals(GLB, ProxySelection.resolve("", "  " + GLB + "  ", false).link);
    }

    @Test
    public void usesCoreBySource() {
        ProxySelection.Decision acc = ProxySelection.resolve(ACC, "", false);
        ProxySelection.Decision glb = ProxySelection.resolve("", GLB, false);
        ProxySelection.Decision dir = ProxySelection.resolve("", "", false);
        assertTrue(ProxySelection.usesCore(acc, true));   // 账号 needsCore 走核心
        assertFalse(ProxySelection.usesCore(acc, false)); // 账号无认证直连原样
        assertTrue(ProxySelection.usesCore(glb, false));  // 全局一律核心
        assertTrue(ProxySelection.usesCore(glb, true));
        assertFalse(ProxySelection.usesCore(dir, true));
    }

    @Test
    public void accountCoreFailureNeverFallsBack() {
        // 决策层不接收「核心失败」：账号核心起不来，重复决策仍选账号且仍走
        // 核心本机口（调用方 fail-closed 返回本机口），绝不改选全局/直连
        ProxySelection.Decision a = ProxySelection.resolve(ACC, GLB, false);
        ProxySelection.Decision b = ProxySelection.resolve(ACC, GLB, false);
        assertEquals("account", a.source);
        assertEquals(a.source, b.source);
        assertEquals(a.link, b.link);
        assertTrue(ProxySelection.usesCore(a, true));
    }
}
