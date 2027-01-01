package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;

/** L3 ownership and polling, confined to the service's main looper. No WebView or web credentials. */
final class NativeApprovalClient {
    // An SDK integration must provide an independently authorized, account-isolated route.
    // All methods are non-blocking. open() creates a lazy channel; close() cancels pending I/O.
    interface Provider { Grant offer(long accountId); }
    interface Grant {
        long accountId();
        String targetKey();
        boolean authorizedForSharedQueue();
        Channel open(Consumer<Reply> taskEvents);
        /** Cold connect / first read deadline; defaults to TIMEOUT_MS. */
        default long connectTimeoutMs() { return TIMEOUT_MS; }
        /** Steady-state request deadline; defaults to TIMEOUT_MS. */
        default long requestTimeoutMs() { return TIMEOUT_MS; }
    }
    interface Channel {
        void request(String method, JSONObject params, String expectedTarget, Consumer<Reply> result);
        void close();
    }
    record Reply(String targetKey, JSONObject body) {}
    interface TaskSink { void onTask(long id, TaskBoardStore.ParsedTaskEvent event); }

    private static final long TIMEOUT_MS = 8_000;
    private static final long RETRY_MS = 15_000;
    private static final long TASK_MS = 4_000;
    private static final long RECENT_MS = 6_000;
    private static final long NORMAL_MS = 30_000;
    private static final long IDLE_MS = 120_000;
    private static final long SPACING_MS = 250;
    private static final int MAX_IN_FLIGHT = 3;
    private final LongSupplier clock;
    private final Consumer<Runnable> post;
    private final LongPredicate mayPoll;
    private final TaskSink taskSink;
    private final Map<Long, Owner> owners = new HashMap<>();
    private final Map<Long, Claims> claims = new HashMap<>();
    private final Set<Long> authorizationRequired = new LinkedHashSet<>();
    private Runnable wakeup;
    private BooleanSupplier extendedPolicy = () -> false;
    private long nextStart;

    private record Claims(String target, Set<String> ids) {}
    private static final class Owner {
        final long id;
        final String target;
        final Grant grant;
        boolean detached;
        Channel channel;
        long generation;
        long serial;
        long deadline;
        long retryAt;
        int failures;
        boolean verified;
        long lastRead = -1;
        long recentUntil;
        long idleSince;
        boolean scheduled;

        Owner(long id, Grant grant, String target) {
            this.id = id;
            this.target = target;
            this.grant = grant;
        }
    }

    NativeApprovalClient(LongSupplier clock, Consumer<Runnable> post, LongPredicate mayPoll, TaskSink taskSink) {
        this.clock = clock;
        this.post = post;
        this.mayPoll = mayPoll;
        this.taskSink = taskSink;
    }

    /** Post a reschedule on the service looper; do not reenter the scheduler. */
    void setWakeup(Runnable wakeup) { this.wakeup = wakeup; }

    /** Controls whether non-financial, non-interactive extended actions are eligible for allow_once. */
    void setExtendedPolicy(BooleanSupplier extendedPolicy) {
        this.extendedPolicy = extendedPolicy != null ? extendedPolicy : () -> false;
    }

    private void changed() {
        if (wakeup != null) wakeup.run();
    }

    private static String authorizedTarget(long id, Grant grant) {
        try {
            if (id <= 0 || grant == null || grant.accountId() != id || !grant.authorizedForSharedQueue()) return null;
            String target = grant.targetKey();
            return target == null || target.trim().isEmpty() ? null : target;
        } catch (RuntimeException unavailable) { return null; }
    }

    static boolean available(long id, Grant grant) {
        return authorizedTarget(id, grant) != null;
    }

    boolean enable(long id, Grant grant) {
        String target = authorizedTarget(id, grant);
        if (target == null) return false;
        disable(id);
        owners.put(id, new Owner(id, grant, target));
        return true;
    }

    boolean enabled(long id) {
        Owner owner = owners.get(id);
        if (owner == null) return false;
        if (owner.target.equals(authorizedTarget(id, owner.grant))) return true;
        requireAuthorization(id);
        return false;
    }

    boolean isBoundTo(long id, Grant grant) {
        Owner owner = owners.get(id);
        return owner != null && grant != null && owner.grant == grant && enabled(id);
    }

