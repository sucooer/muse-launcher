package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/** ProxyLink + MihomoConfig 纯逻辑：校验、脱敏、规范化与配置骨架。协议本体由 mihomo 解析。 */
public class ProxyLinkTest {
    private static final String UUID = "11111111-2222-4333-8444-555555555555";
    private static String b64(String s) { return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }
    private static String b64u(String s) { return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }

    @Test public void plainAuthAndDefaults() {
        assertFalse(ProxyLink.parse("http://127.0.0.1:7890").hasAuth);
        assertTrue(ProxyLink.parse("http://user:p%40ss%3A1@proxy.example.com:8080").hasAuth);
        assertEquals(443, ProxyLink.parse("https://secure.example.com").port);
        assertEquals(80, ProxyLink.parse("http://proxy.example.com").port);
        assertEquals("http", ProxyLink.parse("127.0.0.1:7890").scheme);
        assertEquals("socks5", ProxyLink.parse("socks://u:p@10.0.0.2:1080").scheme);
        ProxyLink.Parsed v6 = ProxyLink.parse("socks5://u:p@[2001:db8::1]:1080");
        assertEquals("2001:db8::1", v6.host);
        assertEquals("socks5://[2001:db8::1]:1080", v6.describe());
        assertEquals("http://h.example.com:8080", ProxyLink.parse("http://u:p@h.example.com:8080#香港 节点").describe());
    }

    @Test public void coreSchemesParseAndRedact() {
        String[] links = {
            "vless://" + UUID + "@a.example.com:443?security=reality&pbk=FAKEKEY&sid=ab#n",
            "trojan://synthpass@a.example.com:443?sni=a.example.com#n",
            "hysteria2://synthpass@a.example.com:443?sni=a.example.com&insecure=1#n",
            "hy2://synthpass@a.example.com:443#n",
            "hysteria://a.example.com:443?auth=synthpass&peer=a.example.com&up=10&down=50#n",
            "tuic://" + UUID + ":synthpass@a.example.com:443?sni=a.example.com#n",
            "anytls://synthpass@a.example.com:443?sni=a.example.com#n",
            "ss://" + b64u("aes-128-gcm:synthpass") + "@a.example.com:8388#n",
            "ss://" + b64("aes-128-gcm:synthpass@a.example.com:8388") + "#n",
            "ssr://" + b64u("a.example.com:8388:origin:aes-128-cfb:plain:" + b64u("synthpass") + "/?remarks=" + b64u("N")),
        };
        for (String link : links) {
            assertTrue(ProxyLink.needsCore(link));
            ProxyLink.Parsed p = ProxyLink.parse(link);
            assertEquals("a.example.com", p.host);
            assertFalse(p.describe().contains("synthpass"));
            assertFalse(p.describe().contains(UUID));
            assertFalse(ProxyLink.redacted(link).contains("synthpass"));
        }
    }

    @Test public void vmessBothForms() throws Exception {
        String json = "{\"v\":\"2\",\"ps\":\"香港 01\",\"add\":\"vm.example.com\",\"port\":\"443\",\"id\":\"" + UUID + "\",\"aid\":\"0\",\"net\":\"ws\",\"tls\":\"tls\"}";
        String link = "vmess://" + b64(json);
        assertEquals("vmess://vm.example.com:443", ProxyLink.parse(link).describe());
        String out = ProxyLink.mihomoProviderContent(link).trim();
        JSONObject d = new JSONObject(new String(Base64.getDecoder().decode(out.substring(8)), StandardCharsets.UTF_8));
        assertEquals("NODE", d.getString("ps"));
        assertEquals(UUID, d.getString("id"));
        String aead = "vmess://" + UUID + "@vm.example.com:443?security=tls&type=ws#备注";
        assertEquals(443, ProxyLink.parse(aead).port);
        assertTrue(ProxyLink.mihomoProviderContent(aead).trim().endsWith("#NODE"));
    }

    @Test public void badLinks() {
        String[] bad = {"", "socks5://host", "http://host:99999", "socks4://h:1080",
            "unknownscheme://p@h:443", "vless://@h:443?type=tcp", "vless://" + UUID + "@h?type=tcp",
            "vmess://!!!notbase64json", "ss://" + b64("no-at-sign-here"), "sub://abc", "sub://0/x"};
        for (String b : bad) {
            try { ProxyLink.parse(b); fail("should reject: " + ProxyLink.redacted(b)); }
            catch (IllegalArgumentException e) { assertFalse(e.getMessage().contains(UUID)); }
        }
    }

