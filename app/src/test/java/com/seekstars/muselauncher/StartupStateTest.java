package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 旧版本坏状态自愈的持久化层：只清全屏，账号/代理配置原样保留 */
public class StartupStateTest {

    @Test
    public void legacyUpgradeClearsFullscreenOnly() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        // 模拟 1.7.1 留下的数据：有账号、全屏开着、全局代理填了，
        // 但没有 last_seen_version_code / incomplete_startup_streak 两个键
        AccountsStore old = new AccountsStore(kv);
        Account a = old.addDefault("socks5://127.0.0.1:1080");
        old.setFullscreen(true);
        old.setGlobalProxy("socks5://127.0.0.1:1080");
        old.setGlobalProxyVpn(true);

        AccountsStore store = new AccountsStore(kv);
        assertEquals(0L, store.getLastSeenVersionCode());
        assertEquals(0, store.getIncompleteStartupStreak());
        StartupGuard.Plan plan = StartupGuard.decide(store.getLastSeenVersionCode(), 14L,
                store.getIncompleteStartupStreak(), store.isFullscreen(),
                !store.all().isEmpty());
        assertTrue(plan.healedLegacyState);
        store.saveStartupState(plan.versionToPersist, plan.streakToPersist,
                plan.clearPersistedFullscreen);

        AccountsStore after = new AccountsStore(kv);
        assertFalse(after.isFullscreen());
        assertEquals(14L, after.getLastSeenVersionCode());
        assertEquals(1, after.getIncompleteStartupStreak());
        assertEquals(1, after.all().size());
        assertEquals(a.id, after.getCurrentId());
        assertEquals("socks5://127.0.0.1:1080", after.findById(a.id).proxy);
        assertEquals("socks5://127.0.0.1:1080", after.getGlobalProxy());
        assertTrue(after.isGlobalProxyVpn());

        after.markStartupCompleted();
        assertEquals(0, new AccountsStore(kv).getIncompleteStartupStreak());
        assertFalse(new AccountsStore(kv).isFullscreen());
    }

    @Test
    public void incompleteStreakReachesSafeModeAcrossRestarts() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore s = new AccountsStore(kv);
        s.addDefault();
        // 第一次（升级自愈）没走到首帧
        StartupGuard.Plan p1 = StartupGuard.decide(s.getLastSeenVersionCode(), 14L,
                s.getIncompleteStartupStreak(), s.isFullscreen(), true);
        s.saveStartupState(p1.versionToPersist, p1.streakToPersist, p1.clearPersistedFullscreen);
        // 第二次仍正常尝试，又没走到首帧
        s = new AccountsStore(kv);
        StartupGuard.Plan p2 = StartupGuard.decide(s.getLastSeenVersionCode(), 14L,
                s.getIncompleteStartupStreak(), s.isFullscreen(), true);
        assertFalse(p2.safeMode);
        s.saveStartupState(p2.versionToPersist, p2.streakToPersist, p2.clearPersistedFullscreen);
        // 第三次进安全阀：不自动代理、不扫插件、不恢复全屏
        s = new AccountsStore(kv);
        s.setFullscreen(true);
        StartupGuard.Plan p3 = StartupGuard.decide(s.getLastSeenVersionCode(), 14L,
                s.getIncompleteStartupStreak(), s.isFullscreen(), true);
        assertTrue(p3.safeMode);
        assertFalse(p3.autoStartProxy);
        assertFalse(p3.scanPluginsAtStartup);
        assertTrue(p3.clearPersistedFullscreen);
    }
}
