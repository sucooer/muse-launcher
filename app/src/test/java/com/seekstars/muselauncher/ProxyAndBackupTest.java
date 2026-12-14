package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 出口 IP 解析、Clash 端口映射、账号备份导出/导入（纯 JVM 测试，无网络） */
public class ProxyAndBackupTest {

    // ---------- 出口 IP ----------

    @Test
    public void exitIp_parseIpWhoIsSuccessWithCountry() {
        ExitIpInfo info = ExitIpInfo.parse(
                "{\"success\":true,\"ip\":\"1.2.3.4\",\"country\":\"United States\"}");
        assertNotNull(info);
        assertEquals("1.2.3.4", info.ip);
        assertEquals("United States", info.country);
        assertEquals("1.2.3.4 (United States)", info.display());
    }

    @Test
    public void exitIp_parseIpWhoIsFailReturnsNull() {
        assertNull(ExitIpInfo.parse("{\"success\":false,\"ip\":\"1.2.3.4\"}"));
    }

    @Test
    public void exitIp_parseSuccessWithCountry() {
        ExitIpInfo info = ExitIpInfo.parse(
                "{\"status\":\"success\",\"query\":\"1.2.3.4\",\"country\":\"Japan\"}");
        assertNotNull(info);
        assertEquals("1.2.3.4", info.ip);
        assertEquals("Japan", info.country);
        assertEquals("1.2.3.4 (Japan)", info.display());
    }

    @Test
    public void exitIp_parseWithoutCountry() {
        ExitIpInfo info = ExitIpInfo.parse("{\"status\":\"success\",\"query\":\"8.8.8.8\"}");
        assertNotNull(info);
        assertEquals("8.8.8.8", info.display());
    }

    @Test
    public void exitIp_parseFailStatusReturnsNull() {
        assertNull(ExitIpInfo.parse("{\"status\":\"fail\",\"message\":\"private range\"}"));
    }

    @Test
    public void exitIp_parseMissingIpReturnsNull() {
        assertNull(ExitIpInfo.parse("{\"status\":\"success\",\"country\":\"Japan\"}"));
        assertNull(ExitIpInfo.parse("not json"));
        assertNull(ExitIpInfo.parse(null));
        assertNull(ExitIpInfo.parse(""));
    }

    @Test
    public void exitIp_displayWithoutCountry() {
        assertEquals("1.2.3.4", ExitIpInfo.display("1.2.3.4", ""));
        assertEquals("1.2.3.4", ExitIpInfo.display("1.2.3.4", null));
    }

    @Test
    public void exitIp_unquoteJsString() {
        assertEquals("{\"query\":\"1.2.3.4\"}",
                AccountConfigActivity.unquoteJsString("\"{\\\"query\\\":\\\"1.2.3.4\\\"}\""));
        assertNull(AccountConfigActivity.unquoteJsString(null));
        assertNull(AccountConfigActivity.unquoteJsString("null"));
    }

    // ---------- Clash 端口探测 ----------

    @Test
    public void clashPortRange_is7890to7899() {
        assertEquals(7890, AccountConfigActivity.CLASH_PORT_START);
        assertEquals(7899, AccountConfigActivity.CLASH_PORT_END);
        assertEquals(10, AccountConfigActivity.CLASH_PORT_END
                - AccountConfigActivity.CLASH_PORT_START + 1);
    }

    @Test
    public void proxyUrlForPort_allHttpIncluding7892() {
        assertEquals("http://127.0.0.1:7890", AccountConfigActivity.proxyUrlForPort(7890));
        assertEquals("http://127.0.0.1:7891", AccountConfigActivity.proxyUrlForPort(7891));
        assertEquals("http://127.0.0.1:7892", AccountConfigActivity.proxyUrlForPort(7892));
        assertEquals("http://127.0.0.1:7894", AccountConfigActivity.proxyUrlForPort(7894));
        assertEquals("http://127.0.0.1:7899", AccountConfigActivity.proxyUrlForPort(7899));
    }

    @Test
    public void probeLocalProxy_returnsZeroWhenNothingListening() {
        int port = AccountConfigActivity.probeLocalProxy();
        assertTrue(port == 0
                || (port >= AccountConfigActivity.CLASH_PORT_START
                && port <= AccountConfigActivity.CLASH_PORT_END));
    }

    // ---------- 账号备份 ----------

