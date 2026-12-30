package com.seekstars.muselauncher;

import com.seekstars.muselauncher.NativeApprovalClient.Reply;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeApprovalClientTest {
    private long now;
    private boolean background = true;
    private final List<String> tasks = new ArrayList<>();
    private final NativeApprovalClient client = new NativeApprovalClient(() -> now, Runnable::run,
            id -> background, (id, event) -> tasks.add(id + ":" + event.type));

    private static final class Route implements NativeApprovalClient.Grant {
        final long id;
        String target;
        boolean authorized = true;
        boolean targetUnavailable, authorizationUnavailable;
        int targetReads;
        int opens, closes, reads;
        final List<String> writes = new ArrayList<>();
        Consumer<Reply> events, reply;

        Route(long id) {
            this.id = id;
            target = "account-" + id;
        }

        @Override public long accountId() { return id; }
        @Override public String targetKey() {
            targetReads++;
            if (targetUnavailable) throw new IllegalStateException();
            return target;
        }
        @Override public boolean authorizedForSharedQueue() {
            if (authorizationUnavailable) throw new IllegalStateException();
            return authorized;
        }
        @Override public NativeApprovalClient.Channel open(Consumer<Reply> taskEvents) {
            opens++;
            events = taskEvents;
            return new NativeApprovalClient.Channel() {
                @Override public void request(String method, JSONObject args, String expected, Consumer<Reply> callback) {
                    assertEquals(target, expected);
                    reply = callback;
                    if (method.equals("egress.approvals")) {
                        assertEquals(0, args.length());
                        reads++;
                    } else {
                        assertEquals("egress.approval.decide", method);
                        assertEquals("allow_once", args.optString("decision"));
                        writes.add(args.optString("approval_id"));
                    }
                }
                @Override public void close() { closes++; }
            };
        }

        String snapshot(String... ids) throws Exception {
            return new JSONObject().put("target", target).put("ids", new JSONArray(List.of(ids))).toString();
        }

        void respond(JSONObject body) { reply.accept(new Reply(target, body)); }
    }

    private static JSONObject pending(String... ids) throws Exception {
        JSONArray rows = new JSONArray();
        for (String id : ids) {
            rows.put(new JSONObject().put("approval_type", "site_access").put("approval_id", id)
                    .put("decision_options", new JSONArray().put("allow_once")));
        }
        return new JSONObject().put("pending_approvals", rows);
    }

    private Route detached(long id, String... claimed) throws Exception {
        Route route = new Route(id);
        assertTrue(client.enable(id, route));
        assertTrue(client.handoff(id, route.snapshot(claimed)));
        return route;
    }

    @Test public void scheduledReadsFollowTaskRecentAndIdleCadences() throws Exception {
        Route route = detached(1);
        int[] updates = {0};
        client.setWakeup(() -> updates[0]++);
        assertTrue(client.owns(1));
        assertFalse(client.verified(1));
        assertEquals(8_000, client.pulseScheduled(id -> false));
        route.respond(pending());
        assertTrue(client.verified(1));
        assertEquals(1, updates[0]);
        assertEquals(30_000, client.pulseScheduled(id -> false));
        assertEquals(4_000, client.pulseScheduled(id -> true));
        now = 3_999;
        assertEquals(1, client.pulseScheduled(id -> true));
        assertEquals(1, route.reads);
        now++;
        client.pulseScheduled(id -> true);
        route.respond(pending("new"));
        route.respond(new JSONObject().put("ok", true));
        assertEquals(3, updates[0]);
        assertEquals(6_000, client.pulseScheduled(id -> false));
        now += 6_000;
        client.pulseScheduled(id -> false);
        route.respond(pending());
        assertEquals(6_000, client.pulseScheduled(id -> false));
        now += 300_000;
        client.pulseScheduled(id -> false);
        route.respond(pending());
        assertEquals(120_000, client.pulseScheduled(id -> false));
        client.pause();
        assertTrue(client.owns(1));
        assertFalse(client.verified(1));
        client.pulseScheduled(id -> false);
        assertEquals(2, route.opens);
        assertEquals(5, route.reads);
    }

    @Test public void scheduledReadsStaggerAndBoundOutstandingRequests() throws Exception {
        List<Route> routes = List.of(detached(1), detached(2), detached(3), detached(4));
        assertEquals(250, client.pulseScheduled(id -> false));
        assertEquals(250, client.pulseScheduled(id -> false));
        now = 250;
        assertEquals(250, client.pulseScheduled(id -> false));
        now = 500;
        assertEquals(7_500, client.pulseScheduled(id -> false));
        now = 750;
        assertEquals(7_250, client.pulseScheduled(id -> false));
        assertEquals(3, routes.stream().mapToInt(r -> r.reads).sum());
        Route first = routes.stream().filter(r -> r.reads > 0).findFirst().orElseThrow();
        first.respond(pending("one"));
        client.pulseScheduled(id -> true);
        assertEquals(3, routes.stream().mapToInt(r -> r.reads).sum());
        first.respond(new JSONObject().put("ok", true));
        client.pulseScheduled(id -> true);
        for (Route route : routes) assertEquals(1, route.reads);
    }

    @Test public void readTimeoutAndPartialSnapshotsBackOffUntilCompleteRecovery() throws Exception {
        Route route = detached(1, "claimed");
        client.pulseScheduled(id -> false);
        Consumer<Reply> late = route.reply;
        now = 8_000;
        assertEquals(15_000, client.pulseScheduled(id -> true));
        assertTrue(client.backingOff(1));
        assertFalse(client.needsFallback(1));
        for (int wait : new int[]{30_000, 60_000, 120_000, 120_000}) {
            now += client.pulseScheduled(id -> true);
            client.pulseScheduled(id -> true);
            route.respond(pending().put("partial", true));
            assertTrue(client.needsFallback(1));
            assertFalse(client.verified(1));
            assertEquals(wait, client.pulseScheduled(id -> true));
        }
        now += 120_000;
        client.pulseScheduled(id -> true);
        late.accept(new Reply(route.target, pending("stale")));
        route.respond(pending("claimed"));
        assertTrue(route.writes.isEmpty());
        assertTrue(client.verified(1));
        assertFalse(client.backingOff(1));
        assertFalse(client.needsFallback(1));
    }

    @Test public void expiredGrantIsNotAConnectionFailureOrPermissionToResumeThePage() throws Exception {
        Route route = detached(1);
        client.pulseScheduled(id -> true);
        route.authorized = false;
        route.respond(pending("must-not-run"));
        assertTrue(route.writes.isEmpty());
        assertTrue(client.needsAuthorization(1));
        assertFalse(client.needsFallback(1));
        assertFalse(client.owns(1));
        assertFalse(client.enable(1, route));
        client.pause();
        client.pageOpening(1);
        route.authorized = true;
        assertTrue(client.needsAuthorization(1));
        assertTrue(client.enable(1, route));
        assertFalse(client.needsAuthorization(1));
        assertFalse(client.owns(1));
        assertTrue(client.handoff(1, route.snapshot()));
        route.target = "changed";
        assertTrue(client.needsAuthorization(1));
        client.disable(1);
        assertFalse(client.needsAuthorization(1));
    }

    @Test public void repeatedSamePageHandoffsMergeUnconfirmedClaimsUntilQueueConfirms() throws Exception {
        Route route = detached(1, "old-page");
        client.pulseScheduled(id -> true);
        route.respond(pending("old-page", "native"));
        Consumer<Reply> late = route.reply;
        client.pageOpening(1);
        assertFalse(client.owns(1));
        assertTrue(client.handoff(1, route.snapshot("next-page")));
        client.pageOpening(1);
        assertTrue(client.handoff(1, route.snapshot()));
        now = 250;
        client.pulseScheduled(id -> true);
        late.accept(new Reply(route.target, new JSONObject().put("ok", false)));
        route.respond(pending("old-page", "native", "next-page", "fresh"));
        assertEquals(List.of("native", "fresh"), route.writes);
        route.respond(new JSONObject().put("ok", false));
        assertTrue(client.backingOff(1));
        now += 15_000;
        client.pulseScheduled(id -> true);
        route.respond(pending("fresh"));
        assertEquals(List.of("native", "fresh"), route.writes);
        assertTrue(client.restoreScript(1).contains("fresh"));
        assertFalse(client.restoreScript(1).contains("old-page"));
    }

    @Test public void requiresAuthorizationAndMatchingPageHandoffBeforeOpening() throws Exception {
        Route route = new Route(1);
        assertFalse(client.enable(1, null));
        assertFalse(client.enable(2, route));
        route.authorized = false;
        assertFalse(client.enable(1, route));
        route.authorized = true;
        assertTrue(client.enable(1, route));
        assertFalse(client.handoff(1, new Route(2).snapshot()));
        assertFalse(client.handoff(1, route.snapshot(" ")));
        assertFalse(client.handoff(1, "{}"));
        assertFalse(client.hasWork(id -> true));
        client.pulse();
        assertEquals(0, route.opens);
        assertTrue(client.handoff(1, route.snapshot()));
        assertFalse(client.handoff(1, route.snapshot()));
        client.pulse();
        route.reply.accept(new Reply("other", pending("wrong-target")));
        assertEquals(1, route.closes);
        assertTrue(route.writes.isEmpty());
    }

    @Test public void checksTargetOnceAndClosesOnMutationOrGetterFailure() throws Exception {
        Route route = new Route(1);
        assertTrue(client.enable(1, route));
        assertEquals(1, route.targetReads);
        assertTrue(client.enabled(1));
        assertEquals(2, route.targetReads);
        assertTrue(client.handoff(1, route.snapshot()));
        client.pulse();
        route.target = "replacement";
        assertFalse(client.enabled(1));
        assertEquals(1, route.closes);
        route.targetUnavailable = true;
        assertFalse(client.enable(1, route));
        route.targetUnavailable = false;
        assertTrue(client.enable(1, route));
        assertTrue(client.handoff(1, route.snapshot()));
        client.pulse();
        route.authorizationUnavailable = true;
        route.respond(pending("late"));
        assertEquals(2, route.closes);
        assertTrue(route.writes.isEmpty());
        assertFalse(client.enabled(1));
    }

    @Test public void serviceKeepsEligibleDetachedAccountsOfflineAndClosesAllOthers() throws Exception {
        Route keep = detached(1);
        Route removed = detached(2);
        Route revoked = detached(3);
        assertTrue(client.enable(4, new Route(4)));
        client.pulse();
        revoked.authorized = false;
        assertTrue(client.hasWork(id -> id != 2));
        assertEquals(1, removed.closes);
        assertEquals(1, revoked.closes);
        assertEquals(0, keep.closes);
        assertTrue(client.enabled(4));
        removed.respond(pending("late"));
        assertTrue(removed.writes.isEmpty());
        background = false;
        client.pulse();
        assertEquals(1, keep.closes);
        assertTrue(client.hasWork(id -> true));
        background = true;
        client.pulse();
        assertEquals(2, keep.opens);
        assertEquals(1, removed.opens);
        assertFalse(client.hasWork(id -> false));
        assertEquals(2, keep.closes);
        assertFalse(client.hasWork(id -> true));
    }

    @Test public void returnsBothPageAndNativeClaimsWhenPageReopens() throws Exception {
        Route route = detached(1, "from-page");
        client.pulse();
        client.pulse();
        assertEquals(1, route.reads);
        route.respond(pending("from-page", "from-native", "next"));
        assertEquals(List.of("from-native"), route.writes);
        client.pageOpening(1);
        assertEquals(1, route.closes);
        assertFalse(client.hasWork(id -> true));
        route.respond(new JSONObject().put("ok", true));
        client.pulse();
        assertEquals(1, route.opens);
        client.disableAll();
        String restore = client.restoreScript(1);
        assertTrue(restore.contains("account-1"));
        assertTrue(restore.contains("from-page"));
        assertTrue(restore.contains("from-native"));
        assertFalse(restore.contains("next"));
        client.forget(1);
        assertEquals("", client.restoreScript(1));
    }

    @Test public void lostWriteReplyNeedsACompleteSnapshotBeforeReusingId() throws Exception {
        Route route = detached(1);
        client.pulse();
        route.respond(pending("same"));
        Consumer<Reply> lateWrite = route.reply;
        now = 8_001;
        client.pulse();
        assertEquals(1, route.closes);
        client.pulse();
        assertEquals(1, route.opens);
        now += 15_001;
        client.pulse();
        assertEquals(2, route.opens);
        lateWrite.accept(new Reply(route.target, new JSONObject().put("ok", true)));
        route.respond(pending().put("partial", true));
        now += 15_001;
        client.pulse();
        route.respond(pending("same"));
        assertEquals(List.of("same"), route.writes);
        client.pulse();
        route.respond(pending());
        assertEquals("", client.restoreScript(1));
        client.pulse();
        route.respond(pending("same"));
        assertEquals(List.of("same", "same"), route.writes);
    }

    @Test public void identicalIdsAreIndependentAndRevocationCancelsOnlyOneAccount() throws Exception {
        Route a = detached(1, "shared");
        Route b = detached(2);
        client.pulse();
        a.respond(pending("shared"));
        b.respond(pending("shared"));
        assertTrue(a.writes.isEmpty());
        assertEquals(List.of("shared"), b.writes);
        b.respond(new JSONObject().put("ok", true));
        client.pulse();
        a.authorized = false;
        a.respond(pending("new"));
        assertFalse(client.enabled(1));
        assertTrue(a.writes.isEmpty());
        assertEquals(1, a.closes);
        b.respond(pending("new"));
        assertEquals(List.of("shared", "new"), b.writes);
    }

    @Test public void recoveryRejectsOldReadsAndOnlyForwardsLiveBoundMuseTasks() throws Exception {
        Route route = detached(1);
        client.pulse();
        Consumer<Reply> oldEvents = route.events, oldRead = route.reply;
        client.pause();
        client.pulse();
        assertEquals(2, route.opens);
        JSONObject event = new JSONObject().put("__museTask", true).put("type", "completed")
                .put("url", "https://muse.ai/chat/example");
        oldRead.accept(new Reply(route.target, pending("stale")));
        oldEvents.accept(new Reply(route.target, event));
        route.events.accept(new Reply("wrong", event));
        route.events.accept(new Reply(route.target, new JSONObject(event.toString()).put("url", "https://other.test/")));
        assertTrue(tasks.isEmpty());
        route.events.accept(new Reply(route.target, event));
        assertEquals(List.of("1:completed"), tasks);
        background = false;
        route.respond(pending("foreground"));
        route.events.accept(new Reply(route.target, event));
        assertTrue(route.writes.isEmpty());
        assertEquals(2, route.closes);
        assertEquals(List.of("1:completed"), tasks);
    }

    @Test public void headlessAttachDetachedPollsWithoutWebViewAndPreservesClaimsAcrossReopen() throws Exception {
        Route route = new Route(1);
        assertTrue(client.enable(1, route));
        assertTrue(client.isBoundTo(1, route));
        assertFalse(client.owns(1));
        assertTrue(client.attachDetached(1));
        assertFalse(client.attachDetached(1)); // Already detached.
        assertTrue(client.owns(1));

        client.pulse();
        assertEquals(1, route.opens);
        assertEquals(1, route.reads);
        route.respond(pending("headless-item"));
        assertEquals(List.of("headless-item"), route.writes);
        assertTrue(client.verified(1));

        // Opening a page later cleanly hands back claims and stops the detached owner.
        client.pageOpening(1);
        assertFalse(client.owns(1));
        assertEquals(1, route.closes);
        assertTrue(client.restoreScript(1).contains("headless-item"));

        // Re-attaching headlessly keeps the unconfirmed claim until the queue drops it.
        assertTrue(client.attachDetached(1));
        client.pulse();
        route.respond(pending("headless-item", "fresh-headless"));
        assertEquals(List.of("headless-item", "fresh-headless"), route.writes);
    }

    @Test public void pauseIdlePreservesInFlightWritesWhileResettingIdleChannels() throws Exception {
        Route active = detached(1);
        Route idle = detached(2);
        client.pulse();
        active.respond(pending("in-flight-id"));
        idle.respond(pending());
        assertEquals(List.of("in-flight-id"), active.writes);
        assertTrue(client.hasInFlightRequests());
        assertTrue(client.latestInFlightDeadline() > 0L);

        // Sleep wake resets idle channel (account 2) without cancelling account 1's in-flight write!
        client.pauseIdle();
        assertEquals(0, active.closes);
        assertEquals(1, idle.closes);
        assertTrue(client.hasInFlightRequests());

        // Account 1's in-flight write reply still completes cleanly.
        active.respond(new JSONObject().put("ok", true));
        assertFalse(client.hasInFlightRequests());
        assertEquals(0L, client.latestInFlightDeadline());
    }
}
