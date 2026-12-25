package com.seekstars.muselauncher;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Muse 内部纯文字快速通道路由器（纯 Java，零 Android 依赖，便于 JVM 单元测试）。
 *
 * 设计原则：
 * 1. 跨账号真并发：不同 accountId 的纯文字请求互不阻塞，可同时在各自隔离的账号 WebView 中执行；
 * 2. 同账号严格串行（FIFO 队列）：同一 accountId 同一时刻只执行一条请求，防止并发踩踏输入框；
 * 3. 默认仅走独立旁聊（/thread/new -> /thread/<id>），绝不污染账号主对话（/）；
 * 4. 归属隔离（ownerTag）：支持按插件/内部模块维度 pin 保活、批量取消与释放，互不误伤；
 * 5. 保护集输出：提供 getProtectedAccountIds() 供 LruAccountRegistry 保活防驱逐。
 */
public final class MuseTextChannelRouter {

    public static final String SIDE_CHAT_NEW_URL = "https://muse.ai/thread/new";

    /** 判定 URL 是否位于 muse.ai 旁聊页（/thread/new 或 /thread/<id>），绝不匹配主对话 /。 */
    public static boolean isSideChatUrl(String url) {
        if (!MuseUrlHelper.isMusePage(url)) return false;
        try {
            String path = URI.create(url.trim()).getPath();
            if (path == null) return false;
            String lower = path.toLowerCase(Locale.ROOT);
            return lower.startsWith("/thread/") && lower.length() > "/thread/".length();
        } catch (Exception e) {
            return false;
        }
    }

    /** 判定 URL 是否位于空白新旁聊草稿页（/thread/new）。 */
    public static boolean isNewSideChatDraftUrl(String url) {
        if (!MuseUrlHelper.isMusePage(url)) return false;
        try {
            String path = URI.create(url.trim()).getPath();
            if (path == null) return false;
            String norm = path.replaceAll("/+$", "").toLowerCase(Locale.ROOT);
            return "/thread/new".equals(norm);
        } catch (Exception e) {
            return false;
        }
    }

    public static final class Request {
        public final String requestId;
        public final long accountId;
        public final String prompt;
        public final boolean newChat;
        public final boolean sideChatOnly;
        public final String stopMarker;
        public final String ownerTag;
        public final long createdAtMs;

        public Request(
                String requestId,
                long accountId,
                String prompt,
                boolean newChat,
                String stopMarker,
                String ownerTag,
                long createdAtMs) {
            this(requestId, accountId, prompt, newChat, true, stopMarker, ownerTag, createdAtMs);
        }

        public Request(
                String requestId,
                long accountId,
                String prompt,
                boolean newChat,
                boolean sideChatOnly,
                String stopMarker,
                String ownerTag,
                long createdAtMs) {
            this.requestId = requestId == null ? "" : requestId.trim();
            this.accountId = accountId;
            this.prompt = prompt == null ? "" : prompt;
            this.newChat = newChat;
            this.sideChatOnly = sideChatOnly;
            this.stopMarker = stopMarker == null ? "" : stopMarker;
            this.ownerTag = (ownerTag == null || ownerTag.trim().isEmpty()) ? "default" : ownerTag.trim();
            this.createdAtMs = createdAtMs;
        }
    }

    public static final class EnqueueResult {
        public final boolean accepted;
        public final boolean startNow;
        public final int queueDepth;

        public EnqueueResult(boolean accepted, boolean startNow, int queueDepth) {
            this.accepted = accepted;
            this.startNow = startNow;
            this.queueDepth = queueDepth;
        }
    }

    public static final class CompleteResult {
        public final Request finished;
        public final Request nextToStart;

        public CompleteResult(Request finished, Request nextToStart) {
            this.finished = finished;
            this.nextToStart = nextToStart;
        }
    }

    public static final class CancelResult {
        public final Request cancelled;
        public final boolean wasActive;
        public final Request nextToStart;

        public CancelResult(Request cancelled, boolean wasActive, Request nextToStart) {
            this.cancelled = cancelled;
            this.wasActive = wasActive;
            this.nextToStart = nextToStart;
        }
    }

    public static final class BulkCancelResult {
        public final List<Request> cancelledRequests;
        public final Set<Long> stoppedActiveAccounts;
        public final List<Request> nextToStart;