    private List<Account> twoAccounts() {
        Account a = new Account(1, "一号");
        a.avatar = "一";
        a.proxy = "http://user:pass@127.0.0.1:7891";
        a.tags.add("主力");
        Account b = new Account(2, "二号");
        b.avatar = "二";
        b.proxy = "http://127.0.0.1:7892";
        b.tags.add("测试");
        return Arrays.asList(a, b);
    }

    @Test
    public void backup_exportRoundTripPreservesOrderAndFields() {
        String json = AccountBackup.exportJson(twoAccounts());
        assertNotNull(json);
        assertFalse(json.contains("user:pass"));
        List<Account> back = AccountBackup.parseImport(json);
        assertNotNull(back);
        assertEquals(2, back.size());
        assertEquals("一号", back.get(0).name);
        assertEquals("http://127.0.0.1:7891", back.get(0).proxy);
        assertEquals("一", back.get(0).avatar);
        assertEquals("主力", back.get(0).tags.get(0));
        assertEquals("二号", back.get(1).name);
        assertEquals("http://127.0.0.1:7892", back.get(1).proxy);
    }

    @Test
    public void backup_exportOptInKeepsCredentials() {
        String json = AccountBackup.exportJson(twoAccounts(), true);
        assertNotNull(json);
        List<Account> back = AccountBackup.parseImport(json);
        assertNotNull(back);
        assertEquals("http://user:pass@127.0.0.1:7891", back.get(0).proxy);
    }

    @Test
    public void backup_stripProxyCredentials() {
        assertEquals("http://127.0.0.1:7891",
                AccountBackup.stripProxyCredentials("http://user:pass@127.0.0.1:7891"));
        assertEquals("socks5://127.0.0.1:1080",
                AccountBackup.stripProxyCredentials("socks5://user@127.0.0.1:1080"));
        assertEquals("http://127.0.0.1:7891",
                AccountBackup.stripProxyCredentials("http://127.0.0.1:7891"));
        assertEquals("1.2.3.4:3129",
                AccountBackup.stripProxyCredentials("user:pass@1.2.3.4:3129"));
        assertEquals("", AccountBackup.stripProxyCredentials(""));
        assertEquals("", AccountBackup.stripProxyCredentials(null));
        // vless/vmess 整条算凭据：默认备份只留协议+主机+端口
        assertEquals("vless://host.example:443",
                AccountBackup.stripProxyCredentials(
                        "vless://placeholder-id@host.example:443?security=none&type=tcp"));
        String vmessJson = "{\"add\":\"host.example\",\"port\":443,"
                + "\"id\":\"placeholder-id\",\"net\":\"tcp\"}";
        String vmess = "vmess://" + java.util.Base64.getEncoder().encodeToString(
                vmessJson.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals("vmess://host.example:443",
                AccountBackup.stripProxyCredentials(vmess));
        assertEquals("", AccountBackup.stripProxyCredentials("vmess://not-valid"));
        assertEquals("https://example.com/sub",
                AccountBackup.stripProxyCredentials(
                        "https://example.com/sub?token=placeholder"));
    }

    @Test
    public void backup_migrationEncryptsPlaintextCredentialsOnLoad() throws Exception {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        kv.putString("list",
                "[{\"id\":1,\"name\":\"一号\",\"avatar\":\"一\",\"hasImage\":false,"
                        + "\"proxy\":\"http://user:pass@127.0.0.1:7891\",\"tags\":[]}]");
        kv.putLong("nextId", 2L);
        kv.putLong("currentId", 1L);
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        AccountsStore store = new AccountsStore(kv, crypto);
        assertEquals("http://user:pass@127.0.0.1:7891", store.findById(1L).proxy);
        String persisted = kv.getString("list", "");
        assertFalse("migration must not leave plaintext credentials on disk",
                persisted.contains("user:pass"));
        assertTrue("migrated value must be ENC1 ciphertext",
                persisted.contains("ENC1:"));
        String prev = kv.getString("list_prev", "");
        assertFalse(prev.contains("user:pass"));
        AccountsStore s2 = new AccountsStore(kv, crypto);
        assertEquals("http://user:pass@127.0.0.1:7891", s2.findById(1L).proxy);
    }

    @Test
    public void backup_exportStripsImageAndShortcutToken() {
        Account a = new Account(1, "一号");
        a.hasImage = true;
        a.shortcutToken = "secret-token";
        String json = AccountBackup.exportJson(Arrays.asList(a));
        List<Account> back = AccountBackup.parseImport(json);
        assertNotNull(back);
        assertEquals(1, back.size());
        assertFalse(back.get(0).hasImage);
        assertNull(back.get(0).shortcutToken);
    }

    @Test
    public void backup_parseCorruptReturnsNull() {
        assertNull(AccountBackup.parseImport(null));
        assertNull(AccountBackup.parseImport(""));
        assertNull(AccountBackup.parseImport("   "));
        assertNull(AccountBackup.parseImport("{这不是JSON"));
        assertNull(AccountBackup.parseImport("{\"id\":1}"));
        assertNull(AccountBackup.parseImport("not a backup"));
    }

    @Test
    public void backup_importPreservesIdsAndOrder() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore store = new AccountsStore(kv);
        List<Account> parsed = AccountBackup.parseImport(AccountBackup.exportJson(twoAccounts()));
        assertEquals(2, store.importAccounts(parsed));
        assertEquals(2, store.all().size());
        assertEquals(1L, store.all().get(0).id);
        assertEquals("一号", store.all().get(0).name);
        assertEquals(2L, store.all().get(1).id);
        AccountsStore s2 = new AccountsStore(kv);
        assertEquals(2, s2.all().size());
        assertEquals("http://127.0.0.1:7892", s2.findById(2L).proxy);
    }

