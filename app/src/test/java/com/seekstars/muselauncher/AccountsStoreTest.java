package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

/** M3：AccountsStore 备份/自愈/通知逻辑（HashMap 假 KV，纯 JVM 测试） */
public class AccountsStoreTest {

    /** 最小 HashMap 键值实现：putAll 覆盖写，模拟 SharedPreferences */
    static class FakeKv implements KeyValueStore {
        final Map<String, Object> m = new HashMap<>();

        @Override
        public String getString(String key, String defValue) {
            Object v = m.get(key);
            return v instanceof String ? (String) v : defValue;
        }

        @Override
        public long getLong(String key, long defValue) {
            Object v = m.get(key);
            return v instanceof Long ? (Long) v : defValue;
        }

        @Override
        public boolean getBoolean(String key, boolean defValue) {
            Object v = m.get(key);
            return v instanceof Boolean ? (Boolean) v : defValue;
        }

        @Override
        public void putAll(Map<String, Object> values) {
            m.putAll(values);
        }

        @Override
        public void putString(String key, String value) {
            m.put(key, value);
        }

        @Override
        public void putLong(String key, long value) {
            m.put(key, value);
        }

        @Override
        public void putBoolean(String key, boolean value) {
            m.put(key, value);
        }
    }

    @Test
    public void nativeSelectionPersistsPerAccountButNeverEnablesL3() {
        FakeKv kv = new FakeKv();
        AccountsStore store = new AccountsStore(kv);
        long first = store.addDefault().id;
        long second = store.addDefault().id;
        store.setNativeApprovalSelected(first, true);
        assertFalse(store.hasNativeApprovalSelection(first));
        assertEquals(AutoApproveHelper.LEVEL_OFF, store.getAutoApproveLevel());
        store.setAutoApproveLevel(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        store.setNativeApprovalSelected(first, true);
        AccountsStore reopened = new AccountsStore(kv);
        assertTrue(reopened.hasNativeApprovalSelection(first));
        assertFalse(reopened.hasNativeApprovalSelection(second));
        reopened.setNativeApprovalSelected(second, true);
        reopened.setNativeApprovalSelected(first, false);
        assertFalse(store.hasNativeApprovalSelection(first));
        assertTrue(store.hasNativeApprovalSelection(second));
        reopened.setNativeApprovalSelected(first, true);
        assertTrue(reopened.remove(first));
        assertFalse(reopened.hasNativeApprovalSelection(first));
        reopened.setAutoApproveLevel(AutoApproveHelper.LEVEL_MULTI_ACCOUNT);
        reopened.setAutoApproveLevel(AutoApproveHelper.LEVEL_FULL_BACKGROUND);
        assertFalse(new AccountsStore(kv).hasNativeApprovalSelection(second));
    }

    @Test
    public void roundTripAcrossInstances() {
        FakeKv kv = new FakeKv();
        AccountsStore s1 = new AccountsStore(kv);
        Account a = s1.addDefault();
        s1.rename(a.id, "主力号");
        Account b = s1.addDefault();
        b.proxy = "socks5://127.0.0.1:1080";
        b.avatar = "M";
        b.tags.add("测试");
        s1.setCurrent(a.id);
        s1.save();

        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(2, s2.all().size());
        assertEquals(a.id, s2.getCurrentId());
        assertEquals("主力号", s2.findById(a.id).name);
        assertEquals("socks5://127.0.0.1:1080", s2.findById(b.id).proxy);
        assertEquals("测试", s2.findById(b.id).tags.get(0));
        assertNull(s2.takeLoadNotice());
    }

    @Test
    public void remove_fixesCurrentAndPersists() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        Account a = s.addDefault();
        Account b = s.addDefault();
        s.setCurrent(b.id);
        s.remove(b.id);
        assertEquals(a.id, s.getCurrentId());
        assertNull(s.findById(b.id));

        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(1, s2.all().size());
        assertEquals(a.id, s2.getCurrentId());
    }