        public BulkCancelResult(
                List<Request> cancelledRequests,
                Set<Long> stoppedActiveAccounts,
                List<Request> nextToStart) {
            this.cancelledRequests = Collections.unmodifiableList(cancelledRequests);
            this.stoppedActiveAccounts = Collections.unmodifiableSet(stoppedActiveAccounts);
            this.nextToStart = Collections.unmodifiableList(nextToStart);
        }
    }

    private final Map<Long, Request> activeByAccount = new HashMap<>();
    private final Map<Long, Deque<Request>> queueByAccount = new HashMap<>();
    private final Map<String, Request> byRequestId = new HashMap<>();
    private final Map<String, Set<Long>> pinnedByOwner = new HashMap<>();

    /**
     * 将一条纯文字请求入队。若该 accountId 当前空闲则立即激活（startNow=true），否则进入 FIFO 等待队列。
     */
    public EnqueueResult enqueue(Request req) {
        if (req == null || req.requestId.isEmpty() || req.accountId <= 0L) {
            return new EnqueueResult(false, false, 0);
        }
        if (byRequestId.containsKey(req.requestId)) {
            return new EnqueueResult(false, false, getQueueDepth(req.accountId));
        }
        byRequestId.put(req.requestId, req);
        if (!activeByAccount.containsKey(req.accountId)) {
            activeByAccount.put(req.accountId, req);
            return new EnqueueResult(true, true, 0);
        }
        Deque<Request> q = queueByAccount.get(req.accountId);
        if (q == null) {
            q = new ArrayDeque<>();
            queueByAccount.put(req.accountId, q);
        }
        q.addLast(req);
        return new EnqueueResult(true, false, q.size());
    }

    /** 校验某账号回传的 requestId 是否正好匹配该账号当前执行中的请求。 */
    public boolean isActiveRequest(long accountId, String requestId) {
        if (accountId <= 0L || requestId == null || requestId.isEmpty()) return false;
        Request active = activeByAccount.get(accountId);
        return active != null && requestId.equals(active.requestId);
    }

    public Request getActiveRequest(long accountId) {
        return activeByAccount.get(accountId);
    }

    public Request findRequest(String requestId) {
        if (requestId == null || requestId.isEmpty()) return null;
        return byRequestId.get(requestId);
    }

    /** 完成（成功或失败）当前活跃请求，并自动拉起该账号队列中的下一条请求（若有）。 */
    public CompleteResult complete(long accountId, String requestId) {
        if (!isActiveRequest(accountId, requestId)) {
            return new CompleteResult(null, null);
        }
        Request finished = activeByAccount.remove(accountId);
        byRequestId.remove(requestId);
        Request next = promoteNext(accountId);
        return new CompleteResult(finished, next);
    }

    /** 按 requestId 取消单条请求（无论活跃还是排队中）；若为活跃请求，自动推进该账号队列下一条。 */
    public CancelResult cancelRequest(String requestId) {
        if (requestId == null || requestId.isEmpty()) {
            return new CancelResult(null, false, null);
        }
        Request target = byRequestId.remove(requestId);
        if (target == null) {
            return new CancelResult(null, false, null);
        }
        Request active = activeByAccount.get(target.accountId);
        if (active != null && requestId.equals(active.requestId)) {
            activeByAccount.remove(target.accountId);
            Request next = promoteNext(target.accountId);
            return new CancelResult(target, true, next);
        }
        Deque<Request> q = queueByAccount.get(target.accountId);
        if (q != null) {
            q.remove(target);
            if (q.isEmpty()) queueByAccount.remove(target.accountId);
        }
        return new CancelResult(target, false, null);
    }

    /** 取消指定账号上的所有活跃与排队请求。 */
    public BulkCancelResult cancelAccount(long accountId) {
        List<Request> cancelled = new ArrayList<>();
        Set<Long> stopped = new LinkedHashSet<>();
        Request active = activeByAccount.remove(accountId);
        if (active != null) {
            byRequestId.remove(active.requestId);
            cancelled.add(active);
            stopped.add(accountId);
        }
        Deque<Request> q = queueByAccount.remove(accountId);
        if (q != null) {
            for (Request r : q) {
                byRequestId.remove(r.requestId);
                cancelled.add(r);
            }
        }
        return new BulkCancelResult(cancelled, stopped, Collections.emptyList());
    }