    void requireAuthorization(long id) {
        Owner owner = owners.remove(id);
        authorizationRequired.add(id);
        if (owner != null) disconnect(owner, false);
        changed();
    }

    boolean needsAuthorization(long id) {
        return !enabled(id) && authorizationRequired.contains(id);
    }

    boolean owns(long id) { return enabled(id) && owners.get(id).detached; }

    boolean verified(long id) { return owns(id) && owners.get(id).verified; }

    boolean backingOff(long id) {
        return owns(id) && clock.getAsLong() < owners.get(id).retryAt;
    }

    boolean needsFallback(long id) { return owns(id) && owners.get(id).failures >= 2; }

    void disable(long id) {
        authorizationRequired.remove(id);
        Owner owner = owners.remove(id);
        if (owner != null) disconnect(owner, false);
        // A stop is not evidence that a decision failed. Keep claims for the returning page.
    }

    void disableAll() {
        for (long id : new ArrayList<>(owners.keySet())) disable(id);
        authorizationRequired.clear();
        nextStart = 0;
    }

    void forget(long id) {
        disable(id);
        claims.remove(id);
    }

    void pageOpening(long id) {
        Owner owner = owners.get(id);
        if (owner == null) return;
        owner.detached = false;
        disconnect(owner, false);
    }

    String restoreScript(long id) {
        Claims held = claims.get(id);
        if (held == null || held.ids.isEmpty()) return "";
        return "window.__museAutoApprove.restoreClaims(" + JSONObject.quote(held.target) + ","
                + new JSONArray(held.ids) + ");";
    }

    /** Only a page which acknowledged stopping its writer can hand off, even if it stays loaded. */
    boolean handoff(long id, String snapshot) {
        if (!enabled(id) || snapshot == null || snapshot.length() > 65_536) return false;
        Owner owner = owners.get(id);
        if (owner.detached) return false;
        try {
            JSONObject data = new JSONObject(snapshot);
            if (!owner.target.equals(data.opt("target"))) return false;
            JSONArray list = data.getJSONArray("ids");
            Set<String> attempted = new LinkedHashSet<>();
            for (int i = 0; i < list.length(); i++) {
                if (!(list.opt(i) instanceof String key) || key.trim().isEmpty()) return false;
                attempted.add(key);
            }
            // Reopening a page is not confirmation that an uncertain write failed.
            Claims held = claims.get(id);
            if (held != null && held.target.equals(owner.target)) attempted.addAll(held.ids);
            claims.put(id, new Claims(owner.target, attempted));
            owner.detached = true;
            owner.idleSince = clock.getAsLong();
            owner.recentUntil = 0;
            return true;
        } catch (Exception invalid) { return false; }
    }

    /** Attach an authorized account that has no loaded WebView writer (e.g. cold or evicted page). */
    boolean attachDetached(long id) {
        if (!enabled(id)) return false;
        Owner owner = owners.get(id);
        if (owner.detached) return false;
        Claims held = claims.get(id);
        if (held == null || !owner.target.equals(held.target)) {
            claims.put(id, new Claims(owner.target, new LinkedHashSet<>()));
        }
        owner.detached = true;
        owner.idleSince = clock.getAsLong();
        owner.recentUntil = 0;
        changed();
        return true;
    }

    boolean hasWork(LongPredicate eligible) {
        boolean work = false;
        for (Owner owner : new ArrayList<>(owners.values())) {
            if (!enabled(owner.id) || !owner.detached) continue;
            if (eligible.test(owner.id)) work = true;
            else disable(owner.id);
        }
        return work;
    }

    void pause() {
        nextStart = 0;
        for (Owner owner : owners.values()) disconnect(owner, false);
    }

    /** Disconnect only idle channels (never cancelling an in-flight read/write). */
    void pauseIdle() {
        nextStart = 0;
        for (Owner owner : owners.values()) {
            if (owner.deadline == 0) disconnect(owner, false);
        }
    }

    /** Trigger an immediate re-poll on idle detached owners (e.g. after policy toggle). */
    void refreshNow() {
        boolean any = false;
        for (Owner owner : owners.values()) {
            if (owner.detached && owner.deadline == 0 && owner.retryAt == 0) {
                owner.lastRead = -1;
                any = true;
            }
        }
        if (any) changed();
    }

