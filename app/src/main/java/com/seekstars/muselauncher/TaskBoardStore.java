package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.net.URI;
import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 跨账号主任务面板状态存储：汇总各账号发起的聊天任务（进行中 / 待审核 / 已完成）。
 * 支持首页 "/" 到具体对话 "/chat/..." 的无缝 key 迁移、去重、上限裁剪及可选本地 JSON 快照持久化。
 */
public final class TaskBoardStore {

    public static final int MAX_TASKS = 150;
    public static final int SNAPSHOT_SCHEMA_VERSION = 1;
    public static final int MAX_SNAPSHOT_JSON_CHARS = 128 * 1024;
    private static final int MAX_PERSISTED_LOAD_CHARS = MAX_SNAPSHOT_JSON_CHARS * 4;
    private static final int MAX_PERSISTED_URL_CHARS = 2048;
    private static final long HOME_TO_CHAT_MIGRATION_WINDOW_MS = 15_000L;
    private static final String EVICTED_SUMMARY = "页面已休眠回收，点击查看最新状态";

    public enum State {
        RUNNING(0),
        NEEDS_REVIEW(1),
        COMPLETED(2);

        public final int rank;

        State(int rank) {
            this.rank = rank;
        }
    }

    public static final class TaskBrief {
        public final String key;
        public final long accountId;
        public final String chatUrl;
        public final String title;
        public final String summary;
        public final State state;
        public final long startedAtMs;
        public final long updatedAtMs;
        public final long completedAtMs;
        public final boolean evicted;
        public final boolean isRead;
        public final long readAtMs;

        public TaskBrief(
                String key,
                long accountId,
                String chatUrl,
                String title,
                String summary,
                State state,
                long startedAtMs,
                long updatedAtMs,
                long completedAtMs,
                boolean evicted) {
            this(key, accountId, chatUrl, title, summary, state, startedAtMs,
                    updatedAtMs, completedAtMs, evicted, false, 0L);
        }

        private TaskBrief(
                String key,
                long accountId,
                String chatUrl,
                String title,
                String summary,
                State state,
                long startedAtMs,
                long updatedAtMs,
                long completedAtMs,
                boolean evicted,
                boolean isRead,
                long readAtMs) {
            this.key = key;
            this.accountId = accountId;
            this.chatUrl = chatUrl;
            this.title = title;
            this.summary = summary;
            this.state = state;
            this.startedAtMs = startedAtMs;
            this.updatedAtMs = updatedAtMs;
            this.completedAtMs = completedAtMs;
            this.evicted = evicted;
            this.isRead = isRead;
            this.readAtMs = readAtMs;
        }

        TaskBrief copyWith(
                String newKey,
                String newChatUrl,
                String newTitle,
                String newSummary,
                State newState,
                long newStartedAtMs,
                long newUpdatedAtMs,
                long newCompletedAtMs,
                boolean newEvicted) {
            return new TaskBrief(
                    newKey,
                    accountId,
                    newChatUrl,
                    newTitle,
                    newSummary,
                    newState,
                    newStartedAtMs,
                    newUpdatedAtMs,
                    newCompletedAtMs,
                    newEvicted,
                    isRead,
                    readAtMs);
        }

        TaskBrief copyWithRead(boolean newIsRead, long newReadAtMs) {
            return new TaskBrief(key, accountId, chatUrl, title, summary, state, startedAtMs,
                    updatedAtMs, completedAtMs, evicted, newIsRead, newReadAtMs);
        }
    }

    public static final class Snapshot {
        public final List<TaskBrief> tasks;
        public final int runningCount;
        public final int needsReviewCount;
        public final int completedCount;
        public final int unreadCount;
        public final int attentionCount;

        public Snapshot(List<TaskBrief> tasks, int runningCount, int needsReviewCount, int completedCount) {
            this(tasks, runningCount, needsReviewCount, completedCount, 0, 0);
        }