    @Test
    public void backup_importSameIdUpdatesInPlaceInsteadOfDuplicating() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore store = new AccountsStore(kv);
        Account existing = store.addDefault();
        existing.proxy = "http://127.0.0.1:7891";
        store.save();

        Account clash = new Account(1, "导入号");
        clash.proxy = "http://127.0.0.1:7899";
        List<Account> parsed = AccountBackup.parseImport(
                AccountBackup.exportJson(Arrays.asList(clash)));
        assertEquals(1, store.importAccounts(parsed));
        assertEquals(1, store.all().size());
        assertEquals("导入号", store.findById(1L).name);
        assertEquals("http://127.0.0.1:7899", store.findById(1L).proxy);
        assertEquals(2L, store.addDefault().id);
    }

    @Test
    public void backup_reimportSameFileIsIdempotent() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore store = new AccountsStore(kv);
        String json = AccountBackup.exportJson(twoAccounts());
        assertEquals(2, store.importAccounts(AccountBackup.parseImport(json)));
        assertEquals(2, store.all().size());
        assertEquals(2, store.importAccounts(AccountBackup.parseImport(json)));
        assertEquals(2, store.all().size());
        assertEquals("一号", store.findById(1L).name);
        assertEquals("http://127.0.0.1:7892", store.findById(2L).proxy);
    }

    @Test
    public void backup_importEmptyOrNullImportsZero() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore store = new AccountsStore(kv);
        assertEquals(0, store.importAccounts(null));
        assertEquals(0, store.importAccounts(new ArrayList<>()));
        assertTrue(store.all().isEmpty());
    }

    @Test
    public void backup_importIntoEmptyStoreSetsCurrent() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        AccountsStore store = new AccountsStore(kv);
        store.importAccounts(AccountBackup.parseImport(AccountBackup.exportJson(twoAccounts())));
        assertEquals(1L, store.getCurrentId());
    }

    @Test
    public void backup_summarizeAllExistingCountsAsUpdate() {
        AccountBackup.ImportSummary s =
                AccountBackup.summarize(twoAccounts(), twoAccounts());
        assertEquals(2, s.total);
        assertEquals(2, s.update);
        assertEquals(0, s.add);
    }

    @Test
    public void backup_summarizeAllNewCountsAsAdd() {
        AccountBackup.ImportSummary s =
                AccountBackup.summarize(new ArrayList<>(), twoAccounts());
        assertEquals(2, s.total);
        assertEquals(0, s.update);
        assertEquals(2, s.add);
    }

    @Test
    public void backup_summarizeMixedAndDuplicateIds() {
        List<Account> existing = Arrays.asList(new Account(1, "一号"));
        List<Account> imported = Arrays.asList(
                new Account(1, "一号"), new Account(3, "三号"), new Account(3, "三号"));
        AccountBackup.ImportSummary s = AccountBackup.summarize(existing, imported);
        assertEquals(2, s.total);
        assertEquals(1, s.update);
        assertEquals(1, s.add);
    }

    @Test
    public void backup_summarizeNullsAreZero() {
        AccountBackup.ImportSummary s = AccountBackup.summarize(null, null);
        assertEquals(0, s.total);
        assertEquals(0, s.update);
        assertEquals(0, s.add);
    }
}
