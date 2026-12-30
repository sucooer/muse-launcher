package com.seekstars.muselauncher;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.*;

public class SharedHandoffTest {
    private SharedHandoff request(Object view) {
        SharedHandoff.Target target = new SharedHandoff.Target("workspace", 4L,
                "https://muse.ai/thread/target", view, 7L);
        SharedSpaceStore.ArtifactItem item = new SharedSpaceStore.ArtifactItem("item", "brief.txt",
                "brief.txt", "text/plain", "text", 4L, 3L, "Muse 3", "", 10L);
        return new SharedHandoff(target, Collections.singletonList(item), null).reviewed(
                Collections.singletonMap(item.id, new byte[]{1, 2, 3}));
    }

    private SharedHandoff.Target target(Object view) {
        return new SharedHandoff.Target("workspace", 4L,
                "https://muse.ai/thread/target", view, 7L);
    }

    @Test
    public void pendingExpiresAndCanBeRearmed() {
        Object view = new Object();
        SharedHandoff.Pending pending = new SharedHandoff.Pending();
        SharedHandoff old = request(view);
        assertTrue(pending.arm(old, 100L, 200L));
        assertNull(pending.expire(199L));
        assertTrue(pending.waiting());
        assertSame(old, pending.expire(200L));
        assertFalse(pending.waiting());
        assertFalse(pending.cancel(old));
        SharedHandoff next = request(view);
        assertTrue(pending.arm(next, 201L, 301L));
        assertFalse(pending.cancel(old));
        assertFalse(pending.arm(old, 201L, 301L));
        assertSame(next, pending.take(202L, target(view)));
        assertNull(pending.take(203L, target(view)));
    }

    @Test
    public void pendingRequiresExactDestinationAndExposesRejectedDraftForCleanup() {
        Object view = new Object();
        SharedHandoff.Pending pending = new SharedHandoff.Pending();
        SharedHandoff request = request(view);
        assertTrue(pending.arm(request, 0L, 50L));
        assertNull(pending.take(1L, new SharedHandoff.Target("workspace", 5L,
                "https://muse.ai/thread/target", view, 7L)));
        assertSame(request, pending.clear());
        assertFalse(pending.waiting());
    }

    @Test
    public void pageChangesAndRecreationNeverResumeAPreviousBatch() {
        Object view = new Object();
        SharedHandoff.Pending pending = new SharedHandoff.Pending();
        SharedHandoff original = request(view);
        String url = original.target.pageUrl;
        for (SharedHandoff.Target other : new SharedHandoff.Target[]{
                new SharedHandoff.Target("other", 4L, url, view, 7L),
                new SharedHandoff.Target("workspace", 4L, url + "2", view, 7L),
                new SharedHandoff.Target("workspace", 4L, url + "?chat=2", view, 7L),
                new SharedHandoff.Target("workspace", 4L, url, new Object(), 7L),
                new SharedHandoff.Target("workspace", 4L, url, view, 8L)}) {
            assertTrue(pending.arm(original, 0, 45000));
            assertNull(pending.take(1, other));
            assertSame(original, pending.clear());
            assertFalse(pending.waiting());
        }
        assertTrue(pending.arm(original, 0, 45000));
        assertNull(pending.take(45000, original.target));
        assertSame(original, pending.expire(45000));
        assertTrue(pending.arm(original, 50000, 95000));
        assertSame(original, pending.clear());
        assertNull(pending.take(50001, original.target));
        assertNull(new SharedHandoff.Pending().take(50001, original.target));
    }

    @Test
    public void sourceTaskRetainsTheReviewedSnapshotAndBatch() {
        SharedHandoff reviewed = request(new Object());
        SharedHandoff linked = reviewed.withSourceTask("3:https://muse.ai/chat/source");
        assertEquals(reviewed.batchId, linked.batchId);
        assertEquals("3:https://muse.ai/chat/source", linked.sourceTaskKey);
        assertSame(reviewed.target, linked.target);
        linked.digestFor("item")[0] = 0;
        assertEquals(1, linked.digestFor("item")[0]);
        assertThrows(UnsupportedOperationException.class, linked.items::clear);
        SharedHandoff unreviewed = new SharedHandoff(linked.target, linked.items, null);
        assertFalse(new SharedHandoff.Pending().arm(unreviewed, 0, 45000));
    }

    @Test
    public void destinationsMustBeSpecificMuseConversations() {
        Object view = new Object();
        for (String route : new String[]{"chat", "thread", "space"}) {
            String url = "https://muse.ai/" + route + "/one-a_2";
            assertEquals(url, new SharedHandoff.Target("workspace", 4, url, view, 1).chatUrl);
        }
        assertTrue(new SharedHandoff.Target("workspace", 4L, "https://muse.ai/", view, 1L)
                .chatUrl.isEmpty());
        assertTrue(new SharedHandoff.Target("workspace", 4L, "https://muse.ai/thread/target", view, 1L)
                .chatUrl.contains("/thread/target"));
        assertTrue(new SharedHandoff.Target("workspace", 4L, "http://muse.ai/thread/target", view, 1L)
                .chatUrl.isEmpty());
        assertTrue(new SharedHandoff.Target("workspace", 4L, "https://muse.ai/thread/new", view, 1L)
                .chatUrl.isEmpty());
        assertTrue(new SharedHandoff.Target("workspace", 4L, "https://evil.example/thread/target", view, 1L)
                .chatUrl.isEmpty());
    }
}