    @Test public void needsCoreAndRedaction() {
        assertFalse(ProxyLink.needsCore("")); assertFalse(ProxyLink.needsCore(null));
        assertFalse(ProxyLink.needsCore("http://127.0.0.1:7890"));
        assertFalse(ProxyLink.needsCore("socks5://127.0.0.1:7891"));
        assertFalse(ProxyLink.needsCore("socks4://h:1080"));
        assertFalse(ProxyLink.needsCore("unknownscheme://u:p@h:1"));
        assertTrue(ProxyLink.needsCore("http://u:p@h:8080"));
        assertTrue(ProxyLink.needsCore("u:p@h:8080"));
        assertTrue(ProxyLink.needsCore("https://h:8443"));
        assertTrue(ProxyLink.needsCore(SubscriptionRef.encode(3, "香港 01")));
        assertTrue(ProxyLink.needsCore("sub://broken"));
        assertEquals("(direct)", ProxyLink.redacted(""));
        assertEquals("(invalid)", ProxyLink.redacted("sub://broken"));
        assertEquals("订阅节点 · 香港 01", ProxyLink.redacted(SubscriptionRef.encode(3, "香港 01")));
        assertFalse(ProxyLink.redacted("http://u:secretpw@h.example.com:8080").contains("secretpw"));
    }

    @Test public void simpleProxyYamlKeepsCredentialsExact() {
        String yaml = ProxyLink.mihomoProviderContent("socks5://user:p%40ss%3A1@10.0.0.2:1080#备注");
        assertTrue(yaml.contains("type: socks5")); assertTrue(yaml.contains("name: NODE"));
        assertTrue(yaml.contains("username: \"user\""));
        assertTrue(yaml.contains("password: \"p@ss:1\"")); // URI 转换会丢含 ':' 密码，YAML 保真
        assertTrue(yaml.contains("udp: true"));
        String legacy = ProxyLink.mihomoProviderContent("user:pass@proxy.example.com:8080");
        assertTrue(legacy.contains("type: http")); assertTrue(legacy.contains("server: \"proxy.example.com\""));
        String https = ProxyLink.mihomoProviderContent("https://u:p@secure.example.com:8443");
        assertTrue(https.contains("tls: true")); assertTrue(https.contains("sni: \"secure.example.com\""));
        assertFalse(https.contains("skip-cert-verify"));
        assertFalse(ProxyLink.mihomoProviderContent("https://u:p@10.0.0.2:8443").contains("sni:"));
        assertFalse(ProxyLink.mihomoProviderContent("http://127.0.0.1:7890").contains("username:"));
    }

    @Test public void uriNormalizationRenamesNodeOnly() {
        String v = "vless://" + UUID + "@a.example.com:443?security=none&type=tcp";
        assertEquals(v + "#NODE\n", ProxyLink.mihomoProviderContent(v));
        assertEquals(v + "#NODE\n", ProxyLink.mihomoProviderContent(v + "#香港 节点"));
        String ssr = "ssr://" + b64u("a.example.com:8388:origin:aes-128-cfb:plain:c3ludGg/?remarks=QQ");
        assertEquals(ssr + "\n", ProxyLink.mihomoProviderContent(ssr + "#x"));
        // ss 旧式整串 base64（带 padding）重拼 SIP002，mihomo 才收
        String legacy = ProxyLink.mihomoProviderContent("ss://" + b64("aes-128-gcm:synthpass@a.example.com:8388") + "#old");
        assertEquals("ss://" + b64u("aes-128-gcm:synthpass") + "@a.example.com:8388#NODE\n", legacy);
        try { ProxyLink.mihomoProviderContent(SubscriptionRef.encode(1, "n")); fail("sub must not normalize"); }
        catch (IllegalArgumentException expected) { }
    }

    @Test public void configYamlSkeleton() {
        String y = MihomoConfig.configYaml("deadbeef", 1081, 19090);
        for (String s : new String[]{"mixed-port: 1081\n","bind-address: 127.0.0.1\n","allow-lan: false\n",
            "mode: rule\n","ipv6: false\n","external-controller: 127.0.0.1:19090\n","secret: \"deadbeef\"\n",
            "dns:\n  enable: false\n","path: ./provider.data\n","health-check:\n      enable: false\n",
            "override:\n      udp: true\n","use: [sub]\n","empty-fallback: REJECT\n",
            "rules: [\"MATCH,SELECT\"]\n","store-selected: false\n"}) assertTrue(s, y.contains(s));
    }

    @Test public void yamlQuoteAndApiJson() throws Exception {
        assertEquals("\"a\\\"b\\\\c\\nd\"", MihomoConfig.yamlQuote("a\"b\\c\nd"));
        assertEquals("\"香港\"", MihomoConfig.yamlQuote("香港"));
        assertEquals("\"\"", MihomoConfig.yamlQuote(null));
        String json = "{\"proxies\":[{\"name\":\"香港 01\",\"udp\":true},{\"name\":\"B\",\"udp\":false},{\"name\":\"\"},{}]}";
        assertEquals(Arrays.asList("香港 01", "B"), MihomoConfig.nodeNames(json));
        assertEquals(Boolean.TRUE, MihomoConfig.nodeUdp(json, "香港 01"));
        assertEquals(Boolean.FALSE, MihomoConfig.nodeUdp(json, "B"));
        assertNull(MihomoConfig.nodeUdp(json, "missing"));
        assertTrue(MihomoConfig.nodeNames("not json").isEmpty());
        assertTrue(MihomoConfig.nodeNames(null).isEmpty());
        assertEquals("香港 01", new JSONObject(MihomoConfig.selectBody("香港 01")).getString("name"));
    }
}