    @Test
    public void removeLastAccount_currentBecomesMinusOne() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        Account a = s.addDefault();
        s.remove(a.id);
        assertEquals(-1L, s.getCurrentId());
        AccountsStore s2 = new AccountsStore(kv);
        assertTrue(s2.all().isEmpty());
        assertEquals(-1L, s2.getCurrentId());
    }

    /** list 损坏但 list_prev 完好 → 自愈并通知 recovered */
    @Test
    public void corruptList_recoversFromPrev() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        Account a = s.addDefault();      // save#1（prev 为空）
        a.proxy = "http://1.2.3.4:3129";
        s.save();                        // save#2（prev = save#1 的值，proxy 还是空）
        s.save();                        // save#3（prev = save#2 的值，带 proxy）
        String goodList = kv.getString("list", null);
        assertNotNull(goodList);
        assertTrue(kv.getString("list_prev", "MISSING").startsWith("["));

        // 破坏主键
        kv.putString("list", "{这不是JSON");
        // list_prev 仍是上一次的好数据
        AccountsStore s2 = new AccountsStore(kv);
        assertEquals("recovered", s2.takeLoadNotice());
        assertEquals(1, s2.all().size());
        assertEquals("http://1.2.3.4:3129", s2.all().get(0).proxy);
        // 自愈后主键被写回好数据
        assertEquals(goodList, kv.getString("list", null));
        // 损坏原始值已留底
        assertEquals("{这不是JSON", kv.getString("list_corrupt", null));
        // 回归（真机踩过的坑）：自愈绝不能把 nextId 重置为 1，否则后续建号 id 冲突。
        // 本用例只建过一个账号（id=1），恢复后 nextId 必须仍是 2
        assertEquals(2L, kv.getLong("nextId", -1));
        Account added = s2.addDefault();
        assertEquals(2L, added.id);
    }

    /** list 与 list_prev 双双损坏 → 留底 + 通知 corrupt + 空列表，不再抛异常 */
    @Test
    public void corruptEverything_backsUpAndDegrades() {
        FakeKv kv = new FakeKv();
        kv.putString("list", "{{{坏数据");
        kv.putString("list_prev", "]]]也是坏的");
        AccountsStore s = new AccountsStore(kv);
        assertEquals("corrupt", s.takeLoadNotice());
        assertTrue(s.all().isEmpty());
        assertEquals("{{{坏数据", kv.getString("list_corrupt", null));
        // 取走即清
        assertNull(s.takeLoadNotice());
        // 后续仍可正常添加账号（新数据会覆盖，但坏数据已留底）
        s.addDefault();
        assertEquals(1, s.all().size());
    }

    /** list 为合法数组但其中一条损坏 → 跳过坏条目，不算损坏事件 */
    @Test
    public void partialCorruption_noNotice() {
        FakeKv kv = new FakeKv();
        kv.putString("list", "[{\"id\":2,\"name\":\"好的\"},{\"id\":\"x\"}]");
        AccountsStore s = new AccountsStore(kv);
        assertNull(s.takeLoadNotice());
        assertEquals(1, s.all().size());
        assertEquals("好的", s.all().get(0).name);
    }

    /** 滚动备份：第二次 save 后 list_prev 应是第一次的 list 值 */
    @Test
    public void rollingPrevBackup() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        s.addDefault(); // 第一次 save：无 prev
        assertNull(kv.getString("list_prev", null));
        String first = kv.getString("list", null);
        s.rename(1L, "改名"); // 第二次 save：prev = 第一次的 list
        assertEquals(first, kv.getString("list_prev", null));
    }

    /** 新建环境继承代理：proxy 传入即写入并持久化；空/null 则保持直连 */
    @Test
    public void addDefault_inheritsProxy() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        Account a = s.addDefault("http://u:p@1.2.3.4:3129");
        assertEquals("http://u:p@1.2.3.4:3129", a.proxy);
        // 持久化校验：新实例读回仍有代理
        AccountsStore s2 = new AccountsStore(kv);
        assertEquals("http://u:p@1.2.3.4:3129", s2.findById(a.id).proxy);

        Account b = s2.addDefault(null);
        assertEquals("", b.proxy);
        Account c = s2.addDefault("");
        assertEquals("", c.proxy);
    }

    /** M4：setCurrent 只写 currentId 独立键，不全量重写 list（账号多时切换零开销） */
    @Test
    public void setCurrent_writesOnlyCurrentKey() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        s.addDefault();
        s.addDefault();
        String listBefore = kv.getString("list", null);
        s.setCurrent(2L);
        assertEquals(listBefore, kv.getString("list", null)); // list 未被重写
        assertEquals(2L, kv.getLong("currentId", -1));
        // 相同值不写盘
        String listAfter = kv.getString("list", null);
        s.setCurrent(2L);
        assertEquals(listAfter, kv.getString("list", null));
        // 新实例读取正常
        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(2L, s2.getCurrentId());
        assertEquals(2, s2.all().size());
    }

    /** takeLoadNotice 取走即清，不重复提示 */
    @Test
    public void notice_takeOnce() {
        FakeKv kv = new FakeKv();
        kv.putString("list", "坏的");
        AccountsStore s = new AccountsStore(kv);
        assertEquals("corrupt", s.takeLoadNotice());
        assertNull(s.takeLoadNotice());
    }

    @Test
    public void saveFailure_restoresPersistedMetadataAndToken() {
        FakeKv kv = new FakeKv();
        AccountsStore store = new AccountsStore(kv);
        Account a = store.addDefault();
        String oldName = a.name;
        KeyValueStore failing = new KeyValueStore() {
            public String getString(String k, String d) { return kv.getString(k, d); }
            public long getLong(String k, long d) { return kv.getLong(k, d); }
            public boolean getBoolean(String k, boolean d) { return kv.getBoolean(k, d); }
            public void putAll(Map<String, Object> v) { throw new IllegalStateException("disk full"); }
            public void putString(String k, String v) { kv.putString(k, v); }
            public void putLong(String k, long v) { kv.putLong(k, v); }
            public void putBoolean(String k, boolean v) { kv.putBoolean(k, v); }
        };
        AccountsStore draft = new AccountsStore(failing);
        draft.findById(a.id).name = "未保存";
        draft.findById(a.id).shortcutToken = "unsaved-token";
        org.junit.Assert.assertFalse(draft.save());
        assertEquals(oldName, draft.findById(a.id).name);
        assertNull(draft.findById(a.id).shortcutToken);
        assertEquals(oldName, new AccountsStore(kv).findById(a.id).name);
    }

    /** reload() 与构造行为一致 */
    @Test
    public void reload_rerunsRecovery() {
        FakeKv kv = new FakeKv();
        AccountsStore s = new AccountsStore(kv);
        s.addDefault();
        s.save();
        kv.putString("list", "又坏了");
        s.reload();
        assertEquals("recovered", s.takeLoadNotice());
        assertEquals(1, s.all().size());
    }

    /** 日夜模式默认夜间，切换后跨实例持久化 */
    @Test
    public void darkTheme_defaultDarkAndPersists() {
        FakeKv kv = new FakeKv();
        AccountsStore s1 = new AccountsStore(kv);
        assertTrue(s1.isDarkTheme());

        s1.setDarkTheme(false);
        AccountsStore s2 = new AccountsStore(kv);
        org.junit.Assert.assertFalse(s2.isDarkTheme());

        s2.setDarkTheme(true);
        AccountsStore s3 = new AccountsStore(kv);
        assertTrue(s3.isDarkTheme());
    }

    // ---------- 拖动排序 move / moveUp / moveDown ----------

    private java.util.List<Long> idsOf(AccountsStore s) {
        java.util.List<Long> ids = new java.util.ArrayList<>();
        for (Account a : s.all()) ids.add(a.id);
        return ids;
    }

    private AccountsStore fourAccounts(FakeKv kv) {
        AccountsStore s = new AccountsStore(kv);
        s.addDefault();
        s.addDefault();
        s.addDefault();
        s.addDefault();
        return s;
    }

    @Test
    public void move_up() {
        FakeKv kv = new FakeKv();
        AccountsStore s = fourAccounts(kv);
        assertTrue(s.moveUp(3L));
        assertEquals(java.util.Arrays.asList(1L, 3L, 2L, 4L), idsOf(s));
    }

    @Test
    public void move_down() {
        FakeKv kv = new FakeKv();
        AccountsStore s = fourAccounts(kv);
        assertTrue(s.moveDown(2L));
        assertEquals(java.util.Arrays.asList(1L, 3L, 2L, 4L), idsOf(s));
    }

    @Test
    public void move_toFirst() {
        FakeKv kv = new FakeKv();
        AccountsStore s = fourAccounts(kv);
        assertTrue(s.move(4L, 0));
        assertEquals(java.util.Arrays.asList(4L, 1L, 2L, 3L), idsOf(s));
    }

    @Test
    public void move_toLast() {
        FakeKv kv = new FakeKv();
        AccountsStore s = fourAccounts(kv);
        assertTrue(s.move(1L, 3));
        assertEquals(java.util.Arrays.asList(2L, 3L, 4L, 1L), idsOf(s));
    }

    @Test
    public void move_outOfBoundsClamps() {
        FakeKv kv = new FakeKv();
        AccountsStore s = fourAccounts(kv);
        assertTrue(s.move(2L, 99));
        assertEquals(java.util.Arrays.asList(1L, 3L, 4L, 2L), idsOf(s));
        assertTrue(s.move(2L, -5));
        assertEquals(java.util.Arrays.asList(2L, 1L, 3L, 4L), idsOf(s));
    }

    @Test
    public void move_samePositionReturnsFalse() {
        FakeKv kv = new FakeKv();
        AccountsStore s = fourAccounts(kv);
        String listBefore = kv.getString("list", null);
        assertFalse(s.move(2L, 1));
        assertFalse(s.moveUp(1L));
        assertFalse(s.moveDown(4L));
        assertFalse(s.move(99L, 0));
        assertEquals(java.util.Arrays.asList(1L, 2L, 3L, 4L), idsOf(s));
        assertEquals(listBefore, kv.getString("list", null));
    }

    @Test
    public void move_persistsAcrossInstances() {
        FakeKv kv = new FakeKv();
        AccountsStore s1 = fourAccounts(kv);
        s1.move(4L, 0);
        s1.rename(4L, "置顶号");
        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(java.util.Arrays.asList(4L, 1L, 2L, 3L), idsOf(s2));
        assertEquals("置顶号", s2.findById(4L).name);
        assertEquals(4L, s2.getCurrentId());
    }

    /** 自定义下载目录默认空串，设置与重置跨实例持久化 */
    @Test
    public void downloadTreeUri_defaultEmptyAndPersists() {
        FakeKv kv = new FakeKv();
        AccountsStore s1 = new AccountsStore(kv);
        assertEquals("", s1.getDownloadTreeUri());

        String uri = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FMyMuse";
        s1.setDownloadTreeUri(uri);
        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(uri, s2.getDownloadTreeUri());

        s2.setDownloadTreeUri("");
        AccountsStore s3 = new AccountsStore(kv);
        assertEquals("", s3.getDownloadTreeUri());
    }

    /** 快捷工具栏 4 项功能默认全部关闭，彼此独立持久化 */
    @Test
    public void workbenchFeatureToggles_defaultOffAndPersistIndependently() {
        FakeKv kv = new FakeKv();
        AccountsStore s1 = new AccountsStore(kv);
        assertFalse(s1.isQuickAskEnabled());
        assertFalse(s1.isDualCompareEnabled());
        assertFalse(s1.isFavoritesEnabled());
        assertFalse(s1.isTemplatesEnabled());

        s1.setQuickAskEnabled(true);
        s1.setDualCompareEnabled(true);
        AccountsStore s2 = new AccountsStore(kv);
        assertTrue(s2.isQuickAskEnabled());
        assertTrue(s2.isDualCompareEnabled());
        assertFalse(s2.isFavoritesEnabled());
        assertFalse(s2.isTemplatesEnabled());

        s2.setQuickAskEnabled(false);
        s2.setFavoritesEnabled(true);
        s2.setTemplatesEnabled(true);
        AccountsStore s3 = new AccountsStore(kv);
        assertFalse(s3.isQuickAskEnabled());
        assertTrue(s3.isDualCompareEnabled());
        assertTrue(s3.isFavoritesEnabled());
        assertTrue(s3.isTemplatesEnabled());
    }

    /** 扩展自动审批默认关闭，开启/关闭持久化且独立于档位 */
    @Test
    public void autoApproveExtended_defaultsOffAndPersists() {
        FakeKv kv = new FakeKv();
        AccountsStore s1 = new AccountsStore(kv);
        assertFalse(s1.isAutoApproveExtendedEnabled());

        s1.setAutoApproveExtendedEnabled(true);
        AccountsStore s2 = new AccountsStore(kv);
        assertTrue(s2.isAutoApproveExtendedEnabled());

        s2.setAutoApproveExtendedEnabled(false);
        AccountsStore s3 = new AccountsStore(kv);
        assertFalse(s3.isAutoApproveExtendedEnabled());
    }
}
