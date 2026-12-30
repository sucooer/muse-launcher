package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class TaskBoardStoreTest {

    private static KeyValueStore createFakeKv(Map<String, Object> backing) {
        return new KeyValueStore() {
            @Override public String getString(String k, String d) { Object v = backing.get(k); return v instanceof String ? (String) v : d; }
            @Override public long getLong(String k, long d) { Object v = backing.get(k); return v instanceof Long ? (Long) v : d; }
            @Override public boolean getBoolean(String k, boolean d) { Object v = backing.get(k); return v instanceof Boolean ? (Boolean) v : d; }
            @Override public void putAll(Map<String, Object> vals) { backing.putAll(vals); }
            @Override public void putString(String k, String v) { backing.put(k, v); }
            @Override public void putLong(String k, long v) { backing.put(k, v); }
            @Override public void putBoolean(String k, boolean v) { backing.put(k, v); }
        };
    }

    @Test
    public void historyPauseIsNotRetroactiveAcrossMigrationAndChatReuse() {
        AccountsStore prefs = new AccountsStore(createFakeKv(new HashMap<>()));
        TaskBoardStore board = new TaskBoardStore(prefs);
        String chat = "https://muse.ai/chat/old";
        String fresh = "https://muse.ai/chat/new";
        board.reportEvent(1, "started", chat, "old title", "", 1);
        board.reportEvent(1, "completed", chat, "", "old result", 2);
        String original = prefs.getTaskBoardSnapshotJson();
        prefs.setTaskHistoryEnabled(false);
        board.reportEvent(1, "started", chat, "private title", "", 3);
        board.reportEvent(2, "started", "https://muse.ai/", "private home", "", 4);
        assertEquals(original, prefs.getTaskBoardSnapshotJson());
        prefs.setTaskHistoryEnabled(true);
        assertTrue(board.reportEvent(2, "progress", fresh, "", "private progress", 5));
        assertTrue(board.reportEvent(2, "completed", fresh, "", "private result", 6));
        assertTrue(board.markRead(TaskBoardStore.buildKey(2, fresh), 7));
        board.reportEvent(1, "completed", chat, "", "private result", 8);
        board.reportEvent(3, "started", fresh, "public", "", 9);
        assertEquals(3, board.snapshot().totalCount());
        assertFalse(prefs.getTaskBoardSnapshotJson().contains("private"));
        TaskBoardStore.Snapshot restarted = new TaskBoardStore(prefs).snapshot();
        assertEquals(2, restarted.totalCount());
        assertEquals("old result", restarted.tasks.get(1).summary);
        board.reportEvent(1, "started", chat, "", "new round", 10);
        assertFalse(prefs.getTaskBoardSnapshotJson().contains("private"));
        assertTrue(prefs.getTaskBoardSnapshotJson().contains("new round"));
    }

    @Test
    public void pausedHistoryStillHonorsExplicitDeletionAndPrivateTurnLimit() {
        AccountsStore prefs = new AccountsStore(createFakeKv(new HashMap<>()));
        TaskBoardStore board = new TaskBoardStore(prefs);
        for (int i = 1; i <= 3; i++) board.reportEvent(i, "started", "https://muse.ai/", "saved", "", i);
        prefs.setTaskHistoryEnabled(false);
        String chat = "https://muse.ai/chat/moved";
        assertTrue(board.reportEvent(1, "progress", chat, "", "private", 5));
        assertTrue(board.remove(TaskBoardStore.buildKey(1, chat)));
        assertEquals(1, board.removeByAccount(2));
        for (int i = 0; i <= TaskBoardStore.MAX_TASKS; i++) {
            board.reportEvent(4, "started", "https://muse.ai/chat/" + i, "private", "", 20 + i);
        }
        assertEquals(TaskBoardStore.MAX_TASKS, board.snapshot().totalCount());
        TaskBoardStore.Snapshot restored = new TaskBoardStore(prefs).snapshot();
        assertEquals(1, restored.totalCount());
        assertEquals(3, restored.tasks.get(0).accountId);
        board.clearAll();
        assertEquals(0, new TaskBoardStore(prefs).snapshot().totalCount());
    }

    @Test
    public void lifecycleMigrationOrderingAndCleanupWork() {
        TaskBoardStore board = new TaskBoardStore();
        assertFalse(board.hasRunningTask(1));
        assertFalse(board.hasAnyRunningTask());

        // 1. 账号 1 从首页 "/" 发起任务，随后迁移到 "/chat/c100"
        assertTrue(board.reportEvent(1, "started", "https://muse.ai/", "帮我分析一下财报", "", 1_000L));
        assertTrue(board.hasRunningTask(1));
        assertTrue(board.hasAnyRunningTask());
        assertTrue(board.reportEvent(1, "progress", "https://muse.ai/chat/c100?ref=1#top", "", "正在检索…", 2_500L));

        TaskBoardStore.Snapshot snap = board.snapshot();
        assertEquals(1, snap.totalCount());
        assertEquals("1:https://muse.ai/chat/c100", snap.tasks.get(0).key);
        assertEquals("帮我分析一下财报", snap.tasks.get(0).title);
        assertEquals(TaskBoardStore.State.RUNNING, snap.tasks.get(0).state);

        // 2. 账号 2 触发审核（NEEDS_REVIEW 排最前）
        assertTrue(board.reportEvent(2, "started", "https://muse.ai/chat/c200", "跑一下构建脚本", "", 3_000L));
        assertTrue(board.reportEvent(2, "review", "https://muse.ai/chat/c200", "", "等待审核确认", 3_500L));

        // 3. 账号 1 完成（COMPLETED 排最后）
        assertTrue(board.reportEvent(1, "completed", "https://muse.ai/chat/c100", "", "已完成财务摘要", 4_000L));
        assertFalse(board.hasRunningTask(1));
        assertTrue(board.hasRunningTask(2));
        assertTrue(board.hasAnyRunningTask());

        snap = board.snapshot();
        assertEquals(2, snap.totalCount());
        assertEquals(0, snap.runningCount);
        assertEquals(1, snap.needsReviewCount);
        assertEquals(1, snap.completedCount);
        assertEquals(2, snap.tasks.get(0).accountId);
        assertEquals(TaskBoardStore.State.NEEDS_REVIEW, snap.tasks.get(0).state);
        assertEquals(1, snap.tasks.get(1).accountId);
        assertEquals(TaskBoardStore.State.COMPLETED, snap.tasks.get(1).state);

        // 4. markEvicted 使 hasRunningTask 返回 false（避免一直标为未休眠）
        board.markEvicted(2);
        assertFalse(board.hasRunningTask(2));
        assertFalse(board.hasAnyRunningTask());
        assertTrue(board.snapshot().tasks.get(0).evicted);

        // 5. 单独移除与全部清除
        assertTrue(board.remove(snap.tasks.get(1).key));
        assertEquals(1, board.snapshot().totalCount());
        assertEquals(1, board.clearAll());
        assertEquals(0, board.snapshot().totalCount());

        // 6. 按账号清理 + MAX_TASKS 上限裁剪
        for (int i = 0; i < TaskBoardStore.MAX_TASKS + 6; i++) {
            board.reportEvent(10 + (i % 3), "started", "https://muse.ai/chat/t" + i, "任务 " + i, "", 10_000L + i);
            board.reportEvent(10 + (i % 3), "completed", "https://muse.ai/chat/t" + i, "", "完成", 10_500L + i);
        }
        assertEquals(TaskBoardStore.MAX_TASKS, board.snapshot().totalCount());
        assertTrue(board.removeByAccount(10) > 0);
        for (TaskBoardStore.TaskBrief t : board.snapshot().tasks) {
            assertTrue(t.accountId != 10);
        }
    }

    @Test
    public void parseEventJson_validatesEnvelopeAndDoubleEncodedAndNullsSafely() {
        assertNull(TaskBoardStore.parseEventJson(null));
        assertNull(TaskBoardStore.parseEventJson("not json"));
        assertNull(TaskBoardStore.parseEventJson("{\"type\":\"started\"}"));
        assertNull(TaskBoardStore.parseEventJson("{\"__museTask\":true,\"type\":\"unknown\"}"));

        TaskBoardStore.ParsedTaskEvent direct = TaskBoardStore.parseEventJson(
                "{\"__museTask\":true,\"type\":\"review\",\"url\":\"https://muse.ai/chat/abc\",\"title\":null,\"summary\":\"需要点击始终允许\"}");
        assertNotNull(direct);
        assertEquals("review", direct.type);
        assertEquals("https://muse.ai/chat/abc", direct.url);
        assertEquals("", direct.title);
        assertEquals("需要点击始终允许", direct.summary);

        TaskBoardStore.ParsedTaskEvent nested = TaskBoardStore.parseEventJson(
                "\"{\\\"__museTask\\\":true,\\\"type\\\":\\\"started\\\",\\\"url\\\":\\\"https://muse.ai/\\\",\\\"title\\\":\\\"你好\\\"}\"");
        assertNotNull(nested);
        assertEquals("started", nested.type);
        assertEquals("https://muse.ai/", nested.url);
        assertEquals("你好", nested.title);
        assertEquals("", nested.summary);
    }

    @Test
    public void taskProbeHelper_generatesSafeIdempotentScriptWithoutWorkerOrReflow() {
        String start = TaskProbeHelper.buildSyncScript(true);
        String stop = TaskProbeHelper.buildSyncScript(false);

        assertTrue(start.contains("window.__museTaskProbe"));
        assertTrue(start.contains("window.__museTaskProbe.start()"));
        assertTrue(start.contains("getReader"));
        assertTrue(start.contains("STREAM_STALE_MS"));
        assertTrue(start.contains("更多允许选项"));
        assertFalse(start.contains("resp.clone"));
        assertFalse(start.contains("measureDomTextLen"));
        assertFalse(start.contains("new Worker"));
        assertFalse(start.contains("innerText"));

        assertTrue(stop.contains("window.__museTaskProbe.stop()"));
        assertFalse(stop.contains("window.__museTaskProbe.start()"));
    }

    @Test
    public void accountsStore_taskBoardToggle_defaultsFalseAndPersists() {
        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = new KeyValueStore() {
            @Override public String getString(String k, String d) { Object v = backing.get(k); return v instanceof String ? (String) v : d; }
            @Override public long getLong(String k, long d) { Object v = backing.get(k); return v instanceof Long ? (Long) v : d; }
            @Override public boolean getBoolean(String k, boolean d) { Object v = backing.get(k); return v instanceof Boolean ? (Boolean) v : d; }
            @Override public void putAll(Map<String, Object> vals) { backing.putAll(vals); }
            @Override public void putString(String k, String v) { backing.put(k, v); }
            @Override public void putLong(String k, long v) { backing.put(k, v); }
            @Override public void putBoolean(String k, boolean v) { backing.put(k, v); }
        };

        AccountsStore s1 = new AccountsStore(kv);
        assertFalse(s1.isTaskBoardEnabled());
        s1.setTaskBoardEnabled(true);
        assertTrue(s1.isTaskBoardEnabled());

        AccountsStore s2 = new AccountsStore(kv);
        assertTrue(s2.isTaskBoardEnabled());
        s2.setTaskBoardEnabled(false);
        assertFalse(s2.isTaskBoardEnabled());
    }

    @Test
    public void accountsStore_taskBoardSnapshot_defaultsEmptyAndPersists() {
        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = createFakeKv(backing);

        AccountsStore s1 = new AccountsStore(kv);
        assertEquals("", s1.getTaskBoardSnapshotJson());

        String payload = "{\"schemaVersion\":1,\"tasks\":[]}";
        s1.setTaskBoardSnapshotJson(payload);
        assertEquals(payload, s1.getTaskBoardSnapshotJson());

        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(payload, s2.getTaskBoardSnapshotJson());

        s2.setTaskBoardSnapshotJson(null);
        assertEquals("", s2.getTaskBoardSnapshotJson());
        assertEquals("", new AccountsStore(kv).getTaskBoardSnapshotJson());
    }

    @Test
    public void restartRoundTrip_preservesAllStatesFieldsAndLifecycleContinuation() {
        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = createFakeKv(backing);

        AccountsStore accounts1 = new AccountsStore(kv);
        TaskBoardStore board1 = new TaskBoardStore(accounts1);

        // 账号 1：首页 "/" 迁移到 "/chat/c100"，保持 RUNNING
        assertTrue(board1.reportEvent(1, "started", "https://muse.ai/", "财报分析", "", 1_000L));
        assertTrue(board1.reportEvent(1, "progress", "https://muse.ai/chat/c100?ref=1#top", "", "正在检索…", 2_500L));
        // 账号 2：待审核 NEEDS_REVIEW
        assertTrue(board1.reportEvent(2, "started", "https://muse.ai/chat/c200", "构建脚本", "", 3_000L));
        assertTrue(board1.reportEvent(2, "review", "https://muse.ai/chat/c200", "", "需要确认执行", 3_500L));
        // 账号 3：已完成 COMPLETED
        assertTrue(board1.reportEvent(3, "started", "https://muse.ai/chat/c300", "周报整理", "", 4_000L));
        assertTrue(board1.reportEvent(3, "completed", "https://muse.ai/chat/c300", "", "已输出摘要", 4_800L));
        // 账号 4：休眠回收（RUNNING + evicted=true）
        assertTrue(board1.reportEvent(4, "started", "https://muse.ai/chat/c400", "后台巡检", "", 5_000L));
        board1.markEvicted(4);

        // 模拟应用重启：新建 AccountsStore 与 TaskBoardStore
        AccountsStore accounts2 = new AccountsStore(kv);
        TaskBoardStore board2 = new TaskBoardStore(accounts2);
        TaskBoardStore.Snapshot snap = board2.snapshot();

        assertEquals(4, snap.totalCount());
        assertEquals(1, snap.needsReviewCount);
        assertEquals(2, snap.runningCount);
        assertEquals(1, snap.completedCount);
        assertFalse("restored tasks must not be treated as live WebView work", board2.hasRunningTask(1));
        assertFalse("restored review tasks have no live page either", board2.hasRunningTask(2));
        assertFalse(board2.hasRunningTask(3));
        assertFalse(board2.hasRunningTask(4));

        // 排序：NEEDS_REVIEW -> RUNNING(按 updatedAtMs 降序) -> COMPLETED
        TaskBoardStore.TaskBrief tReview = snap.tasks.get(0);
        assertEquals("2:https://muse.ai/chat/c200", tReview.key);
        assertEquals(TaskBoardStore.State.NEEDS_REVIEW, tReview.state);
        assertEquals("构建脚本", tReview.title);
        assertEquals(3_000L, tReview.startedAtMs);
        assertEquals(3_500L, tReview.updatedAtMs);
        assertEquals(0L, tReview.completedAtMs);
        assertTrue(tReview.evicted);
        assertEquals("页面已休眠回收，点击查看最新状态", tReview.summary);

        TaskBoardStore.TaskBrief tEvicted = snap.tasks.get(1);
        assertEquals("4:https://muse.ai/chat/c400", tEvicted.key);
        assertEquals(TaskBoardStore.State.RUNNING, tEvicted.state);
        assertTrue(tEvicted.evicted);
        assertEquals("页面已休眠回收，点击查看最新状态", tEvicted.summary);

        TaskBoardStore.TaskBrief tRunning = snap.tasks.get(2);
        assertEquals("1:https://muse.ai/chat/c100", tRunning.key);
        assertEquals(TaskBoardStore.State.RUNNING, tRunning.state);
        assertEquals("财报分析", tRunning.title);
        assertEquals("页面已休眠回收，点击查看最新状态", tRunning.summary);
        assertEquals(1_000L, tRunning.startedAtMs);
        assertEquals(2_500L, tRunning.updatedAtMs);

        TaskBoardStore.TaskBrief tDone = snap.tasks.get(3);
        assertEquals("3:https://muse.ai/chat/c300", tDone.key);
        assertEquals(TaskBoardStore.State.COMPLETED, tDone.state);
        assertEquals("周报整理", tDone.title);
        assertEquals("已输出摘要", tDone.summary);
        assertEquals(4_000L, tDone.startedAtMs);
        assertEquals(4_800L, tDone.updatedAtMs);
        assertEquals(4_800L, tDone.completedAtMs);
        assertFalse(tDone.evicted);

        // A URL-less late completion cannot guess which restored (hibernated) task was active.
        assertFalse(board2.reportEvent(1, "completed", "", "", "不应错误完成", 5_500L));

        // 重启后继续推进事件：账号 1 的任务完成后应保留原标题与 startedAtMs 并再次持久化
        assertTrue(board2.reportEvent(1, "completed", "https://muse.ai/chat/c100", "", "财报已完成", 6_000L));
        TaskBoardStore board3 = new TaskBoardStore();
        board3.attachAccountsStore(new AccountsStore(kv));
        TaskBoardStore.TaskBrief completedAfterRestart = null;
        for (TaskBoardStore.TaskBrief b : board3.snapshot().tasks) {
            if ("1:https://muse.ai/chat/c100".equals(b.key)) {
                completedAfterRestart = b;
                break;
            }
        }
        assertNotNull(completedAfterRestart);
        assertEquals(TaskBoardStore.State.COMPLETED, completedAfterRestart.state);
        assertEquals("财报分析", completedAfterRestart.title);
        assertEquals("财报已完成", completedAfterRestart.summary);
        assertEquals(1_000L, completedAfterRestart.startedAtMs);
        assertEquals(6_000L, completedAfterRestart.completedAtMs);
    }

    @Test
    public void readStatePersistsAndLifecycleEventsReopenAttention() {
        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = createFakeKv(backing);
        TaskBoardStore board = new TaskBoardStore(new AccountsStore(kv));
        String url = "https://muse.ai/chat/read-state";
        String key = TaskBoardStore.buildKey(1L, url);

        assertTrue(board.reportEvent(1L, "started", url, "Read state", "", 1_000L));
        assertTrue(board.markRead(key, 1_100L));
        assertTrue(board.reportEvent(1L, "progress", url, "", "Still working", 1_200L));
        assertTrue(board.snapshot().tasks.get(0).isRead);
        assertEquals(1_100L, board.snapshot().tasks.get(0).readAtMs);

        TaskBoardStore restored = new TaskBoardStore(new AccountsStore(kv));
        assertTrue(restored.snapshot().tasks.get(0).isRead);
        assertEquals(0, restored.snapshot().unreadCount);

        assertTrue(restored.reportEvent(1L, "review", url, "", "Approval needed", 1_300L));
        assertFalse(restored.snapshot().tasks.get(0).isRead);
        assertEquals(1, restored.snapshot().unreadCount);
        assertTrue(restored.markRead(key, 1_400L));
        assertEquals(0, restored.snapshot().unreadCount);
        assertEquals(1, restored.snapshot().attentionCount);

        assertTrue(restored.reportEvent(1L, "completed", url, "", "Done", 1_500L));
        assertFalse(restored.snapshot().tasks.get(0).isRead);
        assertEquals(1, restored.snapshot().unreadCount);
        assertTrue(restored.markRead(key, 1_600L));
        assertTrue(restored.reportEvent(1L, "started", url, "Restarted", "", 1_700L));
        assertFalse(restored.snapshot().tasks.get(0).isRead);
        assertEquals(1, restored.snapshot().unreadCount);
    }

    @Test
    public void retentionOverFiftyAcrossFiveAccounts_survivesRestartAndCapsAtMaxTasks() {
        assertTrue("MAX_TASKS must retain >50 and >=100 tasks", TaskBoardStore.MAX_TASKS >= 100);

        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = createFakeKv(backing);
        AccountsStore accounts1 = new AccountsStore(kv);
        TaskBoardStore board1 = new TaskBoardStore(accounts1);

        // 先写入 105 条任务（5 个账号 × 21 条，覆盖 >50 与 >=100 跨 5 账号留存）
        int initialTotal = 105;
        for (int i = 0; i < initialTotal; i++) {
            long accId = 1L + (i % 5);
            String url = "https://muse.ai/chat/t-" + i;
            long start = 10_000L + i * 10L;
            assertTrue(board1.reportEvent(accId, "started", url, "任务 " + i, "", start));
            if (i % 7 != 0) {
                assertTrue(board1.reportEvent(accId, "completed", url, "", "完成 " + i, start + 5L));
            }
        }

        assertEquals(initialTotal, board1.snapshot().totalCount());
        String persistedJson = accounts1.getTaskBoardSnapshotJson();
        assertFalse(persistedJson.isEmpty());
        assertTrue(persistedJson.length() <= TaskBoardStore.MAX_SNAPSHOT_JSON_CHARS);

        // 重启后全部 105 条任务及 5 个账号计数完整保留
        TaskBoardStore reloaded1 = new TaskBoardStore(new AccountsStore(kv));
        TaskBoardStore.Snapshot snap1 = reloaded1.snapshot();
        assertEquals(initialTotal, snap1.totalCount());
        Map<Long, Integer> perAccount = new HashMap<>();
        for (TaskBoardStore.TaskBrief t : snap1.tasks) {
            perAccount.put(t.accountId, perAccount.getOrDefault(t.accountId, 0) + 1);
        }
        assertEquals(5, perAccount.size());
        for (long accId = 1L; accId <= 5L; accId++) {
            assertEquals(Integer.valueOf(21), perAccount.get(accId));
        }

        // 继续写入至超过 MAX_TASKS（总计 MAX_TASKS + 20 条），验证裁剪到 MAX_TASKS 且优先保留活跃任务
        int totalCreated = TaskBoardStore.MAX_TASKS + 20;
        for (int i = initialTotal; i < totalCreated; i++) {
            long accId = 1L + (i % 5);
            String url = "https://muse.ai/chat/t-" + i;
            long start = 10_000L + i * 10L;
            assertTrue(reloaded1.reportEvent(accId, "started", url, "任务 " + i, "", start));
            assertTrue(reloaded1.reportEvent(accId, "completed", url, "", "完成 " + i, start + 5L));
        }

        assertEquals(TaskBoardStore.MAX_TASKS, reloaded1.snapshot().totalCount());

        TaskBoardStore reloaded2 = new TaskBoardStore(new AccountsStore(kv));
        TaskBoardStore.Snapshot snap2 = reloaded2.snapshot();
        assertEquals(TaskBoardStore.MAX_TASKS, snap2.totalCount());
        // 最早的活跃任务（i=0 未完成）应仍保留，最早的已完成任务（i=1）已被优先淘汰
        boolean hasTask0 = false;
        boolean hasTask1 = false;
        boolean hasLatest = false;
        String latestKey = (1L + ((totalCreated - 1) % 5)) + ":https://muse.ai/chat/t-" + (totalCreated - 1);
        for (TaskBoardStore.TaskBrief t : snap2.tasks) {
            if ("1:https://muse.ai/chat/t-0".equals(t.key)) hasTask0 = true;
            if ("2:https://muse.ai/chat/t-1".equals(t.key)) hasTask1 = true;
            if (latestKey.equals(t.key)) hasLatest = true;
        }
        assertTrue(hasTask0);
        assertFalse(hasTask1);
        assertTrue(hasLatest);
    }

    @Test
    public void malformedPersistedJson_fallsBackSafelyAndSkipsInvalidEntries() {
        String[] brokenPayloads = new String[] {
                "{not valid json",
                "[]",
                "12345",
                "\"just a string\"",
                "{\"schemaVersion\":1,\"tasks\":[]} trailing",
                "{\"schemaVersion\":999,\"tasks\":[{\"accountId\":1,\"chatUrl\":\"https://muse.ai/chat/v99\",\"state\":\"RUNNING\"}]}",
                "{\"schemaVersion\":1,\"tasks\":\"not-an-array\"}",
                "{\"schemaVersion\":1}"
        };

        for (String payload : brokenPayloads) {
            Map<String, Object> backing = new HashMap<>();
            KeyValueStore kv = createFakeKv(backing);
            AccountsStore accounts = new AccountsStore(kv);
            accounts.setTaskBoardSnapshotJson(payload);

            TaskBoardStore board = new TaskBoardStore(accounts);
            assertEquals("Expected empty fallback for payload: " + payload, 0, board.snapshot().totalCount());

            // 降级后仍可正常写入并覆盖为合法快照
            assertTrue(board.reportEvent(1, "started", "https://muse.ai/chat/recover", "恢复测试", "", 9_000L));
            TaskBoardStore reloaded = new TaskBoardStore(new AccountsStore(kv));
            assertEquals(1, reloaded.snapshot().totalCount());
            assertEquals("恢复测试", reloaded.snapshot().tasks.get(0).title);
        }

        // 部分条目损坏：仅跳过坏条目，保留合法条目，且重复 key 取较新的 updatedAtMs
        Map<String, Object> partialBacking = new HashMap<>();
        KeyValueStore partialKv = createFakeKv(partialBacking);
        AccountsStore partialAccounts = new AccountsStore(partialKv);
        partialAccounts.setTaskBoardSnapshotJson(
                "{\"schemaVersion\":1,\"tasks\":["
                        + "null,"
                        + "\"bad\","
                        + "{\"accountId\":0,\"chatUrl\":\"https://muse.ai/chat/zero\",\"state\":\"RUNNING\"},"
                        + "{\"accountId\":1.5,\"chatUrl\":\"https://muse.ai/chat/frac\",\"state\":\"RUNNING\"},"
                        + "{\"accountId\":1,\"chatUrl\":\"https://example.com/chat/ext\",\"state\":\"RUNNING\"},"
                        + "{\"accountId\":1,\"chatUrl\":\"https://muse.ai/chat/badstate\",\"state\":\"UNKNOWN\"},"
                        + "{\"accountId\":1,\"chatUrl\":\"https://muse.ai/chat/dup\",\"title\":\"旧版本\",\"state\":\"RUNNING\",\"startedAtMs\":100,\"updatedAtMs\":200},"
                        + "{\"accountId\":1,\"chatUrl\":\"https://muse.ai/chat/dup?x=1\",\"title\":\"新版本\",\"summary\":\"新摘要\",\"state\":\"COMPLETED\",\"startedAtMs\":100,\"updatedAtMs\":500,\"completedAtMs\":500},"
                        + "{\"accountId\":2,\"chatUrl\":\"https://muse.ai/chat/ok\",\"title\":null,\"summary\":null,\"state\":\"NEEDS_REVIEW\",\"startedAtMs\":-5,\"updatedAtMs\":300}"
                        + "]}");

        TaskBoardStore partialBoard = new TaskBoardStore(partialAccounts);
        TaskBoardStore.Snapshot snap = partialBoard.snapshot();
        assertEquals(2, snap.totalCount());
        assertEquals(1, snap.needsReviewCount);
        assertEquals(1, snap.completedCount);

        TaskBoardStore.TaskBrief reviewItem = snap.tasks.get(0);
        assertEquals("2:https://muse.ai/chat/ok", reviewItem.key);
        assertEquals("等待审批", reviewItem.title);
        assertEquals("页面已休眠回收，点击查看最新状态", reviewItem.summary);
        assertEquals(300L, reviewItem.startedAtMs);

        TaskBoardStore.TaskBrief dupItem = snap.tasks.get(1);
        assertEquals("1:https://muse.ai/chat/dup", dupItem.key);
        assertEquals("新版本", dupItem.title);
        assertEquals("新摘要", dupItem.summary);
        assertEquals(TaskBoardStore.State.COMPLETED, dupItem.state);
        assertEquals(500L, dupItem.completedAtMs);

        // 超大损坏载荷：直接安全降级为空，不抛异常
        StringBuilder huge = new StringBuilder(TaskBoardStore.MAX_SNAPSHOT_JSON_CHARS * 4 + 32);
        for (int i = 0; i < TaskBoardStore.MAX_SNAPSHOT_JSON_CHARS * 4 + 16; i++) {
            huge.append('x');
        }
        partialAccounts.setTaskBoardSnapshotJson(huge.toString());
        assertEquals(0, new TaskBoardStore(partialAccounts).snapshot().totalCount());
    }

    @Test
    public void clearAndRemoval_persistAcrossRestart() {
        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = createFakeKv(backing);
        AccountsStore accounts1 = new AccountsStore(kv);
        TaskBoardStore board1 = new TaskBoardStore(accounts1);

        assertTrue(board1.reportEvent(1, "started", "https://muse.ai/chat/a1", "A1", "", 1_000L));
        assertTrue(board1.reportEvent(1, "started", "https://muse.ai/chat/a2", "A2", "", 2_000L));
        assertTrue(board1.reportEvent(2, "started", "https://muse.ai/chat/b1", "B1", "", 3_000L));
        assertTrue(board1.reportEvent(2, "completed", "https://muse.ai/chat/b1", "", "B1完成", 3_500L));
        assertTrue(board1.reportEvent(2, "started", "https://muse.ai/chat/b2", "B2", "", 4_000L));
        assertTrue(board1.reportEvent(3, "started", "https://muse.ai/chat/c1", "C1", "", 5_000L));

        // 1. 单条移除持久化
        assertTrue(board1.remove("1:https://muse.ai/chat/a1"));
        assertFalse(board1.remove("1:https://muse.ai/chat/not-exist"));
        TaskBoardStore afterSingleRemove = new TaskBoardStore(new AccountsStore(kv));
        assertEquals(4, afterSingleRemove.snapshot().totalCount());
        for (TaskBoardStore.TaskBrief t : afterSingleRemove.snapshot().tasks) {
            assertFalse("1:https://muse.ai/chat/a1".equals(t.key));
        }

        // 2. 按账号移除持久化
        assertEquals(2, afterSingleRemove.removeByAccount(2));
        TaskBoardStore afterAccountRemove = new TaskBoardStore(new AccountsStore(kv));
        assertEquals(2, afterAccountRemove.snapshot().totalCount());
        for (TaskBoardStore.TaskBrief t : afterAccountRemove.snapshot().tasks) {
            assertTrue(t.accountId != 2L);
        }

        // 3. 显式清空持久化
        assertEquals(2, afterAccountRemove.clearAll());
        assertEquals("", new AccountsStore(kv).getTaskBoardSnapshotJson());
        TaskBoardStore afterClear = new TaskBoardStore(new AccountsStore(kv));
        assertEquals(0, afterClear.snapshot().totalCount());

        // 4. 即使磁盘残留损坏 JSON，显式 clearAll() 也能清理存储
        AccountsStore corruptAccounts = new AccountsStore(kv);
        corruptAccounts.setTaskBoardSnapshotJson("{corrupt");
        TaskBoardStore corruptBoard = new TaskBoardStore(corruptAccounts);
        assertEquals(0, corruptBoard.clearAll());
        assertEquals("", new AccountsStore(kv).getTaskBoardSnapshotJson());
    }

    @Test
    public void attachAccountsStore_mergesInMemoryAndRespectsSizeCap() {
        Map<String, Object> backing = new HashMap<>();
        KeyValueStore kv = createFakeKv(backing);

        // 先通过实例 A 写入一条已持久化任务
        TaskBoardStore persisted = new TaskBoardStore(new AccountsStore(kv));
        assertTrue(persisted.reportEvent(1, "started", "https://muse.ai/chat/from-disk", "磁盘任务", "", 1_000L));

        // 实例 B 先在内存中记录新任务，再晚绑定 AccountsStore，两者应合并并落盘
        TaskBoardStore lateBound = new TaskBoardStore();
        assertTrue(lateBound.reportEvent(2, "started", "https://muse.ai/chat/from-mem", "内存任务", "", 2_000L));
        lateBound.attachAccountsStore(new AccountsStore(kv));
        assertEquals(2, lateBound.snapshot().totalCount());

        TaskBoardStore verify = new TaskBoardStore(new AccountsStore(kv));
        assertEquals(2, verify.snapshot().totalCount());

        // 解除绑定后不再写入磁盘
        lateBound.attachAccountsStore(null);
        assertEquals(2, lateBound.clearAll());
        assertEquals(2, new TaskBoardStore(new AccountsStore(kv)).snapshot().totalCount());

        // 校验 serializeBoundedSnapshot 在超长 URL 情况下仍严格受 MAX_SNAPSHOT_JSON_CHARS 约束
        StringBuilder longSlug = new StringBuilder();
        for (int i = 0; i < 1200; i++) longSlug.append('a');
        List<TaskBoardStore.TaskBrief> hugeList = new ArrayList<>();
        for (int i = 0; i < TaskBoardStore.MAX_TASKS; i++) {
            String url = "https://muse.ai/chat/" + longSlug + "-" + i;
            hugeList.add(new TaskBoardStore.TaskBrief(
                    "1:" + url,
                    1L,
                    url,
                    "标题 " + i,
                    "摘要 " + i,
                    TaskBoardStore.State.COMPLETED,
                    1_000L + i,
                    2_000L + i,
                    2_000L + i,
                    false));
        }
        String bounded = TaskBoardStore.serializeBoundedSnapshot(hugeList);
        assertNotNull(bounded);
        assertFalse(bounded.isEmpty());
        assertTrue(bounded.length() <= TaskBoardStore.MAX_SNAPSHOT_JSON_CHARS);
        List<TaskBoardStore.TaskBrief> reparsed = TaskBoardStore.parseSnapshotJson(bounded);
        assertTrue(reparsed.size() > 0 && reparsed.size() < hugeList.size());
    }
}
