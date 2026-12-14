package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StartupGuardTest {

    @Test
    public void legacyUpgradeHealsAndClearsFullscreen() {
        StartupGuard.Plan p = StartupGuard.decide(0L, 14L, 0, true, true);
        assertTrue(p.firstRunOfVersion);
        assertTrue(p.healedLegacyState);
        assertTrue(p.clearPersistedFullscreen);
        assertFalse(p.restoreFullscreen);
        assertFalse(p.safeMode);
        assertTrue(p.autoStartProxy);
        assertTrue(p.scanPluginsAtStartup);
        assertEquals(1, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void freshInstallNotHealed() {
        StartupGuard.Plan p = StartupGuard.decide(0L, 14L, 0, false, false);
        assertTrue(p.firstRunOfVersion);
        assertFalse(p.healedLegacyState);
        assertFalse(p.clearPersistedFullscreen);
        assertFalse(p.restoreFullscreen);
        assertFalse(p.safeMode);
        assertTrue(p.autoStartProxy);
        assertTrue(p.scanPluginsAtStartup);
        assertEquals(1, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void normalSameVersionRestoresFullscreen() {
        StartupGuard.Plan p = StartupGuard.decide(14L, 14L, 0, true, true);
        assertFalse(p.firstRunOfVersion);
        assertFalse(p.healedLegacyState);
        assertTrue(p.restoreFullscreen);
        assertFalse(p.clearPersistedFullscreen);
        assertFalse(p.safeMode);
        assertTrue(p.autoStartProxy);
        assertTrue(p.scanPluginsAtStartup);
        assertEquals(1, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void oneIncompleteStillNormal() {
        StartupGuard.Plan p = StartupGuard.decide(14L, 14L, 1, true, true);
        assertFalse(p.firstRunOfVersion);
        assertFalse(p.safeMode);
        assertTrue(p.restoreFullscreen);
        assertFalse(p.clearPersistedFullscreen);
        assertTrue(p.autoStartProxy);
        assertTrue(p.scanPluginsAtStartup);
        assertEquals(2, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void twoIncompleteEntersSafeMode() {
        StartupGuard.Plan p = StartupGuard.decide(14L, 14L, 2, true, true);
        assertFalse(p.firstRunOfVersion);
        assertTrue(p.safeMode);
        assertFalse(p.autoStartProxy);
        assertFalse(p.scanPluginsAtStartup);
        assertFalse(p.restoreFullscreen);
        assertTrue(p.clearPersistedFullscreen);
        assertEquals(3, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void safeModeStreakKeepsCountingButCapped() {
        StartupGuard.Plan p = StartupGuard.decide(14L, 14L, 98, false, true);
        assertTrue(p.safeMode);
        assertEquals(99, p.streakToPersist);

        StartupGuard.Plan p2 = StartupGuard.decide(14L, 14L, 500, false, true);
        assertTrue(p2.safeMode);
        assertEquals(99, p2.streakToPersist);
    }

    @Test
    public void versionChangeResetsBigStreak() {
        StartupGuard.Plan p = StartupGuard.decide(13L, 14L, 9, true, true);
        assertTrue(p.firstRunOfVersion);
        assertTrue(p.healedLegacyState);
        assertFalse(p.safeMode);
        assertFalse(p.restoreFullscreen);
        assertTrue(p.clearPersistedFullscreen);
        assertTrue(p.autoStartProxy);
        assertTrue(p.scanPluginsAtStartup);
        assertEquals(1, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void negativeStreakSanitized() {
        StartupGuard.Plan p = StartupGuard.decide(14L, 14L, -5, false, true);
        assertFalse(p.safeMode);
        assertFalse(p.firstRunOfVersion);
        assertEquals(1, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);
    }

    @Test
    public void downgradeIsAlsoFirstRun() {
        StartupGuard.Plan p = StartupGuard.decide(14L, 13L, 0, true, true);
        assertTrue(p.firstRunOfVersion);
        assertTrue(p.healedLegacyState);
        assertFalse(p.safeMode);
        assertFalse(p.restoreFullscreen);
        assertTrue(p.clearPersistedFullscreen);
        assertEquals(1, p.streakToPersist);
        assertEquals(13L, p.versionToPersist);
    }

    @Test
    public void nonPositiveCurrentVersionTreatedAsNoVersionChange() {
        // currentVersionCode <= 0 时视作无版本变化，走正常/安全模式路径。
        StartupGuard.Plan p = StartupGuard.decide(14L, 0L, 0, false, true);
        assertFalse(p.firstRunOfVersion);
        assertFalse(p.safeMode);
        assertEquals(1, p.streakToPersist);
        assertEquals(14L, p.versionToPersist);

        StartupGuard.Plan p2 = StartupGuard.decide(14L, 0L, 2, true, true);
        assertFalse(p2.firstRunOfVersion);
        assertTrue(p2.safeMode);
        assertEquals(3, p2.streakToPersist);
        assertEquals(14L, p2.versionToPersist);
    }

    @Test
    public void successfulStartupResetsStreak() {
        assertEquals(0, StartupGuard.streakAfterSuccessfulStartup());
    }
}
