package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartupReloadPolicyTest {

    private static final String URL = "https://example.com/page";

    @Test
    public void notReadyAtStart_thenReady_shouldReloadOriginalTarget() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertTrue(p.isPending());
        assertEquals(URL, p.consumeReloadOnCoreReady());
        assertFalse(p.isPending());
        assertTrue(p.wasReloadUsed());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void hungNoErrorNoFinish_thenReady_shouldReload() {
        // 白屏挂起：无 onMainFrameError，无 onPageFinished
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertEquals(URL, p.consumeReloadOnCoreReady());
    }

    @Test
    public void errorThenErrorPageFinishedNotSuccess_thenReady_shouldReload() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        p.onMainFrameError();
        // WebView 错误页同样触发 onPageFinished（原 URL + errored 标记）
        assertFalse(p.onPageFinished(URL, true));
        assertTrue(p.isPending());
        assertFalse(p.hasSucceeded());
        assertEquals(URL, p.consumeReloadOnCoreReady());
    }

    @Test
    public void successFinished_thenReady_shouldNotReload() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertTrue(p.onPageFinished(URL, false));
        assertTrue(p.hasSucceeded());
        assertFalse(p.isPending());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void readyAtStart_loadThenError_shouldNotBecomePending() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, true);
        assertFalse(p.isPending());
        p.onMainFrameError();
        assertFalse(p.isPending());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void noProxyCoreNeeded_shouldNotReload() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, false, false);
        assertFalse(p.isPending());
        p.onMainFrameError();
        assertFalse(p.isPending());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void reloadOnce_thenErrorThenReadyAgain_shouldNotRepeat() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertEquals(URL, p.consumeReloadOnCoreReady());
        p.onMainFrameError();
        assertFalse(p.onPageFinished(URL, true));
        assertFalse(p.isPending());
        assertNull(p.consumeReloadOnCoreReady());
        p.onMainFrameError();
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void reloadThenSuccess_neverReloadsAgain() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertEquals(URL, p.consumeReloadOnCoreReady());
        assertTrue(p.onPageFinished(URL, false));
        assertTrue(p.hasSucceeded());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void aboutBlankFinished_notSuccess() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertFalse(p.onPageFinished("about:blank", false));
        assertFalse(p.hasSucceeded());
        assertTrue(p.isPending());
        assertEquals(URL, p.consumeReloadOnCoreReady());
    }

    @Test
    public void nullAndEmptyFinished_notSuccess() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertFalse(p.onPageFinished(null, false));
        assertFalse(p.onPageFinished("  ", false));
        assertFalse(p.hasSucceeded());
        assertTrue(p.isPending());
    }

    @Test
    public void redirectToOtherHttpsSuccess_notReload() {
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertTrue(p.onPageFinished("https://login.example.com/", false));
        assertTrue(p.hasSucceeded());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void successThenLaterError_staysSucceeded() {
        // 正常页面之后导航报错：不属于启动期恢复，绝不自动刷新用户页面
        StartupReloadPolicy p = new StartupReloadPolicy(URL, true, false);
        assertTrue(p.onPageFinished(URL, false));
        p.onMainFrameError();
        assertFalse(p.isPending());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void nullBlankOrNonHttpTarget_notPending() {
        assertFalse(new StartupReloadPolicy(null, true, false).isPending());
        assertFalse(new StartupReloadPolicy("   ", true, false).isPending());
        assertFalse(new StartupReloadPolicy("about:blank", true, false).isPending());
        assertNull(new StartupReloadPolicy(
                "file:///android_asset/x.html", true, false).consumeReloadOnCoreReady());
    }
}
