package com.seekstars.muselauncher;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 覆盖 5 项实用功能的核心 JVM 单测：
 * 1) 账号全局概览与精准提醒去重；
 * 2) 快捷提问草稿解析与目标校验；
 * 3) 成果收藏、归档与跨号搜索；
 * 4) 项目记忆卡与提示词模板（变量缺失阻断 & 未勾选绝不带入）；
 * 5) 离线项目迁移冲突预览、跳过/新建与跨端往返。
 */
public class ProductivityFeaturesTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void accountOverview_filtersByResetTimeAndNeverWakesHibernated() {
        long now = 1_700_000_000_000L;
        Account soon = new Account(1L, "Alpha");
        soon.logged = true;
        soon.weeklyPercentUsed = 60;
        soon.weeklyResetAtMs = now + 3L * 3600_000L;

        Account unknown = new Account(2L, "Beta");
        unknown.logged = true;
        unknown.weeklyPercentUsed = 20;
        unknown.weeklyResetAtMs = 0L;

        Account exhausted = new Account(3L, "Gamma");
        exhausted.logged = true;
        exhausted.weeklyPercentUsed = 100;
        exhausted.weeklyResetAtMs = now + 48L * 3600_000L;

        Account dormant = new Account(4L, "Dormant");
        dormant.hibernated = true;
        dormant.weeklyResetAtMs = now + 1800_000L;

        List<Account> all = Arrays.asList(soon, unknown, exhausted, dormant);
        AccountOverviewHelper.OverviewSummary summary =
                AccountOverviewHelper.buildOverview(all, Collections.emptyMap(), now);

        assertEquals(3, summary.activeCount);
        assertEquals(1, summary.resettingSoonCount);
        assertEquals(1, summary.unknownResetCount);
        assertEquals(1, summary.exhaustedOrCoolingCount);
        assertEquals(1, summary.hibernatedCount);

        // 休眠账号绝不出现在可观察刷新集合中
        List<Long> observable = AccountOverviewHelper.activeObservableAccountIds(all);
        assertEquals(Arrays.asList(1L, 2L, 3L), observable);

        // 按重置时间筛选，未知单列
        List<AccountOverviewHelper.OverviewItem> onlySoon = AccountOverviewHelper.filter(
                summary.items, AccountOverviewHelper.FilterBucket.RESETTING_SOON, "", false);
        assertEquals(1, onlySoon.size());
        assertEquals(1L, onlySoon.get(0).accountId);

        List<AccountOverviewHelper.OverviewItem> onlyUnknown = AccountOverviewHelper.filter(
                summary.items, AccountOverviewHelper.FilterBucket.UNKNOWN_RESET, "", false);
        assertEquals(1, onlyUnknown.size());
        assertEquals(2L, onlyUnknown.get(0).accountId);

