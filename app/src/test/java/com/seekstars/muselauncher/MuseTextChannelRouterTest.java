package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

public class MuseTextChannelRouterTest {

    @Test
    public void crossAccountRunsInParallel_sameAccountSerializesFifo() {
        MuseTextChannelRouter router = new MuseTextChannelRouter();

        MuseTextChannelRouter.EnqueueResult r1 = router.enqueue(
                new MuseTextChannelRouter.Request("req_a1", 10L, "p1", false, "<<<END>>>", "plugin:tavern", 100L));
        MuseTextChannelRouter.EnqueueResult r2 = router.enqueue(
                new MuseTextChannelRouter.Request("req_b1", 20L, "p2", true, "<<<END>>>", "plugin:tavern", 101L));
        MuseTextChannelRouter.EnqueueResult r3 = router.enqueue(
                new MuseTextChannelRouter.Request("req_a2", 10L, "p3", false, "", "plugin:tavern", 102L));

        assertTrue(r1.accepted && r1.startNow);
        assertTrue(r2.accepted && r2.startNow);
        assertTrue(r3.accepted && !r3.startNow);
        assertEquals(1, r3.queueDepth);
        assertTrue(router.isActiveRequest(10L, "req_a1"));
        assertTrue(router.isActiveRequest(20L, "req_b1"));
        assertFalse(router.isActiveRequest(10L, "req_a2"));
        assertEquals(3, router.getTotalInFlightCount());

        // Complete req_a1 -> req_a2 automatically promoted while req_b1 stays untouched
        MuseTextChannelRouter.CompleteResult comp = router.complete(10L, "req_a1");
        assertNotNull(comp.finished);
        assertEquals("req_a1", comp.finished.requestId);
        assertNotNull(comp.nextToStart);
        assertEquals("req_a2", comp.nextToStart.requestId);
        assertTrue(router.isActiveRequest(10L, "req_a2"));
        assertTrue(router.isActiveRequest(20L, "req_b1"));

        MuseTextChannelRouter.CompleteResult comp2 = router.complete(10L, "req_a2");
        assertNull(comp2.nextToStart);
        assertFalse(router.hasActiveOrQueued(10L));
        assertTrue(router.hasActiveOrQueued(20L));
    }

    @Test
    public void cancelRequest_promotesNextQueuedWithoutAffectingOtherAccounts() {
        MuseTextChannelRouter router = new MuseTextChannelRouter();
        router.enqueue(new MuseTextChannelRouter.Request("r1", 1L, "a", false, "", "p1", 1L));
        router.enqueue(new MuseTextChannelRouter.Request("r2", 1L, "b", false, "", "p1", 2L));
        router.enqueue(new MuseTextChannelRouter.Request("r3", 2L, "c", false, "", "p1", 3L));

        MuseTextChannelRouter.CancelResult c = router.cancelRequest("r1");
        assertTrue(c.wasActive);
        assertNotNull(c.cancelled);
        assertEquals("r1", c.cancelled.requestId);
        assertNotNull(c.nextToStart);
        assertEquals("r2", c.nextToStart.requestId);
        assertTrue(router.isActiveRequest(1L, "r2"));
        assertTrue(router.isActiveRequest(2L, "r3"));

        MuseTextChannelRouter.CancelResult cQueue = router.cancelRequest("nonexistent");
        assertNull(cQueue.cancelled);
    }

    @Test
    public void cancelOwner_releasesOnlyThatOwnerAndPromotesOtherOwners() {
        MuseTextChannelRouter router = new MuseTextChannelRouter();
        router.pinAccounts("plugin:tavern", Arrays.asList(10L, 20L, 30L));
        router.pinAccounts("internal:bot", Collections.singletonList(20L));

        router.enqueue(new MuseTextChannelRouter.Request("t1", 10L, "hi", false, "", "plugin:tavern", 1L));
        router.enqueue(new MuseTextChannelRouter.Request("b1", 10L, "internal", false, "", "internal:bot", 2L));
        router.enqueue(new MuseTextChannelRouter.Request("t2", 30L, "hi3", false, "", "plugin:tavern", 3L));

        Set<Long> protBefore = router.getProtectedAccountIds();
        assertTrue(protBefore.contains(10L));
        assertTrue(protBefore.contains(20L));
        assertTrue(protBefore.contains(30L));

        MuseTextChannelRouter.BulkCancelResult res = router.cancelOwner("plugin:tavern");
        assertEquals(2, res.cancelledRequests.size());
        assertTrue(res.stoppedActiveAccounts.contains(10L));
        assertTrue(res.stoppedActiveAccounts.contains(30L));
        assertEquals(1, res.nextToStart.size());
        assertEquals("b1", res.nextToStart.get(0).requestId);

        assertTrue(router.isActiveRequest(10L, "b1"));
        assertTrue(router.isProtected(10L));
        assertTrue(router.isProtected(20L));
        assertFalse(router.isProtected(30L));
    }

    @Test
    public void rejectsInvalidOrDuplicateRequests() {
        MuseTextChannelRouter router = new MuseTextChannelRouter();
        assertFalse(router.enqueue(new MuseTextChannelRouter.Request("", 1L, "x", false, "", "o", 1L)).accepted);
        assertFalse(router.enqueue(new MuseTextChannelRouter.Request("r1", 0L, "x", false, "", "o", 1L)).accepted);
        assertTrue(router.enqueue(new MuseTextChannelRouter.Request("r1", 1L, "x", false, "", "o", 1L)).accepted);
        assertFalse(router.enqueue(new MuseTextChannelRouter.Request("r1", 2L, "y", false, "", "o", 2L)).accepted);
    }

    @Test
    public void sideChatUrlHelpers_rejectMainChatAndNonMuseDomains() {
        assertTrue(MuseTextChannelRouter.isSideChatUrl("https://muse.ai/thread/new"));
        assertTrue(MuseTextChannelRouter.isSideChatUrl("https://muse.ai/thread/new/"));
        assertTrue(MuseTextChannelRouter.isSideChatUrl("https://muse.ai/thread/abc123?from=1"));
        assertTrue(MuseTextChannelRouter.isNewSideChatDraftUrl("https://muse.ai/thread/new"));
        assertTrue(MuseTextChannelRouter.isNewSideChatDraftUrl("https://muse.ai/thread/new/"));

        assertFalse(MuseTextChannelRouter.isNewSideChatDraftUrl("https://muse.ai/thread/abc123"));
        assertFalse(MuseTextChannelRouter.isSideChatUrl("https://muse.ai/"));
        assertFalse(MuseTextChannelRouter.isSideChatUrl("https://muse.ai/thread/"));
        assertFalse(MuseTextChannelRouter.isSideChatUrl("https://evil.com/thread/new"));
        assertFalse(MuseTextChannelRouter.isSideChatUrl(null));
    }
}
