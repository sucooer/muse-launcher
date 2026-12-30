package com.seekstars.muselauncher;

import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 系统通知轻探针与节流策略（纯 Java，便于 JVM 单元测试）：
 * - 监听 Muse 网页未读计数变化（document.title `(N)` 前缀、侧栏未读红点、新助手回复摘要）与待处理审批（egress.approvals）；
 * - 启动后等待 2.5 秒建立基线，避免页面首次加载时误报历史消息；
 * - 提供统一的节流与去重器，避免同一账号短时间内刷屏。
 */
public final class NotificationProbeHelper {

    public static final String SCRIPT_VERSION = "1.1-launcher";

    public static final String TYPE_MESSAGE = "message";
    public static final String TYPE_APPROVAL = "approval";
    public static final String TYPE_TASK_DONE = "task_done";

    private static final Pattern TITLE_UNREAD_PATTERN = Pattern.compile("^\\s*[(\uff08](\\d{1,4})[)\uff09]\\s*");

    private NotificationProbeHelper() {
    }

    public static final class ParsedNotifyEvent {
        public final String type;
        public final int count;
        public final String title;
        public final String summary;
        public final String url;

        public ParsedNotifyEvent(String type, int count, String title, String summary, String url) {
            this.type = type == null ? "" : type;
            this.count = Math.max(0, count);
            this.title = title == null ? "" : title;
            this.summary = summary == null ? "" : summary;
            this.url = url == null ? "" : url;
        }
    }

    public static int parseTitleUnreadCount(String title) {
        if (title == null || title.isEmpty()) return 0;
        Matcher m = TITLE_UNREAD_PATTERN.matcher(title);
        if (!m.find()) return 0;
        try {
            return Math.max(0, Integer.parseInt(m.group(1)));
        } catch (Exception ignored) {
            return 0;
        }
    }

    public static boolean shouldNotify(boolean notificationsEnabled,
                                       boolean appInBackground,
                                       long eventAccountId,
                                       long currentForegroundAccountId) {
        if (!notificationsEnabled || eventAccountId <= 0L) return false;
        return appInBackground || eventAccountId != currentForegroundAccountId;
    }

    public static ParsedNotifyEvent parseEventJson(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            Object parsed = new JSONTokener(json.trim()).nextValue();
            if (parsed instanceof String inner) {
                String t = inner.trim();
                if (t.isEmpty()) return null;
                parsed = new JSONTokener(t).nextValue();
            }
            if (!(parsed instanceof JSONObject obj)) return null;
            if (!Boolean.TRUE.equals(obj.opt("__museNotify"))) return null;
            String type = optString(obj, "type").trim().toLowerCase(Locale.ROOT);
            if (!TYPE_MESSAGE.equals(type) && !TYPE_APPROVAL.equals(type) && !TYPE_TASK_DONE.equals(type)) {
                return null;
            }
            int count = obj.optInt("count", 0);
            String title = clampText(optString(obj, "title"), 64);
            String summary = clampText(optString(obj, "summary"), 140);
            String url = optString(obj, "url").trim();
            return new ParsedNotifyEvent(type, count, title, summary, url);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String optString(JSONObject obj, String key) {
        if (obj.isNull(key)) return "";
        Object val = obj.opt(key);
        return (val instanceof String s) ? s : "";
    }

    public static String clampText(String raw, int maxLen) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("\\s+", " ").trim();
        if (cleaned.length() <= maxLen) return cleaned;
        return cleaned.substring(0, Math.max(1, maxLen - 1)).trim() + "…";
    }

    /**
     * 通知去重与频控器：
     * - 同一 (accountId, category, fingerprint) 在 dedupWindowMs 内不重复弹窗；
     * - 同一 (accountId, category) 在 minIntervalMs 内最多发 1 条（防止流式更新刷屏）。
     */
    public static final class NotificationThrottle {
        public static final long DEFAULT_MIN_INTERVAL_MS = 8_000L;
        public static final long DEFAULT_DEDUP_WINDOW_MS = 20_000L;

        private final long minIntervalMs;
        private final long dedupWindowMs;
        private final Map<String, Long> lastSentByCategory = new HashMap<>();
        private final Map<String, Long> lastSentByFingerprint = new HashMap<>();

        public NotificationThrottle() {
            this(DEFAULT_MIN_INTERVAL_MS, DEFAULT_DEDUP_WINDOW_MS);
        }

        public NotificationThrottle(long minIntervalMs, long dedupWindowMs) {
            this.minIntervalMs = Math.max(0L, minIntervalMs);
            this.dedupWindowMs = Math.max(0L, dedupWindowMs);
        }

