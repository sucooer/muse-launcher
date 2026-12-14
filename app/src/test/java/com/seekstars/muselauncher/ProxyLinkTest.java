package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

public class ProxyLinkTest {

    private static final String UUID = "11111111-2222-3333-4444-555555555555";

    private static JSONObject server(ProxyLink.Parsed p) throws Exception {
        return p.outbound.getJSONObject("settings").getJSONArray("servers").getJSONObject(0);
    }

    private static JSONObject vnextUser(ProxyLink.Parsed p) throws Exception {
        return p.outbound.getJSONObject("settings").getJSONArray("vnext")
                .getJSONObject(0).getJSONArray("users").getJSONObject(0);
    }

    @Test
    public void plainAndAuthHttp() throws Exception {
        ProxyLink.Parsed plain = ProxyLink.parse("http://127.0.0.1:7890");
        assertEquals("http", plain.outbound.getString("protocol"));
        assertFalse(plain.hasAuth);
        assertFalse(server(plain).has("users"));

        // 密码里有百分号编码的 @ 与 :
        ProxyLink.Parsed auth = ProxyLink.parse("http://user:p%40ss%3A1@proxy.example.com:8080");
        assertTrue(auth.hasAuth);
        JSONObject u = server(auth).getJSONArray("users").getJSONObject(0);
        assertEquals("user", u.getString("user"));
        assertEquals("p@ss:1", u.getString("pass"));
        assertEquals("http://proxy.example.com:8080", auth.describe());
    }

    @Test
    public void httpsAndSocks5Auth() throws Exception {
        ProxyLink.Parsed https = ProxyLink.parse("https://u:p@secure.example.com:8443");
        assertEquals("tls", https.outbound.getJSONObject("streamSettings").getString("security"));
        assertEquals("secure.example.com", https.outbound.getJSONObject("streamSettings")
                .getJSONObject("tlsSettings").getString("serverName"));

        ProxyLink.Parsed s5 = ProxyLink.parse("socks5://u:p@10.0.0.2:1080");
        assertEquals("socks", s5.outbound.getString("protocol"));
        assertEquals("u", server(s5).getJSONArray("users").getJSONObject(0).getString("user"));
    }

    @Test
    public void noSchemeAndIpv6() throws Exception {
        assertEquals("http", ProxyLink.parse("127.0.0.1:7890").scheme);
        ProxyLink.Parsed v6 = ProxyLink.parse("socks5://u:p@[2001:db8::1]:1080");
        assertEquals("2001:db8::1", v6.host);
        assertEquals("socks5://[2001:db8::1]:1080", v6.describe());
    }

    @Test
    public void vlessReality() throws Exception {
        ProxyLink.Parsed p = ProxyLink.parse("vless://" + UUID
                + "@reality.example.com:443?encryption=none&flow=xtls-rprx-vision"
                + "&security=reality&sni=www.microsoft.com&fp=chrome&pbk=FAKE_PUBLIC_KEY"
                + "&sid=abcd&spx=%2F&type=tcp#node");
        assertEquals("vless", p.outbound.getString("protocol"));
        assertEquals("xtls-rprx-vision", vnextUser(p).getString("flow"));
        JSONObject r = p.outbound.getJSONObject("streamSettings").getJSONObject("realitySettings");
        assertEquals("FAKE_PUBLIC_KEY", r.getString("publicKey"));
        assertEquals("www.microsoft.com", r.getString("serverName"));
        assertEquals("abcd", r.getString("shortId"));
        assertFalse(p.describe().contains(UUID));
    }

    @Test
    public void vlessWsGrpcHttpupgrade() throws Exception {
        ProxyLink.Parsed ws = ProxyLink.parse("vless://" + UUID
                + "@ws.example.com:443?type=ws&security=tls&host=cdn.example.com&path=%2Fws%3Fed%3D2048&sni=ws.example.com");
        JSONObject ss = ws.outbound.getJSONObject("streamSettings");
        assertEquals("ws", ss.getString("network"));
        assertEquals("/ws?ed=2048", ss.getJSONObject("wsSettings").getString("path"));
        assertEquals("cdn.example.com", ss.getJSONObject("wsSettings").getString("host"));

        ProxyLink.Parsed grpc = ProxyLink.parse("vless://" + UUID
                + "@g.example.com:443?type=grpc&security=tls&serviceName=gun&mode=multi");
        JSONObject g = grpc.outbound.getJSONObject("streamSettings").getJSONObject("grpcSettings");
        assertEquals("gun", g.getString("serviceName"));
        assertTrue(g.getBoolean("multiMode"));

        ProxyLink.Parsed hu = ProxyLink.parse("vless://" + UUID
                + "@h.example.com:443?type=httpupgrade&security=tls&host=h.example.com&path=%2Fup");
        assertEquals("/up", hu.outbound.getJSONObject("streamSettings")
                .getJSONObject("httpupgradeSettings").getString("path"));
    }