        public Snapshot(List<TaskBrief> tasks, int runningCount, int needsReviewCount, int completedCount,
                        int unreadCount, int attentionCount) {
            this.tasks = Collections.unmodifiableList(tasks);
            this.runningCount = runningCount;
            this.needsReviewCount = needsReviewCount;
            this.completedCount = completedCount;
            this.unreadCount = unreadCount;
            this.attentionCount = attentionCount;
        }

        public int activeCount() {
            return runningCount + needsReviewCount;
        }

        public int totalCount() {
            return tasks.size();
        }
    }

    public static final class ParsedTaskEvent {
        public final String type;
        public final String url;
        public final String title;
        public final String summary;

        public ParsedTaskEvent(String type, String url, String title, String summary) {
            this.type = type;
            this.url = url;
            this.title = title;
            this.summary = summary;
        }
    }

    private final Object gate = new Object();
    private final Map<String, TaskBrief> tasks = new HashMap<>();
    // Only history may be serialized. The live panel can include private turns.
    private final Map<String, TaskBrief> history = new HashMap<>();
    private final Map<String, TaskBrief> privateTurns = new HashMap<>();
    private AccountsStore persistenceStore;

    public TaskBoardStore() {
        this(null);
    }

    public TaskBoardStore(AccountsStore accountsStore) {
        if (accountsStore != null) {
            attachAccountsStore(accountsStore);
        }
    }

    /**
     * 绑定账号持久化存储以启用跨重启任务快照恢复与写盘；传 null 解除持久化绑定（保留当前内存状态）。
     */
    public void attachAccountsStore(AccountsStore accountsStore) {
        synchronized (gate) {
            this.persistenceStore = accountsStore;
            if (accountsStore == null) return;
            List<TaskBrief> restored = parseSnapshotJson(safeReadSnapshotJson(accountsStore));
            boolean hadInMemory = !tasks.isEmpty();
            boolean normalize = false;
            history.clear();
            boolean saving = accountsStore.isTaskHistoryEnabled();
            if (!saving) {
                for (String key : tasks.keySet()) privateTurns.putIfAbsent(key, null);
            }
            for (TaskBrief brief : restored) {
                if (!hadInMemory && brief.state != State.COMPLETED && !brief.evicted) {
                    brief = brief.copyWith(brief.key, brief.chatUrl, brief.title, EVICTED_SUMMARY,
                            brief.state, brief.startedAtMs, brief.updatedAtMs, brief.completedAtMs, true);
                    normalize = true;
                }
                history.put(brief.key, brief);
                mergeLoadedTaskLocked(brief);
                if (tasks.get(brief.key) == brief) privateTurns.remove(brief.key);
            }
            if (saving) {
                for (TaskBrief task : tasks.values()) {
                    if (!privateTurns.containsKey(task.key)) history.put(task.key, task);
                }
            }
            trimIfNeeded(tasks);
            trimIfNeeded(history);
            if (saving && (normalize || hadInMemory)) persistLocked();
        }
    }

