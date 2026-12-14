package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

/**
 * 1.8.1 真机反馈：编辑订阅无法保存、默认名序号叠加。全部合成地址，
 * 不用任何真实订阅。
 */
public class SubscriptionEditTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private AccountsStoreTest.FakeKv kv;
    private File dir;
    private ProxyCrypto.MemoryKeyProvider keys;
    private ProxyCrypto crypto;
    private SubscriptionStore store;

    private static final String URL = "https://example.invalid/sub?token=SYNTHETIC";
    private static final String URL2 = "https://example.invalid/other?token=SYNTHETIC2";

    @Before
    public void setUp() throws Exception {
        kv = new AccountsStoreTest.FakeKv();
        dir = new File(tmp.getRoot(), "subscriptions");
        keys = new ProxyCrypto.MemoryKeyProvider();
        crypto = new ProxyCrypto(keys);
        store = new SubscriptionStore(kv, dir, crypto);
    }

    private SubscriptionStore reopen() {
        return new SubscriptionStore(kv, dir, crypto);
    }

    @Test
    public void editEmptyNameSameUrlSaves() {
        long id = store.add("", URL).id;
        // 截图形态：名称为空、URL 已填（与已存相同）点保存
        SubscriptionStore.SaveResult r = store.updateDetailed(id, "", URL);
        assertTrue(r.ok());
        assertFalse(r.urlChanged);
        assertEquals("订阅 1", reopen().findById(id).name);
        assertEquals(URL, reopen().findById(id).url);
    }

    @Test
    public void editOnlyNameOnlyUrlAndNothing() {
        long id = store.add("", URL).id;
        assertTrue(store.updateDetailed(id, "机场A", URL).ok());
        assertEquals("机场A", reopen().findById(id).name);
        assertEquals(URL, reopen().findById(id).url);

        SubscriptionStore.SaveResult urlOnly = store.updateDetailed(id, "机场A", URL2);
        assertTrue(urlOnly.ok());
        assertTrue(urlOnly.urlChanged);
        assertEquals(URL2, reopen().findById(id).url);

        // 都不改、以及 URL 留空，都成功且不算改地址（UI 不重拉）
        assertFalse(store.updateDetailed(id, "机场A", URL2).urlChanged);
        assertTrue(store.updateDetailed(id, "", "").ok());
        assertEquals(URL2, reopen().findById(id).url);
    }

    @Test
    public void unchangedUrlDoesNotDependOnReEncryption() {
        long id = store.add("", URL).id;
        // 同一把钥匙能解密、但加密开始失败（Keystore 异常）：只改名/不改
        // 必须复用落盘密文保存成功；旧代码每次保存重加密全部 URL，这里会失败。
        ProxyCrypto noEncrypt = new ProxyCrypto(keys) {
            @Override
            public String encrypt(String plaintext) {
                return null;
            }
        };
        SubscriptionStore broken = new SubscriptionStore(kv, dir, noEncrypt);
        assertEquals(URL, broken.findById(id).url);
        assertTrue(broken.updateDetailed(id, "改名", URL).ok());
        assertTrue(broken.updateDetailed(id, "", "").ok());
        assertEquals("改名", reopen().findById(id).name);
        assertEquals(URL, reopen().findById(id).url);
        // 真改地址时加密失败要报保存失败（不是地址无效），且旧地址不丢
        assertEquals(SubscriptionStore.SaveError.SAVE_FAILED,
                broken.updateDetailed(id, "", URL2).error);
        assertEquals(URL, reopen().findById(id).url);
    }

    @Test
    public void failuresHaveExactReasons() {
        long id = store.add("机场A", URL).id;
        store.add("机场B", URL2);
        assertEquals(SubscriptionStore.SaveError.INVALID_URL,
                store.updateDetailed(id, "", "ftp://example.invalid/x").error);
        assertEquals(SubscriptionStore.SaveError.DUPLICATE_NAME,
                store.updateDetailed(id, "机场B", URL).error);
        assertEquals(SubscriptionStore.SaveError.NOT_FOUND,
                store.updateDetailed(999, "", URL).error);
        assertEquals(SubscriptionStore.SaveError.DUPLICATE_NAME,
                store.addDetailed(" 机场a ", URL2).error);
        assertEquals(SubscriptionStore.SaveError.INVALID_URL,
                store.addDetailed("", "not a url").error);
        // 失败不改数据
        assertEquals("机场A", reopen().findById(id).name);
        assertEquals(URL, reopen().findById(id).url);
        assertEquals(2, reopen().all().size());
    }

    @Test
    public void legacyDuplicateNamesDoNotBlockUrlEdit() {
        // 旧数据可能本就重名（绕过新校验直接造）：名字没动时不查重复
        long a = store.add("同名", URL).id;
        long b = store.add("别的", URL2).id;
        store.findById(b).name = "同名";
        assertTrue(store.update(b, "同名", null));
        assertTrue(store.updateDetailed(a, "同名", URL2).ok());
    }

    @Test
    public void pastedUrlWhitespaceIsCleaned() {
        SubscriptionStore.Subscription s = store.add("",
                "  https://example.invalid/sub?token=SYN\n THETIC\u200B ");
        assertNotNull(s);
        assertEquals(URL, s.url);
        assertEquals("clash.meta/1.19.35", SubscriptionFetcher.DEFAULT_USER_AGENT);
    }

    @Test
    public void defaultNameIsSmallestFreeNumber() {
        long a = store.add("", URL).id;
        long b = store.add("", URL).id;
        long c = store.add("", URL).id;
        assertEquals("订阅 3", store.findById(c).name);
        // 删光再加：回到 1，不从删除的序号后面叠加；内部 id 照旧只增
        store.remove(a);
        store.remove(b);
        store.remove(c);
        SubscriptionStore.Subscription again = store.add("", URL);
        assertEquals("订阅 1", again.name);
        assertTrue(again.id > c);

        // 已有 1 和 3 新建是 2
        store.add("订阅 3", URL);
        assertEquals("订阅 2", store.add("", URL).name);
    }

    @Test
    public void defaultNameCrossLanguageAndCustom() {
        assertEquals("订阅 1", SubscriptionStore.defaultName(
                Collections.emptyList(), "订阅 %1$d"));
        assertEquals("Subscription 2", SubscriptionStore.defaultName(
                Arrays.asList("订阅 1"), "Subscription %1$d"));
        assertEquals("订阅 2", SubscriptionStore.defaultName(
                Arrays.asList("Subscription 1", "机场A"), "订阅 %1$d"));
        assertEquals("订阅 3", SubscriptionStore.defaultName(
                Arrays.asList("订阅1", "subscription 2"), "订阅 %1$d"));
        // 自填默认名占号；普通自填名不占
        assertEquals("订阅 1", SubscriptionStore.defaultName(
                Arrays.asList("机场A", "订阅 2"), "订阅 %1$d"));

        SubscriptionStore en = new SubscriptionStore(
                new AccountsStoreTest.FakeKv(), new File(tmp.getRoot(), "en"),
                crypto, "Subscription %1$d");
        assertEquals("Subscription 1", en.add("", URL).name);
    }
}