    @Test
    public void vmessWsTls() throws Exception {
        String json = "{\"v\":\"2\",\"ps\":\"n\",\"add\":\"vm.example.com\",\"port\":\"443\","
                + "\"id\":\"" + UUID + "\",\"aid\":\"0\",\"scy\":\"auto\",\"net\":\"ws\","
                + "\"type\":\"none\",\"host\":\"cdn.example.com\",\"path\":\"/vm\","
                + "\"tls\":\"tls\",\"sni\":\"vm.example.com\"}";
        String link = "vmess://" + Base64.getEncoder()
                .encodeToString(json.getBytes(StandardCharsets.UTF_8));
        ProxyLink.Parsed p = ProxyLink.parse(link);
        assertEquals("vmess", p.outbound.getString("protocol"));
        assertEquals(443, p.port);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("tls", ss.getString("security"));
        assertEquals("/vm", ss.getJSONObject("wsSettings").getString("path"));
        assertFalse(ProxyLink.redacted(link).contains(UUID));
    }

    @Test
    public void badLinks() {
        String[] bad = {"", "socks5://host", "http://host:99999", "socks4://h:1080",
                "trojan://p@h:443", "vless://@h:443?type=tcp",
                "vless://" + UUID + "@h:443?security=reality&type=tcp",
                "vless://" + UUID + "@h:443?type=kcp",
                "vmess://!!!notbase64json"};
        for (String b : bad) {
            try {
                ProxyLink.parse(b);
                fail("should reject: " + ProxyLink.redacted(b));
            } catch (IllegalArgumentException expected) {
                assertFalse(expected.getMessage().contains(UUID));
            }
        }
    }

    @Test
    public void needsCoreAndRedaction() {
        assertFalse(ProxyLink.needsCore(""));
        assertFalse(ProxyLink.needsCore("http://127.0.0.1:7890"));
        assertFalse(ProxyLink.needsCore("socks5://127.0.0.1:7891"));
        assertTrue(ProxyLink.needsCore("http://u:p@h:8080"));
        assertTrue(ProxyLink.needsCore("u:p@h:8080"));
        assertTrue(ProxyLink.needsCore("socks5://u:p@h:1080"));
        assertTrue(ProxyLink.needsCore("https://h:8443"));
        assertTrue(ProxyLink.needsCore("vless://" + UUID + "@h:443"));
        assertEquals("(direct)", ProxyLink.redacted(""));
        assertFalse(ProxyLink.redacted("http://u:secretpw@h.example.com:8080").contains("secretpw"));
    }

    @Test
    public void xrayConfigInbounds() throws Exception {
        JSONObject cfg = ProxyLink.xrayConfig(
                ProxyLink.parse("socks5://u:p@h.example.com:1080"), 1082, 1083);
        assertEquals(2, cfg.getJSONArray("inbounds").length());
        assertEquals(1082, cfg.getJSONArray("inbounds").getJSONObject(0).getInt("port"));
        assertEquals(1083, cfg.getJSONArray("inbounds").getJSONObject(1).getInt("port"));
        assertEquals("proxy", cfg.getJSONArray("outbounds").getJSONObject(0).getString("tag"));
    }
    @Test
    public void vlessQueryKeysCaseInsensitive() throws Exception {
        String link = "vless://" + UUID + "@a.example.com:443?Security=Reality&SNI=sni.example.com&PBK=FAKE_PUBLIC_KEY&Type=TCP#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("reality", ss.getString("security"));
        JSONObject rs = ss.getJSONObject("realitySettings");
        assertEquals("sni.example.com", rs.getString("serverName"));
        assertEquals("FAKE_PUBLIC_KEY", rs.getString("publicKey"));
        assertEquals("tcp", ss.getString("network"));
    }