        public synchronized boolean tryAcquire(long accountId, String category, String fingerprint, long nowMs) {
            if (accountId <= 0L || category == null || category.isEmpty()) return false;
            String catKey = accountId + ":" + category;
            String fp = fingerprint == null ? "" : fingerprint.trim();
            if (!fp.isEmpty()) {
                String fpKey = catKey + ":" + fp;
                Long prevFp = lastSentByFingerprint.get(fpKey);
                if (prevFp != null && nowMs - prevFp < dedupWindowMs) {
                    return false;
                }
            }
            Long prevCat = lastSentByCategory.get(catKey);
            if (prevCat != null && nowMs - prevCat < minIntervalMs) {
                return false;
            }
            lastSentByCategory.put(catKey, nowMs);
            if (!fp.isEmpty()) {
                lastSentByFingerprint.put(catKey + ":" + fp, nowMs);
            }
            if (lastSentByFingerprint.size() > 128) {
                lastSentByFingerprint.clear();
            }
            return true;
        }

        public synchronized void resetAccount(long accountId) {
            String prefix = accountId + ":";
            lastSentByCategory.keySet().removeIf(k -> k.startsWith(prefix));
            lastSentByFingerprint.keySet().removeIf(k -> k.startsWith(prefix));
        }
    }

    public static String buildSyncScript(boolean enabled) {
        return enabled ? buildStartScript() : buildStopScript();
    }

    public static String buildStopScript() {
        return ";(function(){try{if(window.__museNotifyProbe&&typeof window.__museNotifyProbe.stop==='function'){window.__museNotifyProbe.stop();}}catch(e){}})();";
    }

    public static String buildStartScript() {
        return getCoreScript()
                + "\n;(function(){try{if(window.__museNotifyProbe)window.__museNotifyProbe.start();}catch(e){}})();";
    }