    /**
     * 取消某个归属方（如已关闭的插件）的全部请求并释放其账号保活锁；
     * 若某账号上还有其他归属方在排队，则自动无缝推进下一条。
     */
    public BulkCancelResult cancelOwner(String ownerTag) {
        String tag = (ownerTag == null || ownerTag.trim().isEmpty()) ? "default" : ownerTag.trim();
        pinnedByOwner.remove(tag);

        List<Request> cancelled = new ArrayList<>();
        Set<Long> stoppedAccounts = new LinkedHashSet<>();
        List<Request> promoted = new ArrayList<>();

        // 1. 先移除所有队列中属于该 owner 的等待请求
        Iterator<Map.Entry<Long, Deque<Request>>> qIt = queueByAccount.entrySet().iterator();
        while (qIt.hasNext()) {
            Map.Entry<Long, Deque<Request>> entry = qIt.next();
            Deque<Request> q = entry.getValue();
            Iterator<Request> rIt = q.iterator();
            while (rIt.hasNext()) {
                Request r = rIt.next();
                if (tag.equals(r.ownerTag)) {
                    rIt.remove();
                    byRequestId.remove(r.requestId);
                    cancelled.add(r);
                }
            }
            if (q.isEmpty()) qIt.remove();
        }

        // 2. 再取消活跃请求，并在需要时推进其他 owner 的排队请求
        List<Long> affectedActive = new ArrayList<>();
        for (Map.Entry<Long, Request> entry : activeByAccount.entrySet()) {
            if (tag.equals(entry.getValue().ownerTag)) {
                affectedActive.add(entry.getKey());
            }
        }
        for (Long accId : affectedActive) {
            Request active = activeByAccount.remove(accId);
            if (active != null) {
                byRequestId.remove(active.requestId);
                cancelled.add(active);
                stoppedAccounts.add(accId);
                Request next = promoteNext(accId);
                if (next != null) promoted.add(next);
            }
        }
        return new BulkCancelResult(cancelled, stoppedAccounts, promoted);
    }

    /** 为指定归属方设置需要保活的账号集合（覆盖旧列表，传空则清空）。 */
    public void pinAccounts(String ownerTag, Collection<Long> accountIds) {
        String tag = (ownerTag == null || ownerTag.trim().isEmpty()) ? "default" : ownerTag.trim();
        if (accountIds == null || accountIds.isEmpty()) {
            pinnedByOwner.remove(tag);
            return;
        }
        Set<Long> clean = new LinkedHashSet<>();
        for (Long id : accountIds) {
            if (id != null && id > 0L) clean.add(id);
        }
        if (clean.isEmpty()) {
            pinnedByOwner.remove(tag);
        } else {
            pinnedByOwner.put(tag, clean);
        }
    }

    public void releasePins(String ownerTag) {
        String tag = (ownerTag == null || ownerTag.trim().isEmpty()) ? "default" : ownerTag.trim();
        pinnedByOwner.remove(tag);
    }

    /** 当前所有受纯文字快速通道保护（正在执行、排队中、或已 pin 保活）的账号 ID 集合。 */
    public Set<Long> getProtectedAccountIds() {
        Set<Long> out = new HashSet<>(activeByAccount.keySet());
        out.addAll(queueByAccount.keySet());
        for (Set<Long> pinned : pinnedByOwner.values()) {
            out.addAll(pinned);
        }
        return out;
    }

    public boolean isProtected(long accountId) {
        if (accountId <= 0L) return false;
        if (activeByAccount.containsKey(accountId) || queueByAccount.containsKey(accountId)) {
            return true;
        }
        for (Set<Long> pinned : pinnedByOwner.values()) {
            if (pinned.contains(accountId)) return true;
        }
        return false;
    }

    public boolean hasActiveOrQueued(long accountId) {
        if (activeByAccount.containsKey(accountId)) return true;
        Deque<Request> q = queueByAccount.get(accountId);
        return q != null && !q.isEmpty();
    }

    public int getQueueDepth(long accountId) {
        Deque<Request> q = queueByAccount.get(accountId);
        return q == null ? 0 : q.size();
    }

    public int getTotalInFlightCount() {
        return byRequestId.size();
    }

    private Request promoteNext(long accountId) {
        Deque<Request> q = queueByAccount.get(accountId);
        if (q == null || q.isEmpty()) {
            queueByAccount.remove(accountId);
            return null;
        }
        Request next = q.pollFirst();
        if (q.isEmpty()) queueByAccount.remove(accountId);
        if (next != null) {
            activeByAccount.put(accountId, next);
        }
        return next;
    }
}