    private void disconnect(Owner owner, boolean backoff) {
        Channel old = owner.channel;
        owner.channel = null;
        owner.generation++;
        owner.deadline = 0;
        owner.verified = false;
        owner.lastRead = -1;
        owner.failures = backoff ? Math.min(4, owner.failures + 1) : 0;
        long retry = owner.scheduled && backoff ? RETRY_MS << (owner.failures - 1) : RETRY_MS;
        owner.retryAt = backoff ? clock.getAsLong() + retry : 0;
        if (old != null) {
            try { old.close(); } catch (RuntimeException ignored) {}
        }
        // Synchronous open/request failures and timeouts have no completion callback.
        if (backoff && owner.failures == 2) changed();
    }

    private boolean active(Owner owner, long generation) {
        if (owners.get(owner.id) != owner || !owner.detached || owner.generation != generation
                || !enabled(owner.id)) return false;
        if (mayPoll.test(owner.id)) return true;
        disconnect(owner, false);
        return false;
    }

    void pulse() {
        long now = clock.getAsLong();
        for (Owner owner : new ArrayList<>(owners.values())) {
            long generation = owner.generation;
            if (!active(owner, generation) || now < owner.retryAt) continue;
            if (owner.deadline != 0) {
                if (now >= owner.deadline) disconnect(owner, true);
                continue;
            }
            poll(owner, false);
        }
    }

    /** Start at most one due read. Call again after the returned delay or an earlier wakeup. */
    long pulseScheduled(LongPredicate runningTask) {
        long now = clock.getAsLong();
        long next = now + IDLE_MS;
        Owner first = null;
        long earliest = Long.MAX_VALUE;
        long second = Long.MAX_VALUE;
        int inFlight = 0;
        for (Owner owner : new ArrayList<>(owners.values())) {
            if (!active(owner, owner.generation)) continue;
            if (owner.deadline != 0 && now >= owner.deadline) {
            MuseL3Log.w("client-timeout acct=" + owner.id + " verified=" + owner.verified
                    + " failures=" + (owner.failures + 1));
            disconnect(owner, true);
        }
            if (owner.deadline != 0) {
                inFlight++;
                next = Math.min(next, owner.deadline);
                continue;
            }
            long due = dueAt(owner, now, runningTask);
            if (due < earliest) {
                second = earliest;
                earliest = due;
                first = owner;
            } else second = Math.min(second, due);
        }
        if (inFlight < MAX_IN_FLIGHT && first != null) {
            if (now >= Math.max(nextStart, earliest)) {
                nextStart = now + SPACING_MS;
                poll(first, true);
                // A local channel can also complete synchronously.
                if (first.deadline != 0) {
                    inFlight++;
                    next = Math.min(next, first.deadline);
                } else if (owns(first.id)) {
                    next = Math.min(next, dueAt(first, now, runningTask));
                }
                earliest = second;
            }
            if (inFlight < MAX_IN_FLIGHT) next = Math.min(next, Math.max(nextStart, earliest));
        }
        return Math.max(1, next - now);
    }

    private long dueAt(Owner owner, long now, LongPredicate runningTask) {
        if (owner.retryAt != 0) return owner.retryAt;
        if (owner.lastRead < 0) return 0;
        boolean busy = runningTask.test(owner.id);
        if (busy) owner.idleSince = now;
        long interval = busy ? TASK_MS : now < owner.recentUntil ? RECENT_MS
                : now - owner.idleSince >= 300_000 ? IDLE_MS : NORMAL_MS;
        return owner.lastRead + interval;
    }

