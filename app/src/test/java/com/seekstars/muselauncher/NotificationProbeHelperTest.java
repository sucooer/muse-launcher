package com.seekstars.muselauncher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NotificationProbeHelperTest {

    @Test
    public void parseTitleUnreadCount_parsesAsciiAndFullwidthParens() {
        assertEquals(0, NotificationProbeHelper.parseTitleUnreadCount(null));
        assertEquals(0, NotificationProbeHelper.parseTitleUnreadCount(""));
        assertEquals(0, NotificationProbeHelper.parseTitleUnreadCount("Chat — Kavi"));
        assertEquals(1, NotificationProbeHelper.parseTitleUnreadCount("(1) Chat — Kavi"));
        assertEquals(12, NotificationProbeHelper.parseTitleUnreadCount("  (12) 聊天 — Kavi"));
        assertEquals(3, NotificationProbeHelper.parseTitleUnreadCount("（3）Muse"));
        assertEquals(0, NotificationProbeHelper.parseTitleUnreadCount("Muse (2)"));
    }

    @Test
    public void shouldNotify_onlyWhenEnabledAndBackgroundOrOtherAccount() {
        assertFalse(NotificationProbeHelper.shouldNotify(false, true, 10L, 10L));
        assertFalse(NotificationProbeHelper.shouldNotify(true, false, 10L, 10L));
        assertTrue(NotificationProbeHelper.shouldNotify(true, true, 10L, 10L));
        assertTrue(NotificationProbeHelper.shouldNotify(true, false, 20L, 10L));
        assertFalse(NotificationProbeHelper.shouldNotify(true, true, -1L, 10L));
    }

    @Test
    public void parseEventJson_validatesSchemaAndClampsFields() {
        assertNull(NotificationProbeHelper.parseEventJson(null));
        assertNull(NotificationProbeHelper.parseEventJson("{}"));
        assertNull(NotificationProbeHelper.parseEventJson("{\"__museNotify\":true,\"type\":\"unknown\"}"));

        NotificationProbeHelper.ParsedNotifyEvent ev = NotificationProbeHelper.parseEventJson(
                "{\"__museNotify\":true,\"type\":\"message\",\"count\":2,\"title\":\"Kavi\",\"summary\":\"Task finished!\",\"url\":\"https://muse.ai/thread/123\"}");
        assertNotNull(ev);
        assertEquals(NotificationProbeHelper.TYPE_MESSAGE, ev.type);
        assertEquals(2, ev.count);
        assertEquals("Kavi", ev.title);
        assertEquals("Task finished!", ev.summary);
        assertEquals("https://muse.ai/thread/123", ev.url);
    }

    @Test
    public void notificationThrottle_enforcesCooldownAndFingerprintDedup() {
        NotificationProbeHelper.NotificationThrottle throttle =
                new NotificationProbeHelper.NotificationThrottle(8_000L, 20_000L);
        assertTrue(throttle.tryAcquire(1L, "message", "hello", 10_000L));
        // Within cooldown (8s): blocked even with different fingerprint
        assertFalse(throttle.tryAcquire(1L, "message", "world", 15_000L));
        // Different account is independent
        assertTrue(throttle.tryAcquire(2L, "message", "hello", 15_000L));
        // After cooldown (8s), same fingerprint still blocked within dedup window (20s)
        assertFalse(throttle.tryAcquire(1L, "message", "hello", 25_000L));
        // Different fingerprint after cooldown succeeds
        assertTrue(throttle.tryAcquire(1L, "message", "new reply", 25_000L));
        // Reset account clears throttle state
        throttle.resetAccount(1L);
        assertTrue(throttle.tryAcquire(1L, "message", "new reply", 26_000L));
    }

    @Test
    public void scriptBuilders_produceSelfContainedProbe() {
        String start = NotificationProbeHelper.buildSyncScript(true);
        String stop = NotificationProbeHelper.buildSyncScript(false);
        assertTrue(start.contains("__museNotifyProbe"));
        assertTrue(start.contains("MuseNotify.onNotifyEvent"));
        assertTrue(start.contains("egress.approvals"));
        assertTrue(start.contains("hatch-side-chat-unread-indicator"));
        assertTrue(stop.contains("__museNotifyProbe.stop()"));
        assertFalse(stop.contains("__museNotifyProbe.start()"));
    }
}