    @Test
    public void vlessPbkImpliesRealityUnlessNone() throws Exception {
        String withPbk = "vless://" + UUID + "@a.example.com:443?pbk=FAKE_PUBLIC_KEY&sni=sni.example.com#node";
        ProxyLink.Parsed p1 = ProxyLink.parse(withPbk);
        JSONObject ss1 = p1.outbound.getJSONObject("streamSettings");
        assertEquals("reality", ss1.getString("security"));
        assertTrue(ss1.has("realitySettings"));

        String noneWithPbk = "vless://" + UUID + "@a.example.com:443?security=none&pbk=FAKE_PUBLIC_KEY#node";
        ProxyLink.Parsed p2 = ProxyLink.parse(noneWithPbk);
        JSONObject ss2 = p2.outbound.getJSONObject("streamSettings");
        assertEquals("none", ss2.getString("security"));
        assertFalse(ss2.has("realitySettings"));
    }

    @Test
    public void vlessTlsAliasAndServerName() throws Exception {
        String link = "vless://" + UUID + "@a.example.com:443?tls=1&serverName=cdn.example.com#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("tls", ss.getString("security"));
        JSONObject ts = ss.getJSONObject("tlsSettings");
        assertEquals("cdn.example.com", ts.getString("serverName"));
    }

    @Test
    public void vlessSplitHttpExtraAndPathOverride() throws Exception {
        String extra = "%7B%22scMaxEachPostBytes%22%3A1000000%2C%22path%22%3A%22%2Ffromextra%22%7D";
        String link = "vless://" + UUID + "@a.example.com:443?security=tls&type=splithttp&path=%2Fx&mode=auto&extra=" + extra + "#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("xhttp", ss.getString("network"));
        JSONObject xs = ss.getJSONObject("xhttpSettings");
        assertEquals("/x", xs.getString("path"));
        assertEquals("auto", xs.getString("mode"));
        // extra 的字段直接并入 xhttpSettings，显式 path 覆盖 extra 里的 path
        assertEquals(1000000, xs.getInt("scMaxEachPostBytes"));
    }

    @Test
    public void vlessAllowInsecureAndPinnedCert() throws Exception {
        String hex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        String link = "vless://" + UUID + "@a.example.com:443?security=tls&allowInsecure=1&pcs=" + hex + "&vcn=name.example.com#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        JSONObject ts = ss.getJSONObject("tlsSettings");
        assertFalse(ts.has("allowInsecure"));
        assertEquals(hex, ts.getString("pinnedPeerCertSha256"));
        assertEquals("name.example.com", ts.getString("verifyPeerCertByName"));
    }

    @Test
    public void vlessFragmentAndEncryption() throws Exception {
        String link = "vless://" + UUID + "@a.example.com:443?security=tls&encryption=#我的 节点";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        assertEquals("none", vnextUser(p).getString("encryption"));

        String mlkem = "mlkem768x25519plus.native.0rtt.AbC123";
        String link2 = "vless://" + UUID + "@a.example.com:443?security=tls&encryption=" + mlkem + "#node";
        ProxyLink.Parsed p2 = ProxyLink.parse(link2);
        assertEquals(mlkem, vnextUser(p2).getString("encryption"));
    }

    @Test
    public void vlessGrpcAuthorityAndServiceName() throws Exception {
        String link = "vless://" + UUID + "@a.example.com:443?security=tls&type=grpc&authority=grpc.example.com&serviceName=svc#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("grpc", ss.getString("network"));
        JSONObject gs = ss.getJSONObject("grpcSettings");
        assertEquals("grpc.example.com", gs.getString("authority"));
        assertEquals("svc", gs.getString("serviceName"));
    }

    @Test
    public void vlessTcpHeaderHostList() throws Exception {
        String link = "vless://" + UUID + "@a.example.com:443?security=tls&type=tcp&headerType=http&host=a.example.com,b.example.com#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("tcp", ss.getString("network"));
        JSONObject ts = ss.getJSONObject("tcpSettings");
        JSONObject header = ts.getJSONObject("header");
        assertEquals("http", header.getString("type"));
        JSONObject request = header.getJSONObject("request");
        org.json.JSONArray hosts = request.getJSONObject("headers").getJSONArray("Host");
        assertEquals(2, hosts.length());
        assertEquals("a.example.com", hosts.getString(0));
        assertEquals("b.example.com", hosts.getString(1));
    }

    @Test
    public void vlessWsPlain() throws Exception {
        String link = "vless://" + UUID + "@a.example.com:80?security=none&type=ws&path=%2Fws#node";
        ProxyLink.Parsed p = ProxyLink.parse(link);
        JSONObject ss = p.outbound.getJSONObject("streamSettings");
        assertEquals("none", ss.getString("security"));
        assertEquals("ws", ss.getString("network"));
        JSONObject ws = ss.getJSONObject("wsSettings");
        assertEquals("/ws", ws.getString("path"));
    }
}