    public static String normalizeChatUrl(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return "";
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null) return "";
            String ls = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(ls) && !"https".equals(ls)) return "";
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return "";
            host = host.toLowerCase(Locale.ROOT);
            while (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
            if (host.isEmpty()) return "";
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            } else if (path.length() > 1) {
                while (path.length() > 1 && path.endsWith("/")) {
                    path = path.substring(0, path.length() - 1);
                }
            }
            int port = uri.getPort();
            boolean defaultPort = port < 0
                    || ("http".equals(ls) && port == 80)
                    || ("https".equals(ls) && port == 443);
            String portPart = defaultPort ? "" : ":" + port;
            return ls + "://" + host + portPart + path;
        } catch (Exception ignored) {
            return "";
        }
    }

    public static String buildKey(long accountId, String chatUrl) {
        String normalized = normalizeChatUrl(chatUrl);
        if (normalized.isEmpty()) return accountId + ":/";
        return accountId + ":" + normalized;
    }

    private static boolean isRootHomeUrl(String chatUrl) {
        String normalized = normalizeChatUrl(chatUrl);
        if (normalized.isEmpty()) return true;
        try {
            URI uri = URI.create(normalized);
            String path = uri.getRawPath();
            return path == null || path.isEmpty() || "/".equals(path);
        } catch (Exception ignored) {
            return true;
        }
    }

    public static ParsedTaskEvent parseEventJson(String json) {
        if (json == null || json.trim().isEmpty()) return null;
        try {
            Object parsed = new JSONTokener(json.trim()).nextValue();
            if (parsed instanceof String inner) {
                String trimmedInner = inner.trim();
                if (trimmedInner.isEmpty()) return null;
                parsed = new JSONTokener(trimmedInner).nextValue();
            }
            if (!(parsed instanceof JSONObject obj)) return null;
            if (!Boolean.TRUE.equals(obj.opt("__museTask"))) return null;
            String type = optStringStrict(obj, "type").trim().toLowerCase(Locale.ROOT);
            if (!"started".equals(type)
                    && !"progress".equals(type)
                    && !"review".equals(type)
                    && !"completed".equals(type)) {
                return null;
            }
            return new ParsedTaskEvent(
                    type,
                    optStringStrict(obj, "url"),
                    optStringStrict(obj, "title"),
                    optStringStrict(obj, "summary"));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String optStringStrict(JSONObject obj, String key) {
        if (obj.isNull(key)) return "";
        Object val = obj.opt(key);
        return (val instanceof String s) ? s : "";
    }

    public boolean reportEvent(
            long accountId,
            String eventType,
            String chatUrl,
            String title,
            String summary,
            long nowMs) {
        if (accountId <= 0 || eventType == null || eventType.trim().isEmpty()) return false;
        String type = eventType.trim().toLowerCase(Locale.ROOT);
        String cleanUrl = normalizeChatUrl(chatUrl);
        boolean hasMuseUrl = MuseUrlHelper.isMusePage(cleanUrl);
        String cleanTitle = truncateText(title, 48);
        String cleanSummary = truncateText(summary, 80);

        synchronized (gate) {
            switch (type) {
                case "started": {
                    if (!hasMuseUrl) return false;
                    String key = buildKey(accountId, cleanUrl);
                    TaskBrief migrated = tryFindRecentHomeTask(accountId, cleanUrl, nowMs);
                    if (migrated != null && !migrated.key.equals(key)) {
                        String resolvedTitle = !cleanTitle.isEmpty() ? cleanTitle : migrated.title;
                        recordTurnLocked(migrated, migrated.copyWith(
                                key,
                                cleanUrl,
                                resolvedTitle.isEmpty() ? "新对话任务" : resolvedTitle,
                                cleanSummary.isEmpty() ? "正在生成回复…" : cleanSummary,
                                State.RUNNING,
                                migrated.startedAtMs,
                                nowMs,
                                0L,
                                false).copyWithRead(false, 0L));
                        return true;
                    }

                    TaskBrief existing = tasks.get(key);
                    if (privateTurns.containsKey(key)) existing = null;
                    String finalTitle = !cleanTitle.isEmpty()
                            ? cleanTitle
                            : (existing != null && !existing.title.isEmpty() ? existing.title : "新对话任务");
                    long startedAt = existing != null && existing.state != State.COMPLETED
                            ? existing.startedAtMs
                            : nowMs;
                    recordTurnLocked(null, new TaskBrief(
                            key,
                            accountId,
                            cleanUrl,
                            finalTitle,
                            cleanSummary.isEmpty() ? "正在生成回复…" : cleanSummary,
                            State.RUNNING,
                            startedAt,
                            nowMs,
                            0L,
                            false));
                    return true;
                }

                case "progress": {
                    if (!hasMuseUrl) return false;
                    String key = buildKey(accountId, cleanUrl);
                    TaskBrief target = findActiveTask(accountId, key);
                    if (target == null) target = tryFindRecentHomeTask(accountId, cleanUrl, nowMs);
                    if (target == null) return false;
                    recordTurnLocked(target, target.copyWith(
                            key,
                            cleanUrl,
                            target.title,
                            !cleanSummary.isEmpty() ? cleanSummary : target.summary,
                            State.RUNNING,
                            target.startedAtMs,
                            nowMs,
                            target.completedAtMs,
                            false));
                    return true;
                }

                case "review": {
                    String key = hasMuseUrl ? buildKey(accountId, cleanUrl) : "";
                    TaskBrief target = !key.isEmpty() ? findActiveTask(accountId, key) : null;
                    if (target == null && hasMuseUrl) target = tryFindRecentHomeTask(accountId, cleanUrl, nowMs);
                    if (target == null && !hasMuseUrl) target = findLatestActiveTask(accountId);

                    if (target == null) {
                        if (!hasMuseUrl) return false;
                        recordTurnLocked(null, new TaskBrief(
                                key,
                                accountId,
                                cleanUrl,
                                cleanTitle.isEmpty() ? "等待审批" : cleanTitle,
                                cleanSummary.isEmpty() ? "等待审核确认" : cleanSummary,
                                State.NEEDS_REVIEW,
                                nowMs,
                                nowMs,
                                0L,
                                false));
                        return true;
                    }

                    boolean migrateKey = !key.isEmpty()
                            && !target.key.equals(key)
                            && isRootHomeUrl(target.chatUrl)
                            && !isRootHomeUrl(cleanUrl);
                    String finalKey = migrateKey ? key : target.key;
                    recordTurnLocked(target, target.copyWith(
                            finalKey,
                            migrateKey ? cleanUrl : target.chatUrl,
                            target.title,
                            cleanSummary.isEmpty() ? "等待审核确认" : cleanSummary,
                            State.NEEDS_REVIEW,
                            target.startedAtMs,
                            nowMs,
                            target.completedAtMs,
                            false).copyWithRead(false, 0L));
                    return true;
                }

                case "completed": {
                    String key = hasMuseUrl ? buildKey(accountId, cleanUrl) : "";
                    TaskBrief target = !key.isEmpty() ? findActiveTask(accountId, key) : null;
                    if (target == null && hasMuseUrl) target = tryFindRecentHomeTask(accountId, cleanUrl, nowMs);
                    if (target == null && !hasMuseUrl) target = findLatestActiveTask(accountId);
                    if (target == null) return false;

                    boolean migrateKey = !key.isEmpty()
                            && !target.key.equals(key)
                            && isRootHomeUrl(target.chatUrl)
                            && !isRootHomeUrl(cleanUrl);
                    String finalKey = migrateKey ? key : target.key;
                    recordTurnLocked(target, target.copyWith(
                            finalKey,
                            migrateKey ? cleanUrl : target.chatUrl,
                            target.title,
                            !cleanSummary.isEmpty() ? cleanSummary : "回复已完成",
                            State.COMPLETED,
                            target.startedAtMs,
                            nowMs,
                            nowMs,
                            false).copyWithRead(false, 0L));
                    return true;
                }

                default:
                    return false;
            }
        }
    }

    private void recordTurnLocked(TaskBrief previous, TaskBrief next) {
        boolean saving = persistenceStore == null || persistenceStore.isTaskHistoryEnabled();
        boolean wasPrivate = previous != null && privateTurns.containsKey(previous.key);
        TaskBrief original = previous != null ? privateTurns.remove(previous.key) : null;
        boolean migrating = previous != null && !previous.key.equals(next.key);
        if (migrating) tasks.remove(previous.key);
        tasks.put(next.key, next);
        if (!saving || wasPrivate) {
            // Follow a private turn across URL changes. Remember its prior home snapshot for deletion.
            if (migrating && original == null) original = history.get(previous.key);
            privateTurns.put(next.key, original);
        } else {
            privateTurns.remove(next.key);
            if (migrating) history.remove(previous.key);
            history.put(next.key, next);
            trimIfNeeded(history);
            persistLocked();
        }
        trimIfNeeded(tasks);
    }

    public boolean remove(String key) {
        if (key == null || key.isEmpty()) return false;
        synchronized (gate) {
            boolean removed = tasks.remove(key) != null;
            TaskBrief original = privateTurns.remove(key);
            boolean changed = history.remove(key) != null;
            if (original != null && history.get(original.key) == original) {
                history.remove(original.key);
                changed = true;
            }
            if (changed) persistLocked();
            return removed || changed;
        }
    }

    /** Marks one task as read after the target conversation has been confirmed open. */
    public boolean markRead(String key, long readAtMs) {
        if (key == null || key.isEmpty()) return false;
        synchronized (gate) {
            TaskBrief task = tasks.get(key);
            if (task == null || task.isRead) return false;
            TaskBrief read = task.copyWithRead(true, Math.max(0L, readAtMs));
            tasks.put(key, read);
            if (history.replace(key, task, read)) persistLocked();
            return true;
        }
    }

    public int clearAll() {
        synchronized (gate) {
            int count = tasks.size();
            tasks.clear();
            history.clear();
            privateTurns.clear();
            AccountsStore store = persistenceStore;
            if (store != null && (count > 0 || !safeReadSnapshotJson(store).isEmpty())) {
                persistLocked();
            }
            return count;
        }
    }

    public int removeByAccount(long accountId) {
        synchronized (gate) {
            int count = tasks.size();
            tasks.values().removeIf(task -> task.accountId == accountId);
            privateTurns.keySet().retainAll(tasks.keySet());
            int removed = count - tasks.size();
            if (history.values().removeIf(task -> task.accountId == accountId)) persistLocked();
            return removed;
        }
    }

    public void markEvicted(long accountId) {
        synchronized (gate) {
            List<TaskBrief> toUpdate = new ArrayList<>();
            for (TaskBrief entry : tasks.values()) {
                if (entry.accountId == accountId && entry.state != State.COMPLETED) {
                    if (!entry.evicted || !EVICTED_SUMMARY.equals(entry.summary)) {
                        toUpdate.add(entry);
                    }
                }
            }
            if (toUpdate.isEmpty()) return;
            boolean changed = false;
            for (TaskBrief entry : toUpdate) {
                TaskBrief evicted = entry.copyWith(
                        entry.key,
                        entry.chatUrl,
                        entry.title,
                        EVICTED_SUMMARY,
                        entry.state,
                        entry.startedAtMs,
                        entry.updatedAtMs,
                        entry.completedAtMs,
                        true);
                tasks.put(entry.key, evicted);
                changed |= history.replace(entry.key, entry, evicted);
            }
            if (changed && persistenceStore != null && persistenceStore.isTaskHistoryEnabled()) persistLocked();
        }
    }

    public boolean hasRunningTask(long accountId) {
        synchronized (gate) {
            for (TaskBrief t : tasks.values()) {
                if (t.accountId == accountId && !t.evicted && t.state != State.COMPLETED) {
                    return true;
                }
            }
            return false;
        }
    }

    public boolean hasAnyRunningTask() {
        synchronized (gate) {
            for (TaskBrief t : tasks.values()) {
                if (!t.evicted && t.state != State.COMPLETED) {
                    return true;
                }
            }
            return false;
        }
    }

    public Snapshot snapshot() {
        synchronized (gate) {
            List<TaskBrief> ordered = orderedTasksLocked(tasks);
            int running = 0;
            int review = 0;
            int completed = 0;
            int unread = 0;
            int attention = 0;
            for (TaskBrief t : ordered) {
                if (t.state == State.NEEDS_REVIEW) review++;
                else if (t.state == State.RUNNING) running++;
                else completed++;
                if (!t.isRead) unread++;
                if (!t.isRead || t.state == State.NEEDS_REVIEW) attention++;
            }
            return new Snapshot(ordered, running, review, completed, unread, attention);
        }
    }

    private static List<TaskBrief> orderedTasksLocked(Map<String, TaskBrief> tasks) {
        List<TaskBrief> ordered = new ArrayList<>(tasks.values());
        ordered.sort(Comparator
                .comparingInt((TaskBrief t) -> sortRank(t.state))
                .thenComparing(Comparator.comparingLong((TaskBrief t) -> t.updatedAtMs).reversed())
                .thenComparing(t -> t.key));
        return ordered;
    }

    private void mergeLoadedTaskLocked(TaskBrief brief) {
        TaskBrief existing = tasks.get(brief.key);
        if (existing == null
                || brief.updatedAtMs > existing.updatedAtMs
                || (brief.updatedAtMs == existing.updatedAtMs
                        && sortRank(brief.state) < sortRank(existing.state))) {
            tasks.put(brief.key, brief);
        }
    }

    private static String safeReadSnapshotJson(AccountsStore store) {
        try {
            String raw = store.getTaskBoardSnapshotJson();
            return raw == null ? "" : raw;
        } catch (Exception ignored) {
            return "";
        }
    }

    private void persistLocked() {
        AccountsStore store = persistenceStore;
        if (store == null) return;
        try {
            String json = serializeBoundedSnapshot(orderedTasksLocked(history));
            if (json != null) {
                store.setTaskBoardSnapshotJson(json);
            }
        } catch (Exception ignored) {
        }
    }

    static String serializeBoundedSnapshot(List<TaskBrief> ordered) {
        if (ordered == null || ordered.isEmpty()) return "";
        List<TaskBrief> candidates = new ArrayList<>(ordered.size());
        for (TaskBrief t : ordered) {
            if (t != null) candidates.add(t);
        }
        while (candidates.size() > MAX_TASKS) {
            TaskBrief victim = selectEvictionVictim(candidates);
            if (victim == null) break;
            candidates.remove(victim);
        }
        if (candidates.isEmpty()) return "";

        String prefix = "{\"schemaVersion\":" + SNAPSHOT_SCHEMA_VERSION + ",\"tasks\":[";
        String suffix = "]}";
        int envelopeChars = prefix.length() + suffix.length();

        List<String> encodedItems = new ArrayList<>(candidates.size());
        int totalChars = envelopeChars;
        for (int i = 0; i < candidates.size(); i++) {
            String itemJson = encodeTaskBriefJson(candidates.get(i));
            if (itemJson == null) return null;
            encodedItems.add(itemJson);
            totalChars += itemJson.length();
            if (i > 0) totalChars += 1;
        }

        while (totalChars > MAX_SNAPSHOT_JSON_CHARS && !candidates.isEmpty()) {
            TaskBrief victim = selectEvictionVictim(candidates);
            if (victim == null) break;
            int idx = candidates.indexOf(victim);
            if (idx < 0) break;
            candidates.remove(idx);
            String removedJson = encodedItems.remove(idx);
            totalChars -= removedJson.length();
            if (!candidates.isEmpty()) {
                totalChars -= 1;
            }
        }
        if (candidates.isEmpty()) return "";

        StringBuilder sb = new StringBuilder(Math.max(envelopeChars, totalChars));
        sb.append(prefix);
        for (int i = 0; i < encodedItems.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(encodedItems.get(i));
        }
        sb.append(suffix);
        return sb.toString();
    }

    private static String encodeTaskBriefJson(TaskBrief t) {
        try {
            JSONObject o = new JSONObject();
            o.put("accountId", t.accountId);
            o.put("chatUrl", t.chatUrl);
            o.put("title", t.title);
            o.put("summary", t.summary);
            o.put("state", t.state.name());
            o.put("startedAtMs", t.startedAtMs);
            o.put("updatedAtMs", t.updatedAtMs);
            o.put("completedAtMs", t.completedAtMs);
            if (t.evicted) o.put("evicted", true);
            o.put("isRead", t.isRead);
            o.put("readAtMs", t.isRead ? t.readAtMs : 0L);
            return o.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    static List<TaskBrief> parseSnapshotJson(String raw) {
        if (raw == null) return Collections.emptyList();
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_PERSISTED_LOAD_CHARS) {
            return Collections.emptyList();
        }
        try {
            JSONTokener tokener = new JSONTokener(trimmed);
            Object parsed = tokener.nextValue();
            if (!(parsed instanceof JSONObject root)) return Collections.emptyList();
            if (tokener.nextClean() != 0) return Collections.emptyList();

            long version = optExactLong(root, "schemaVersion", -1L);
            if (version != SNAPSHOT_SCHEMA_VERSION) return Collections.emptyList();

            Object tasksVal = root.opt("tasks");
            if (!(tasksVal instanceof JSONArray arr)) return Collections.emptyList();

            List<TaskBrief> out = new ArrayList<>(Math.min(arr.length(), MAX_TASKS));
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.opt(i);
                if (!(item instanceof JSONObject obj)) continue;
                TaskBrief brief = parseTaskBriefObject(obj);
                if (brief != null) out.add(brief);
            }
            return out;
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
    }

    private static TaskBrief parseTaskBriefObject(JSONObject obj) {
        long accountId = optExactLong(obj, "accountId", -1L);
        if (accountId <= 0L) return null;

        String rawUrl = optStringStrict(obj, "chatUrl");
        if (rawUrl.isEmpty() || rawUrl.length() > MAX_PERSISTED_URL_CHARS) return null;
        String cleanUrl = normalizeChatUrl(rawUrl);
        if (cleanUrl.isEmpty()
                || cleanUrl.length() > MAX_PERSISTED_URL_CHARS
                || !MuseUrlHelper.isMusePage(cleanUrl)) {
            return null;
        }

        State state = parseState(optStringStrict(obj, "state"));
        if (state == null) return null;

        String title = truncateText(optStringStrict(obj, "title"), 48);
        if (title.isEmpty()) {
            title = state == State.NEEDS_REVIEW ? "等待审批" : "新对话任务";
        }
        String summary = truncateText(optStringStrict(obj, "summary"), 80);

        long startedAtMs = Math.max(0L, optExactLong(obj, "startedAtMs", 0L));
        long updatedAtMs = Math.max(0L, optExactLong(obj, "updatedAtMs", startedAtMs));
        if (startedAtMs == 0L && updatedAtMs > 0L) startedAtMs = updatedAtMs;
        long completedAtMs = state == State.COMPLETED
                ? Math.max(0L, optExactLong(obj, "completedAtMs", updatedAtMs))
                : 0L;
        boolean evicted = state != State.COMPLETED && optBooleanStrict(obj, "evicted", false);
        boolean isRead = optBooleanStrict(obj, "isRead", false);
        long readAtMs = isRead ? Math.max(0L, optExactLong(obj, "readAtMs", 0L)) : 0L;

        String key = buildKey(accountId, cleanUrl);
        return new TaskBrief(
                key,
                accountId,
                cleanUrl,
                title,
                summary,
                state,
                startedAtMs,
                updatedAtMs,
                completedAtMs,
                evicted,
                isRead,
                readAtMs);
    }

    private static State parseState(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "RUNNING":
                return State.RUNNING;
            case "NEEDS_REVIEW":
                return State.NEEDS_REVIEW;
            case "COMPLETED":
                return State.COMPLETED;
            default:
                return null;
        }
    }

    private static long optExactLong(JSONObject obj, String key, long fallback) {
        if (obj.isNull(key)) return fallback;
        Object val = obj.opt(key);
        if (val instanceof Long l) return l;
        if (val instanceof Integer i) return i.longValue();
        if (val instanceof Short s) return s.longValue();
        if (val instanceof Byte b) return b.longValue();
        if (val instanceof Number n) {
            double d = n.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) return fallback;
            long asLong = n.longValue();
            if ((double) asLong == d) return asLong;
        }
        return fallback;
    }

    private static boolean optBooleanStrict(JSONObject obj, String key, boolean fallback) {
        if (obj.isNull(key)) return fallback;
        Object val = obj.opt(key);
        return (val instanceof Boolean b) ? b : fallback;
    }

    private TaskBrief findActiveTask(long accountId, String key) {
        TaskBrief found = tasks.get(key);
        return (found != null && found.accountId == accountId && found.state != State.COMPLETED)
                ? found : null;
    }

    private TaskBrief tryFindRecentHomeTask(long accountId, String newUrl, long nowMs) {
        if (isRootHomeUrl(newUrl)) return null;
        TaskBrief best = null;
        for (TaskBrief t : tasks.values()) {
            if (t.accountId == accountId
                    && t.state != State.COMPLETED
                    && !t.evicted
                    && isRootHomeUrl(t.chatUrl)
                    && nowMs - t.updatedAtMs <= HOME_TO_CHAT_MIGRATION_WINDOW_MS) {
                if (best == null || t.updatedAtMs > best.updatedAtMs) best = t;
            }
        }
        return best;
    }

    private TaskBrief findLatestActiveTask(long accountId) {
        TaskBrief best = null;
        for (TaskBrief t : tasks.values()) {
            if (t.accountId == accountId && t.state != State.COMPLETED && !t.evicted) {
                if (best == null || t.updatedAtMs > best.updatedAtMs) best = t;
            }
        }
        return best;
    }

    private void trimIfNeeded(Map<String, TaskBrief> tasks) {
        while (tasks.size() > MAX_TASKS) {
            TaskBrief victim = selectEvictionVictim(tasks.values());
            if (victim != null) {
                tasks.remove(victim.key);
                if (tasks == this.tasks) privateTurns.remove(victim.key);
            } else {
                break;
            }
        }
    }

    private static TaskBrief selectEvictionVictim(Iterable<TaskBrief> items) {
        TaskBrief oldestCompleted = null;
        TaskBrief oldestAny = null;
        for (TaskBrief t : items) {
            if (t.state == State.COMPLETED) {
                if (oldestCompleted == null || isOlderCompleted(t, oldestCompleted)) {
                    oldestCompleted = t;
                }
            }
            if (oldestAny == null || isOlderAny(t, oldestAny)) {
                oldestAny = t;
            }
        }
        return oldestCompleted != null ? oldestCompleted : oldestAny;
    }

    private static boolean isOlderCompleted(TaskBrief candidate, TaskBrief current) {
        if (candidate.completedAtMs != current.completedAtMs) {
            return candidate.completedAtMs < current.completedAtMs;
        }
        if (candidate.updatedAtMs != current.updatedAtMs) {
            return candidate.updatedAtMs < current.updatedAtMs;
        }
        return candidate.key.compareTo(current.key) < 0;
    }

    private static boolean isOlderAny(TaskBrief candidate, TaskBrief current) {
        if (candidate.updatedAtMs != current.updatedAtMs) {
            return candidate.updatedAtMs < current.updatedAtMs;
        }
        if (candidate.startedAtMs != current.startedAtMs) {
            return candidate.startedAtMs < current.startedAtMs;
        }
        return candidate.key.compareTo(current.key) < 0;
    }

    private static int sortRank(State state) {
        if (state == State.NEEDS_REVIEW) return 0;
        if (state == State.RUNNING) return 1;
        return 2;
    }

    private static String truncateText(String raw, int maxElements) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String normalized = collapseWhitespace(raw);
        if (normalized.isEmpty()) return "";
        BreakIterator it = BreakIterator.getCharacterInstance(Locale.ROOT);
        it.setText(normalized);
        int start = it.first();
        int count = 0;
        for (int end = it.next(); end != BreakIterator.DONE; start = end, end = it.next()) {
            count++;
            if (count > maxElements) {
                return normalized.substring(0, start) + "…";
            }
        }
        return normalized;
    }

    private static String collapseWhitespace(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        boolean prevSpace = false;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (Character.isWhitespace(ch)) {
                if (!prevSpace && sb.length() > 0) sb.append(' ');
                prevSpace = true;
            } else {
                sb.append(ch);
                prevSpace = false;
            }
        }
        int len = sb.length();
        while (len > 0 && sb.charAt(len - 1) == ' ') len--;
        return sb.substring(0, len);
    }
}