    private void poll(Owner owner, boolean scheduled) {
        owner.scheduled = scheduled;
        owner.retryAt = 0;
        long generation = owner.generation;
        if (owner.channel == null) {
            try {
                owner.channel = owner.grant.open(event -> post.accept(() -> {
                    if (!active(owner, generation) || event == null || event.body == null
                            || !owner.target.equals(event.targetKey)) return;
                    String json = event.body.toString();
                    if (json == null || json.length() > 16_384) return;
                    var task = TaskBoardStore.parseEventJson(json);
                    if (task != null && task.url.startsWith("https://") && MuseUrlHelper.isMusePage(task.url)) {
                        owner.idleSince = clock.getAsLong();
                        owner.recentUntil = owner.idleSince + 60_000;
                        taskSink.onTask(owner.id, task);
                        changed();
                    }
                }));
                if (owner.channel == null) throw new IllegalStateException();
            } catch (RuntimeException unavailable) {
                disconnect(owner, true);
                return;
            }
        }
        request(owner, "egress.approvals", new JSONObject(), body -> {
            Map<String, JSONObject> pending = NativeApprovalPolicy.pending(body);
            if (pending == null) {
                MuseL3Log.w("client-read acct=" + owner.id + " policy_pending_null");
                disconnect(owner, true);
                return;
            }
            boolean firstVerified = !owner.verified;
            owner.verified = true;
            owner.lastRead = clock.getAsLong();
            if (firstVerified) {
                MuseL3Log.i("client-verified acct=" + owner.id + " pending=" + pending.size());
            }
            if (!pending.isEmpty()) {
                owner.idleSince = owner.lastRead;
                owner.recentUntil = owner.lastRead + 60_000;
            }
            Set<String> held = claims.get(owner.id).ids;
            held.retainAll(pending.keySet());
            // One write per complete read; a later tick must confirm what is still pending.
            boolean extended = extendedPolicy.getAsBoolean();
            for (var row : pending.entrySet()) {
                if (held.contains(row.getKey())) continue;
                JSONObject payload = NativeApprovalPolicy.decision(row.getValue(), extended);
                if (payload == null) {
                    MuseL3Log.i("client-skip acct=" + owner.id + " id=" + MuseL3Log.shortHash(row.getKey())
                            + " type=" + row.getValue().optString("approval_type", "?"));
                    continue;
                }
                held.add(row.getKey());
                final String idHash = MuseL3Log.shortHash(row.getKey());
                MuseL3Log.i("client-decide acct=" + owner.id + " id=" + idHash + " decision=allow_once");
                request(owner, "egress.approval.decide", payload, result -> {
                    if (!Boolean.TRUE.equals(result.opt("ok")) || !result.isNull("error")
                            || Boolean.FALSE.equals(result.opt("success"))) {
                        MuseL3Log.w("client-decide-fail acct=" + owner.id + " id=" + idHash);
                        disconnect(owner, true);
                    } else {
                        MuseL3Log.i("client-decide-ok acct=" + owner.id + " id=" + idHash);
                        owner.failures = 0;
                    }
                });
                return;
            }
            owner.failures = 0;
        });
    }

    private void request(Owner owner, String method, JSONObject args, Consumer<JSONObject> done) {
        long generation = owner.generation;
        if (!active(owner, generation)) return;
        long serial = ++owner.serial;
        long timeoutMs = owner.verified ? owner.grant.requestTimeoutMs() : owner.grant.connectTimeoutMs();
        owner.deadline = clock.getAsLong() + Math.max(1_000L, timeoutMs);
        try {
            owner.channel.request(method, args, owner.target, reply -> post.accept(() -> {
                if (owner.serial != serial || owner.deadline == 0 || !active(owner, generation)) return;
                if (clock.getAsLong() >= owner.deadline || reply == null || reply.body == null
                        || !owner.target.equals(reply.targetKey)) {
                    MuseL3Log.w("client-reply-drop acct=" + owner.id + " method=" + method
                            + " replyNull=" + (reply == null || reply.body == null)
                            + " expired=" + (clock.getAsLong() >= owner.deadline));
                    disconnect(owner, true);
                } else {
                    owner.deadline = 0;
                    done.accept(reply.body);
                }
                changed();
            }));
        } catch (RuntimeException failure) {
            if (owner.serial == serial && owner.generation == generation && owner.deadline != 0) disconnect(owner, true);
        }
    }

    /** True if any detached owner currently has an in-flight network request. */
    boolean hasInFlightRequests() {
        return latestInFlightDeadline() > 0L;
    }

    /** Latest deadline across all detached owners with an in-flight request, or 0 if none. */
    long latestInFlightDeadline() {
        long max = 0L;
        for (Owner owner : owners.values()) {
            if (owner.detached && owner.deadline > max) max = owner.deadline;
        }
        return max;
    }
}
