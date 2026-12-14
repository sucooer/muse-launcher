package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 手动/订阅并存（1.8.1）：值对象、旧单字段迁移、账号/全局/合并池落盘、
 * 备份脱敏与恢复、优先级。全部合成数据。
 */
public class ProxySourcesTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final String MANUAL =
            "vless://00000000-0000-0000-0000-000000000000@example.invalid:443?security=tls#m";
    private static final String REF = SubscriptionRef.encode(7, "香港 01");

    @Test
    public void switchingNeverLosesTheOther() {
        ProxySources v = ProxySources.legacy(MANUAL).withSubscription(REF);
        assertEquals(MANUAL, v.manual);
        assertEquals(REF, v.current());
        v = v.withActive(ProxySources.MANUAL);
        assertEquals(MANUAL, v.current());
        assertEquals(REF, v.subscription);
        v = v.withActive(ProxySources.NONE);
        assertEquals("", v.current());
        assertEquals(MANUAL, v.manual);
        assertEquals(REF, v.subscription);
        assertEquals(REF, v.withActive(ProxySources.SUBSCRIPTION).current());
    }

    @Test
    public void legacySingleFieldMigratesByContent() {
        ProxySources manual = ProxySources.legacy(MANUAL);
        assertEquals(ProxySources.MANUAL, manual.active);
        assertEquals(MANUAL, manual.current());

        ProxySources sub = ProxySources.legacy(REF);
        assertEquals("", sub.manual);
        assertEquals(REF, sub.subscription);
        assertEquals(ProxySources.SUBSCRIPTION, sub.active);

        assertFalse(ProxySources.legacy("").isConfigured());
        assertFalse(ProxySources.legacy(null).isConfigured());
        // 降级到旧版后单字段被新引用覆盖、旧的新字段还在：单字段（最新选择）优先
        String newer = SubscriptionRef.encode(9, "东京");
        ProxySources downgraded = ProxySources.of(newer, REF, ProxySources.MANUAL);
        assertEquals(newer, downgraded.subscription);
        assertEquals(ProxySources.SUBSCRIPTION, downgraded.active);
        // 显式选择即使对应值为空也保留（清了手动不该悄悄切去订阅）
        assertEquals("", ProxySources.of("", REF, ProxySources.MANUAL).current());
        // toString 脱敏
        assertFalse(ProxySources.of(MANUAL, REF, "manual").toString().contains("example"));
    }

    @Test
    public void accountJsonOldAndNewRoundTrip() {
        List<Account> old = AccountJsonCodec.fromJsonOrNull(
                "[{\"id\":1,\"name\":\"甲\",\"proxy\":\"" + REF + "\"},"
                        + "{\"id\":2,\"name\":\"乙\",\"proxy\":\"socks5://127.0.0.1:1080\"}]");
        assertEquals(REF, old.get(0).currentProxy());
        assertEquals("", old.get(0).proxy);
        assertEquals("socks5://127.0.0.1:1080", old.get(1).currentProxy());

        Account a = new Account(3, "丙");
        a.setProxySources(ProxySources.of(MANUAL, REF, ProxySources.SUBSCRIPTION));
        List<Account> back = AccountJsonCodec.fromJsonOrNull(
                AccountJsonCodec.toJson(Collections.singletonList(a)));
        assertEquals(a.proxySources(), back.get(0).proxySources());
    }

    @Test
    public void accountStorePersistsBothAndInheritsBoth() throws Exception {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        AccountsStore store = new AccountsStore(kv, crypto);
        Account a = store.addDefault();
        a.setProxySources(ProxySources.of(MANUAL, REF, ProxySources.SUBSCRIPTION));
        assertTrue(store.save());
        // 手动核心链接加密落盘，引用原样（无凭据）
        assertFalse(kv.getString("list", "").contains("00000000-0000"));

        AccountsStore again = new AccountsStore(kv, crypto);
        assertEquals(ProxySources.of(MANUAL, REF, ProxySources.SUBSCRIPTION),
                again.findById(a.id).proxySources());
        Account child = again.addDefaultInheriting(again.findById(a.id).proxySources());
        assertEquals(REF, child.currentProxy());
        assertEquals(MANUAL, child.proxy);
    }

    @Test
    public void globalOldEncryptedRefMigratesAndBothPersist() throws Exception {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        AccountsStore store = new AccountsStore(kv, crypto);
        // 旧版：global_proxy 整条加密的 sub://，没有新键
        kv.putString("global_proxy", crypto.encrypt(REF));
        assertEquals(REF, store.getGlobalProxy());
        assertEquals(ProxySources.SUBSCRIPTION, store.getGlobalProxySources().active);

        assertTrue(store.setGlobalProxySources(
                ProxySources.of(MANUAL, REF, ProxySources.NONE)));
        assertEquals("", store.getGlobalProxy());
        AccountsStore again = new AccountsStore(kv, crypto);
        assertEquals(ProxySources.of(MANUAL, REF, ProxySources.NONE),
                again.getGlobalProxySources());
        assertFalse(kv.getString("global_proxy", "").contains("example"));
        assertFalse(kv.getString("global_proxy_subscription", "").contains("sub://"));
    }

    @Test
    public void backupRedactsManualKeepsRefOnly() {
        Account a = new Account(1, "甲");
        a.setProxySources(ProxySources.of(MANUAL, REF, ProxySources.SUBSCRIPTION));
        String exported = AccountBackup.exportJson(Collections.singletonList(a), false);
        assertFalse(exported.contains("00000000-0000"));
        assertTrue(exported.contains(REF)); // 引用只有 id+节点名
        // 含凭据导出也只有手动链接本身，订阅仍只是引用
        String full = AccountBackup.exportJson(Collections.singletonList(a), true);
        List<Account> back = AccountBackup.parseImport(full);
        assertEquals(a.proxySources(), back.get(0).proxySources());

        // 恢复：导入整份两套+来源；旧备份单字段照常迁移
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore store = new AccountsStore(kv);
        store.importAccounts(back);
        assertEquals(a.proxySources(), store.findById(1).proxySources());
        store.importAccounts(AccountBackup.parseImport(
                "[{\"id\":2,\"name\":\"乙\",\"proxy\":\"" + REF + "\"}]"));
        assertEquals(REF, store.findById(2).currentProxy());
    }

    @Test
    public void poolPersistsBothAndMigratesOldRef() throws Exception {
        File dir = tmp.newFolder("pool_sources");
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        MergedPoolStore store = new MergedPoolStore(dir, crypto);
        MergedPoolStore.MergedAccountPool pool =
                store.createPool("组", Arrays.asList(1L, 2L), 1000L);
        assertTrue(store.updatePoolConfig(pool.id, "组", "", false,
                ProxySources.of(MANUAL, REF, ProxySources.SUBSCRIPTION),
                false, Collections.emptyList(), null));
        MergedPoolStore again = new MergedPoolStore(dir, crypto);
        assertEquals(ProxySources.of(MANUAL, REF, ProxySources.SUBSCRIPTION),
                again.getPool(pool.id).proxySources());
        assertEquals(REF, again.getPool(pool.id).currentProxy());

        // 旧单字段入口写引用：读回来归订阅，不进手动
        assertTrue(again.updatePoolConfig(pool.id, "组", "", false,
                REF, false, Collections.emptyList(), null));
        assertEquals("", new MergedPoolStore(dir, crypto).getPool(pool.id).proxy);
        assertEquals(REF, new MergedPoolStore(dir, crypto).getPool(pool.id).currentProxy());
    }

    @Test
    public void priorityUsesCurrentSelections() {
        String account = ProxySources.of(MANUAL, REF, ProxySources.NONE).current();
        String global = ProxySources.of("socks5://127.0.0.1:1080", REF,
                ProxySources.MANUAL).current();
        // 账号选「不使用」= 走全局当前选中，不是账号存着的那份订阅
        assertEquals("global", ProxySelection.resolve(account, global, false).source);
        assertEquals("account", ProxySelection.resolve(REF, global, false).source);
        // VPN 模式保持全局
        ProxySelection.Decision vpn = ProxySelection.resolve(REF, global, true);
        assertEquals("global", vpn.source);
        assertTrue(vpn.accountIgnoredForVpn);
        assertEquals("direct", ProxySelection.resolve(account, "", false).source);
    }
}