        // 同一可观察事件严格只提醒一次
        AccountOverviewHelper.NotificationEventDeduper deduper = new AccountOverviewHelper.NotificationEventDeduper();
        assertTrue(deduper.shouldNotifyOnce(1L, "task_done", "海报任务#1", now));
        assertFalse(deduper.shouldNotifyOnce(1L, "task_done", "海报任务#1", now + 5000L));
        assertTrue(deduper.shouldNotifyOnce(1L, "approval", "海报任务#1", now + 5000L));
        assertTrue(deduper.shouldNotifyOnce(2L, "task_done", "海报任务#1", now + 5000L));
    }

    @Test
    public void quickAsk_parsesShareAndBlocksEmptyOrHibernatedTarget() {
        QuickAskHelper.QuickAskDraft draft = QuickAskHelper.fromSharedPayload(
                "海报主题", "请帮我润色这段春季上新文案", true, "poster.png");
        assertFalse(draft.isEmpty());
        assertTrue(draft.text.contains("海报主题"));
        assertTrue(draft.text.contains("春季上新文案"));
        assertTrue(draft.hasSharedImage);

        Account active = new Account(1L, "Main");
        Account dormant = new Account(2L, "Sleep");
        dormant.hibernated = true;
        List<Account> accounts = Arrays.asList(active, dormant);

        assertEquals("EMPTY_PROMPT", QuickAskHelper.validateSend(1L, accounts, "   ").errorCode);
        assertEquals("HIBERNATED_ACCOUNT", QuickAskHelper.validateSend(2L, accounts, "hello").errorCode);

        QuickAskHelper.ValidationResult ok = QuickAskHelper.validateSend(1L, accounts, draft.text);
        assertTrue(ok.ok);
        assertEquals(1L, ok.targetAccount.id);

        // 回原网页填入脚本绝不包含自动点击发送
        String fillJs = QuickAskHelper.buildFillComposerOnlyScript("测试草稿");
        assertTrue(fillJs.contains("测试草稿"));
        assertFalse(fillJs.contains(".click()"));
    }

    @Test
    public void favoritesStore_persistsSearchesExportsAndNeverDeletesOnOpen() throws Exception {
        File dir = tmp.newFolder("favs");
        FavoritesStore store = new FavoritesStore(dir);

        FavoritesStore.FavoriteItem saved = store.saveFavorite(
                "春季海报定稿",
                "主视觉采用暖绿色系，价格保持 99 元。",
                1L,
                "Muse A",
                "https://muse.ai/thread/expired-123",
                Arrays.asList("海报", "定稿"),
                1_700_000_000_000L);

        // 重建实例验证持久化 + 原会话失效时副本仍可读 + 打开不删除
        FavoritesStore reopened = new FavoritesStore(dir);
        FavoritesStore.FavoriteItem opened = reopened.getById(saved.id);
        assertNotNull(opened);
        assertEquals("春季海报定稿", opened.title);
        assertEquals("https://muse.ai/thread/expired-123", opened.sourceUrl);
        assertEquals(1, reopened.listAll(false).size());

        // 按标题搜索 & 导出 Markdown
        List<FavoritesStore.FavoriteItem> hits = reopened.search("海报定稿", 0L, false);
        assertEquals(1, hits.size());
        String md = FavoritesStore.exportMarkdown(hits.get(0));
        assertTrue(md.contains("# 春季海报定稿"));
        assertTrue(md.contains("https://muse.ai/thread/expired-123"));

        // 显式归档后默认列表隐藏，切含归档可见；显式删除才移除
        assertTrue(reopened.setArchived(saved.id, true, 1_700_000_010_000L));
        assertEquals(0, reopened.listAll(false).size());
        assertEquals(1, reopened.listAll(true).size());
        assertTrue(reopened.deleteFavorite(saved.id));
        assertNull(reopened.getById(saved.id));
    }

    @Test
    public void promptMemoryStore_excludesUncheckedCardsAndBlocksMissingVariables() throws Exception {
        File dir = tmp.newFolder("pm");
        PromptMemoryStore store = new PromptMemoryStore(dir);

        PromptMemoryStore.MemoryCard brand = store.saveMemoryCard(
                null, "品牌说明", "极简克制，不夸大宣传。", "brand", 1000L);
        PromptMemoryStore.MemoryCard oldPrice = store.saveMemoryCard(
                null, "旧价目表", "2025 旧价格 199 元（已过期）", "legacy", 1001L);
        PromptMemoryStore.PromptTemplate tpl = store.saveTemplate(
                null, "活动文案", "营销",
                "请为 {{campaign}} 撰写面向 {{audience}} 的上线公告。", 1002L);

        assertEquals(Arrays.asList("campaign", "audience"),
                PromptMemoryStore.extractVariables(tpl.body));

        // 缺少必填变量时阻断并明确列出缺失变量
        Map<String, String> partial = new HashMap<>();
        partial.put("campaign", "春季上新");
        PromptMemoryStore.RenderResult missing = store.renderPreview(
                Collections.singletonList(brand.id), tpl.id, partial, "");
        assertFalse(missing.ok);
        assertEquals(Collections.singletonList("audience"), missing.missingVariables);

        // 补齐变量且仅勾选 brand：未勾选的 oldPrice 绝不带入
        partial.put("audience", "老用户");
        PromptMemoryStore.RenderResult ok = store.renderPreview(
                Collections.singletonList(brand.id), tpl.id, partial, "控制在 120 字内");
        assertTrue(ok.ok);
        assertEquals(Collections.singletonList(brand.id), ok.includedCardIds);
        assertTrue(ok.previewText.contains("品牌说明"));
        assertTrue(ok.previewText.contains("春季上新"));
        assertTrue(ok.previewText.contains("老用户"));
        assertFalse(ok.previewText.contains("旧价目表"));
        assertFalse(ok.previewText.contains(oldPrice.content));
    }

    @Test
    public void sharedSpaceArchive_previewsConflictsIgnoresSensitiveFilesAndMapsLocalAccounts() throws Exception {
        File srcRoot = tmp.newFolder("src_ws");
        File dstRoot = tmp.newFolder("dst_ws");
        SharedSpaceStore srcStore = new SharedSpaceStore(srcRoot);
        SharedSpaceStore dstStore = new SharedSpaceStore(dstRoot);

        Map<Long, String> srcNames = new HashMap<>();
        srcNames.put(1L, "Android A");
        SharedSpaceStore.WorkspaceInfo ws = srcStore.createWorkspace(
                "春季海报项目", Collections.singletonList(1L), srcNames);
        srcStore.addNoteText(ws.id, "三张 1080x1920 竖版海报", 1L, "brief", "Android A");

        File exportedZip = new File(tmp.getRoot(), "campaign.musespace.zip");
        srcStore.exportWorkspaceArchive(ws.id, exportedZip);

        // 模拟目标设备已存在同名项目，且本地账号 ID 为 99（与源设备 1 完全不同）
        Map<Long, String> dstNames = new HashMap<>();
        dstNames.put(99L, "Local Device Account");
        dstStore.createWorkspace("春季海报项目", Collections.singletonList(99L), dstNames);

        SharedSpaceStore.ArchiveImportPreview preview = dstStore.previewWorkspaceArchive(exportedZip);
        assertTrue(preview.nameConflict);
        assertTrue(preview.hasConflict());
        assertEquals("春季海报项目 (2)", preview.suggestedNewName);
        assertEquals(1, preview.itemCount);
        assertEquals(Collections.singletonList("Android A"), preview.sourceAccountNames);

        // 冲突策略 SKIP -> 不静默覆盖，返回 null
        assertNull(dstStore.importWorkspaceArchiveWithPlan(
                exportedZip, Collections.singletonList(99L), dstNames,
                SharedSpaceStore.ConflictPolicy.SKIP, null));
        assertEquals(1, dstStore.listWorkspaces().size());

        // 冲突策略 CREATE_NEW -> 自动改名新建，且仅绑定本地 99 号（不按源 ID 1 静默覆盖）
        SharedSpaceStore.WorkspaceInfo imported = dstStore.importWorkspaceArchiveWithPlan(
                exportedZip, Collections.singletonList(99L), dstNames,
                SharedSpaceStore.ConflictPolicy.CREATE_NEW, null);
        assertNotNull(imported);
        assertEquals("春季海报项目 (2)", imported.name);
        assertNotEquals(ws.id, imported.id);
        assertEquals(Collections.singletonList(99L), imported.boundAccountIds);
        assertEquals(1, imported.itemCount);

        // 验证带敏感文件（cookies.json）的归档会被预览识别并忽略，绝不导入
        File dirtyZip = new File(tmp.getRoot(), "dirty.musespace.zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(dirtyZip))) {
            String manifestJson = "{\"schemaVersion\":1,\"workspaceId\":\"ws_win_1\",\"workspaceName\":\"Win Project\","
                    + "\"boundAccountIds\":[7],\"boundAccountNames\":[\"Win Account\"],"
                    + "\"createdAtMs\":1700000000000,\"updatedAtMs\":1700000000000,\"items\":[]}";
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(manifestJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("cookies.json"));
            zos.write("{\"secret\":\"never\"}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        SharedSpaceStore.ArchiveImportPreview dirtyPreview = dstStore.previewWorkspaceArchive(dirtyZip);
        assertEquals(Collections.singletonList("cookies.json"), dirtyPreview.ignoredSensitiveEntries);
        assertEquals("Win Project", dirtyPreview.workspaceName);
    }
}