    private static String getCoreScript() {
        StringBuilder sb = new StringBuilder(6144);
        sb.append("(function () {\n");
        sb.append("  'use strict';\n");
        sb.append("  var VERSION = '").append(SCRIPT_VERSION).append("';\n");
        sb.append("  if (window.__museNotifyProbe && window.__museNotifyProbe.version === VERSION) {\n");
        sb.append("    return;\n");
        sb.append("  }\n");
        sb.append("  if (window.__museNotifyProbe && typeof window.__museNotifyProbe.stop === 'function') {\n");
        sb.append("    try { window.__museNotifyProbe.stop(); } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("  var POLL_MS = 6000;\n");
        sb.append("  var RPC_POLL_MS = 12000;\n");
        sb.append("  var ARM_DELAY_MS = 2500;\n");
        sb.append("  var running = false;\n");
        sb.append("  var armed = false;\n");
        sb.append("  var armTimer = null;\n");
        sb.append("  var pollTimer = null;\n");
        sb.append("  var titleObs = null;\n");
        sb.append("  var lastTitleCount = 0;\n");
        sb.append("  var lastUnreadDots = 0;\n");
        sb.append("  var lastAssistantSig = '';\n");
        sb.append("  var lastRpcPollAt = 0;\n");
        sb.append("  var rpcBusy = false;\n");
        sb.append("  var seenApprovalIds = new Set();\n");
        sb.append("  var deferredApprovalIds = new Set();\n");
        sb.append("\n");
        sb.append("  function norm(s) {\n");
        sb.append("    return String(s || '').replace(/\\s+/g, ' ').trim();\n");
        sb.append("  }\n");
        sb.append("  function emit(type, count, title, summary) {\n");
        sb.append("    if (!running || !armed) return;\n");
        sb.append("    var raw = JSON.stringify({\n");
        sb.append("      __museNotify: true,\n");
        sb.append("      type: type,\n");
        sb.append("      count: count || 0,\n");
        sb.append("      title: norm(title).slice(0, 64),\n");
        sb.append("      summary: norm(summary).slice(0, 140),\n");
        sb.append("      url: (window.location && window.location.href) ? window.location.href : ''\n");
        sb.append("    });\n");
        sb.append("    try {\n");
        sb.append("      if (window.MuseNotify && typeof window.MuseNotify.onNotifyEvent === 'function') {\n");
        sb.append("        window.MuseNotify.onNotifyEvent(raw);\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("  }\n");
        sb.append("  function readTitleUnread() {\n");
        sb.append("    var m = /^\\s*[(\uff08](\\d{1,4})[)\uff09]\\s*/.exec(document.title || '');\n");
        sb.append("    return m ? (parseInt(m[1], 10) || 0) : 0;\n");
        sb.append("  }\n");
        sb.append("  function countUnreadDots() {\n");
        sb.append("    try {\n");
        sb.append("      var dots = document.querySelectorAll('[data-testid=\"hatch-side-chat-unread-indicator\"],[aria-label*=\"未读\"],[aria-label*=\"有新消息\"],[aria-label*=\"unread\" i]');\n");
        sb.append("      return dots ? dots.length : 0;\n");
        sb.append("    } catch (e) { return 0; }\n");
        sb.append("  }\n");
        sb.append("  function readLatestAssistantSnippet() {\n");
        sb.append("    try {\n");
        sb.append("      var sc = document.querySelector('#hatch-chat-scroll,[data-testid=\"chat-scroll\"]');\n");
        sb.append("      if (!sc) return '';\n");
        sb.append("      var nodes = sc.querySelectorAll('[data-message-author-role=\"assistant\"],[aria-label^=\"助手消息\"],[aria-label^=\"Assistant\"]');\n");
        sb.append("      if (nodes && nodes.length > 0) {\n");
        sb.append("        var last = nodes[nodes.length - 1];\n");
        sb.append("        var txt = norm((last.getAttribute && last.getAttribute('aria-label')) || last.textContent || '');\n");
        sb.append("        txt = txt.replace(/^(助手消息|Assistant\\s*message)[:：\\s]*/i, '');\n");
        sb.append("        return txt.slice(0, 140);\n");
        sb.append("      }\n");
        sb.append("      var all = norm(sc.textContent || '');\n");
        sb.append("      return all.length > 16 ? all.slice(-120) : '';\n");
        sb.append("    } catch (e) { return ''; }\n");
        sb.append("  }\n");
        sb.append("  function isStreamingNow() {\n");
        sb.append("    try {\n");
        sb.append("      var btns = document.querySelectorAll('button,[role=\"button\"]');\n");
        sb.append("      for (var i = btns.length - 1; i >= 0 && i >= btns.length - 12; i--) {\n");
        sb.append("        var t = norm((btns[i].getAttribute && btns[i].getAttribute('aria-label')) || btns[i].textContent || '');\n");
        sb.append("        if (/^(stop|stop generating|停止|停止生成)$/i.test(t)) return true;\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    return false;\n");
        sb.append("  }\n");
        sb.append("  function findTransport() {\n");
        sb.append("    try {\n");
        sb.append("      function getFiber(el) {\n");
        sb.append("        if (!el) return null;\n");
        sb.append("        var ks = Object.keys(el);\n");
        sb.append("        for (var i = 0; i < ks.length; i++) {\n");
        sb.append("          if (ks[i].indexOf('__reactFiber$') === 0 || ks[i].indexOf('__reactContainer$') === 0) return el[ks[i]];\n");
        sb.append("        }\n");
        sb.append("        return null;\n");
        sb.append("      }\n");
        sb.append("      function isTr(v) {\n");
        sb.append("        return !!(v && typeof v === 'object' && typeof v.sendRequest === 'function' && v.isReady && v.gatewayUrl);\n");
        sb.append("      }\n");
        sb.append("      var anchors = document.querySelectorAll('main,[role=\"main\"],button,nav');\n");
        sb.append("      for (var ai = 0; ai < anchors.length && ai < 6; ai++) {\n");
        sb.append("        var f = getFiber(anchors[ai]), hop = 0;\n");
        sb.append("        while (f && hop < 160) {\n");
        sb.append("          var p = f.memoizedProps;\n");
        sb.append("          if (p) { if (isTr(p.value)) return p.value; if (isTr(p)) return p; }\n");
        sb.append("          if (f.type && typeof f.type === 'object' && isTr(f.type._currentValue)) return f.type._currentValue;\n");
        sb.append("          f = f.return; hop++;\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    return null;\n");
        sb.append("  }\n");
        sb.append("  function pollPendingApprovals(seedOnly) {\n");
        sb.append("    if (!running || rpcBusy) return;\n");
        sb.append("    var now = Date.now();\n");
        sb.append("    if (!seedOnly && now - lastRpcPollAt < RPC_POLL_MS) return;\n");
        sb.append("    var tr = findTransport();\n");
        sb.append("    if (!tr) return;\n");
        sb.append("    lastRpcPollAt = now;\n");
        sb.append("    rpcBusy = true;\n");
        sb.append("    var opts = tr.targetKey ? { expectedTargetKey: tr.targetKey } : undefined;\n");
        sb.append("    Promise.resolve().then(function () {\n");
        sb.append("      return tr.sendRequest('egress.approvals', {}, opts);\n");
        sb.append("    }).then(function (ap) {\n");
        sb.append("      if (!running || !ap || ap.error || ap.ok === false) return;\n");
        sb.append("      var pending = Array.isArray(ap.pending_approvals) ? ap.pending_approvals : ap.pending;\n");
        sb.append("      var list = Array.isArray(pending) ? pending : (Array.isArray(ap.approvals) ? ap.approvals : ap.items);\n");
        sb.append("      if (!Array.isArray(list)) return;\n");
        sb.append("      var previous = deferredApprovalIds;\n");
        sb.append("      deferredApprovalIds = new Set();\n");
        sb.append("      for (var i = 0; i < list.length; i++) {\n");
        sb.append("        var it = list[i];\n");
        sb.append("        if (!it || (it.status !== 'pending' && !(list === pending && it.status == null)) || it.decision || it.decided_at != null || it.resolved_at != null) continue;\n");
        sb.append("        var aid = String(it.approval_id || it.approvalId || it.id || '');\n");
        sb.append("        if (!aid || seenApprovalIds.has(aid)) continue;\n");
        sb.append("        var assistant = window.__museAutoApprove;\n");
        sb.append("        if (!seedOnly && !previous.has(aid) && assistant && assistant.mayHandle && assistant.mayHandle(it)) {\n");
        sb.append("          deferredApprovalIds.add(aid);\n");
        sb.append("          continue;\n");
        sb.append("        }\n");
        sb.append("        seenApprovalIds.add(aid);\n");
        sb.append("        if (!seedOnly && armed) {\n");
        sb.append("          var t = norm(it.title || it.summary || it.reason || '');\n");
        sb.append("          emit('approval', list.length, t, t);\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("    }).catch(function () {}).then(function () { rpcBusy = false; });\n");
        sb.append("  }\n");
        sb.append("  function checkNow() {\n");
        sb.append("    if (!running) return;\n");
        sb.append("    var tc = readTitleUnread();\n");
        sb.append("    var dots = countUnreadDots();\n");
        sb.append("    var snippet = isStreamingNow() ? '' : readLatestAssistantSnippet();\n");
        sb.append("    if (!armed) {\n");
        sb.append("      lastTitleCount = tc;\n");
        sb.append("      lastUnreadDots = dots;\n");
        sb.append("      if (snippet) lastAssistantSig = snippet;\n");
        sb.append("      return;\n");
        sb.append("    }\n");
        sb.append("    var titleIncreased = tc > lastTitleCount;\n");
        sb.append("    var dotsIncreased = dots > lastUnreadDots;\n");
        sb.append("    var msgChanged = snippet && snippet.length >= 4 && snippet !== lastAssistantSig;\n");
        sb.append("    lastTitleCount = tc;\n");
        sb.append("    lastUnreadDots = dots;\n");
        sb.append("    if (snippet) lastAssistantSig = snippet;\n");
        sb.append("    if (titleIncreased || dotsIncreased || msgChanged) {\n");
        sb.append("      emit('message', Math.max(tc, dots, 1), '', snippet);\n");
        sb.append("    }\n");
        sb.append("    pollPendingApprovals(false);\n");
        sb.append("  }\n");
        sb.append("  function start() {\n");
        sb.append("    if (running) return;\n");
        sb.append("    running = true;\n");
        sb.append("    armed = false;\n");
        sb.append("    lastTitleCount = readTitleUnread();\n");
        sb.append("    lastUnreadDots = countUnreadDots();\n");
        sb.append("    lastAssistantSig = readLatestAssistantSnippet();\n");
        sb.append("    pollPendingApprovals(true);\n");
        sb.append("    armTimer = setTimeout(function () {\n");
        sb.append("      armTimer = null;\n");
        sb.append("      if (!running) return;\n");
        sb.append("      lastTitleCount = readTitleUnread();\n");
        sb.append("      lastUnreadDots = countUnreadDots();\n");
        sb.append("      var s = readLatestAssistantSnippet();\n");
        sb.append("      if (s) lastAssistantSig = s;\n");
        sb.append("      armed = true;\n");
        sb.append("    }, ARM_DELAY_MS);\n");
        sb.append("    try {\n");
        sb.append("      var titleEl = document.querySelector('title');\n");
        sb.append("      if (titleEl) {\n");
        sb.append("        titleObs = new MutationObserver(checkNow);\n");
        sb.append("        titleObs.observe(titleEl, { childList: true, characterData: true, subtree: true });\n");
        sb.append("      }\n");
        sb.append("    } catch (e) {}\n");
        sb.append("    pollTimer = setInterval(checkNow, POLL_MS);\n");
        sb.append("  }\n");
        sb.append("  function stop() {\n");
        sb.append("    running = false;\n");
        sb.append("    armed = false;\n");
        sb.append("    if (armTimer) { clearTimeout(armTimer); armTimer = null; }\n");
        sb.append("    if (pollTimer) { clearInterval(pollTimer); pollTimer = null; }\n");
        sb.append("    if (titleObs) { try { titleObs.disconnect(); } catch (e) {} titleObs = null; }\n");
        sb.append("  }\n");
        sb.append("  window.__museNotifyProbe = { version: VERSION, start: start, stop: stop };\n");
        sb.append("})();\n");
        return sb.toString();
    }
}
