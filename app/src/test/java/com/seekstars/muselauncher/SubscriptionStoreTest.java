package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

/** 订阅存储：URL 加密、缓存、更新失败保留、引用检查（假 KV + 临时目录）。 */
public class SubscriptionStoreTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private AccountsStoreTest.FakeKv kv;
    private File dir;
    private ProxyCrypto crypto;
    private SubscriptionStore store;

    private static final String URL = "https://example.invalid/sub?token=SECRET123";
    private static final String YAML = "proxies:\n  - name: 香港 01\n    type: ss\n"
            + "  - name: 东京 02\n    type: ss\n";

    @Before
    public void setUp() throws Exception {
        kv = new AccountsStoreTest.FakeKv();
        dir = new File(tmp.getRoot(), "subscriptions");
        crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        store = new SubscriptionStore(kv, dir, crypto);
    }

    private SubscriptionStore reopen() {
        return new SubscriptionStore(kv, dir, crypto);
    }

    @Test
    public void urlStoredEncryptedAndRestored() {
        SubscriptionStore.Subscription s = store.add("", URL);
        assertNotNull(s);
        assertEquals("订阅 1", s.name);
        String raw = kv.getString("list", "");
        assertFalse(raw.contains("SECRET123"));
        assertFalse(raw.contains("example.invalid"));
        assertTrue(raw.contains("ENC1:"));
        assertEquals(URL, reopen().findById(s.id).url);
    }

    @Test
    public void rejectsNonHttpUrls() {
        assertNull(store.add("x", "ftp://example.invalid/sub"));
        assertNull(store.add("x", "not a url"));
        assertNull(store.add("x", ""));
        assertTrue(store.all().isEmpty());
        assertTrue(SubscriptionFetcher.isHttpUrl("http://example.invalid/s"));
        assertFalse(SubscriptionFetcher.isHttpUrl("file:///etc/passwd"));
    }

    @Test
    public void updateCachesNodesAndResolvesRef() {
        long id = store.add("机场A", URL).id;
        assertEquals(SubscriptionStore.RefStatus.NO_CACHE,
                store.checkRef(SubscriptionRef.encode(id, "香港 01")));

        SubscriptionStore.UpdateResult r = store.applyUpdate(id, YAML, 1234L);
        assertTrue(r.ok);
        assertEquals(2, r.nodeCount);
        assertTrue(store.cacheFile(id).isFile());
        assertEquals(YAML, store.readCache(id));

        String ref = SubscriptionRef.encode(id, "香港 01");
        assertEquals(SubscriptionStore.RefStatus.OK, store.checkRef(ref));
        SubscriptionStore.Resolved resolved = store.resolve(ref);
        assertNotNull(resolved);
        assertEquals(SubscriptionParser.Format.YAML, resolved.format);
        assertNull(resolved.link);
        assertEquals("订阅「机场A」· 香港 01", store.describeRef(ref));

        // 重开：节点名/更新时间从元数据回来，不用读缓存
        SubscriptionStore again = reopen();
        assertEquals(Arrays.asList("香港 01", "东京 02"), again.findById(id).nodeNames);
        assertEquals(1234L, again.findById(id).updatedAt);
    }

    @Test
    public void failedUpdateKeepsOldCache() {
        long id = store.add("机场A", URL).id;
        assertTrue(store.applyUpdate(id, YAML, 1L).ok);

        SubscriptionStore.UpdateResult bad =
                store.applyUpdate(id, "<html>403 Forbidden</html>", 2L);
        assertFalse(bad.ok);
        assertFalse(bad.error.contains("SECRET123"));
        assertEquals(YAML, store.readCache(id));
        assertEquals(Arrays.asList("香港 01", "东京 02"), store.findById(id).nodeNames);
        assertEquals(1L, store.findById(id).updatedAt);
        assertFalse(store.findById(id).lastError.isEmpty());

        // 零节点 YAML 同样不冲缓存
        assertFalse(store.applyUpdate(id, "proxies: []", 3L).ok);
        assertEquals(YAML, store.readCache(id));
    }

    @Test
    public void disappearedNodeDetected() {
        long id = store.add("机场A", URL).id;
        store.applyUpdate(id, YAML, 1L);
        SubscriptionStore.UpdateResult r = store.applyUpdate(id,
                "proxies:\n  - name: 东京 02\n    type: ss\n  - name: 新加坡 03\n    type: ss\n",
                2L);
        assertTrue(r.ok);
        assertEquals(Collections.singletonList("香港 01"), r.disappeared);
        assertEquals(SubscriptionStore.RefStatus.NODE_MISSING,
                store.checkRef(SubscriptionRef.encode(id, "香港 01")));
        assertNull(store.resolve(SubscriptionRef.encode(id, "香港 01")));
        assertEquals("", store.findById(id).lastError);
    }

    @Test
    public void uriListResolveGivesLink() {
        long id = store.add("B", URL).id;
        String link = "vless://00000000-0000-0000-0000-000000000000@example.invalid:443"
                + "?security=tls#%E9%A6%99%E6%B8%AF";
        assertTrue(store.applyUpdate(id, link + "\n", 1L).ok);
        SubscriptionStore.Resolved r = store.resolve(SubscriptionRef.encode(id, "香港"));
        assertNotNull(r);
        assertEquals(SubscriptionParser.Format.URI_LIST, r.format);
        assertEquals(link, r.link);
    }

    @Test
    public void refStatusesAndRemove() {
        assertEquals(SubscriptionStore.RefStatus.NOT_SUBSCRIPTION, store.checkRef(""));
        assertEquals(SubscriptionStore.RefStatus.NOT_SUBSCRIPTION,
                store.checkRef("vless://x@example.invalid:443"));
        assertEquals(SubscriptionStore.RefStatus.MALFORMED, store.checkRef("sub://坏"));
        assertEquals(SubscriptionStore.RefStatus.SUBSCRIPTION_MISSING,
                store.checkRef(SubscriptionRef.encode(99, "甲")));

        long id = store.add("机场A", URL).id;
        store.applyUpdate(id, YAML, 1L);
        File cache = store.cacheFile(id);
        assertTrue(store.remove(id));
        assertFalse(cache.exists());
        assertEquals(SubscriptionStore.RefStatus.SUBSCRIPTION_MISSING,
                store.checkRef(SubscriptionRef.encode(id, "香港 01")));
        // id 不复用：新订阅不会顶掉旧引用
        assertTrue(store.add("新的", URL).id > id);
    }

    @Test
    public void decryptFailureKeepsCacheAndCiphertext() throws Exception {
        long id = store.add("机场A", URL).id;
        store.applyUpdate(id, YAML, 1L);

        // 换一把密钥模拟 Keystore 密钥丢失
        SubscriptionStore lost = new SubscriptionStore(kv, dir,
                new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider()));
        assertTrue(lost.findById(id).urlDecryptFailed);
        assertEquals("", lost.findById(id).url);
        assertEquals(Arrays.asList("香港 01", "东京 02"), lost.findById(id).nodeNames);
        assertEquals(SubscriptionStore.RefStatus.OK,
                lost.checkRef(SubscriptionRef.encode(id, "香港 01")));

        // 期间改名保存不能把解不开的密文覆盖成空
        assertTrue(lost.update(id, "改名", null));
        assertEquals(URL, reopen().findById(id).url);
    }
}
