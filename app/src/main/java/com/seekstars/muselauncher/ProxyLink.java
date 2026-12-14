package com.seekstars.muselauncher;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 代理链接解析与 Xray 配置生成（纯 Java，可单元测试）。
 *
 * 支持 http / https / socks5（均可带 user:pass@ 认证）、vless://
 * （Reality、ws+tls、grpc、httpupgrade、xhttp、tcp）、vmess://（ws+tls 等）。
 * 协议本身交给成熟的 Xray-core，这里只做链接到配置的翻译。
 * 内置核心固定为 v26.6.27：传输支持 tcp(raw)/ws/grpc/httpupgrade/xhttp(splithttp)，
 * kcp 的 header/seed 与 h2/http/quic 传输已被上游移除，继续明确报错不支持。
 * 查询键名大小写不敏感，并接受常见别名（如 type/network/net、sni/servername/peer）。
 * 上游自 v26.2.6 起移除 tlsSettings.allowInsecure（出现即启动失败），
 * 因此这里不输出 allowInsecure/insecure，自签证书请改用 pcs（pinnedPeerCertSha256）。
 * 纪律：异常与 describe() 绝不含密码、UUID、路径或完整链接。
 */
public final class ProxyLink {

    public static final class Parsed {
        public final String scheme;
        public final String host;
        public final int port;
        public final boolean hasAuth;
        public final JSONObject outbound;

        Parsed(String scheme, String host, int port, boolean hasAuth, JSONObject outbound) {
            this.scheme = scheme;
            this.host = host;
            this.port = port;
            this.hasAuth = hasAuth;
            this.outbound = outbound;
        }

        /** 脱敏描述：只有协议 + 主机 + 端口。 */
        public String describe() {
            String h = host.contains(":") ? "[" + host + "]" : host;
            return scheme + "://" + h + ":" + port;
        }
    }

    private ProxyLink() {
    }

    /** 是否必须走内置核心桥接：vless/vmess/https，或带认证的 http/socks5。 */
    public static boolean needsCore(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("vless://") || lower.startsWith("vmess://")
                || lower.startsWith("https://")) return true;
        if (lower.startsWith("socks4://")) return false;
        // http/socks5/无 scheme：authority 里有 userinfo 才需要桥接
        String rest = s;
        int si = s.indexOf("://");
        if (si >= 0) {
            String scheme = lower.substring(0, si);
            if (!scheme.equals("http") && !scheme.equals("socks5") && !scheme.equals("socks")) {
                return false;
            }
            rest = s.substring(si + 3);
        }
        int slash = rest.indexOf('/');
        String authority = slash >= 0 ? rest.substring(0, slash) : rest;
        return authority.lastIndexOf('@') > 0;
    }

    public static String redacted(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "(direct)";
        try {
            return parse(raw).describe();
        } catch (Exception e) {
            return "(invalid)";
        }
    }

    public static Parsed parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("代理为空");
        String s = raw.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("vmess://")) return parseVmess(s.substring(8));
            if (lower.startsWith("vless://")) return parseVless(s);
            if (lower.startsWith("socks4://")) {
                throw new IllegalArgumentException("内置核心不支持 SOCKS4");
            }
            return parseSimple(s);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("代理链接无法解析");
        }
    }

    // ---------- http / https / socks5 ----------

    private static Parsed parseSimple(String s) throws JSONException {
        String withScheme = s.contains("://") ? s : "http://" + s;
        URI uri = URI.create(withScheme);
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("socks")) scheme = "socks5";
        if (!scheme.equals("http") && !scheme.equals("https") && !scheme.equals("socks5")) {
            throw new IllegalArgumentException("不支持的代理协议");
        }
        String host = requireHost(uri);
        int port = uri.getPort();
        if (port < 0) port = scheme.equals("https") ? 443 : scheme.equals("http") ? 80 : -1;
        requirePort(port);
        String[] creds = userInfo(uri);

        JSONObject server = new JSONObject().put("address", host).put("port", port);
        if (creds != null) {
            server.put("users", new JSONArray().put(
                    new JSONObject().put("user", creds[0]).put("pass", creds[1])));
        }
        JSONObject out = new JSONObject()
                .put("tag", "proxy")
                .put("protocol", scheme.equals("socks5") ? "socks" : "http")
                .put("settings", new JSONObject().put("servers", new JSONArray().put(server)));
        if (scheme.equals("https")) {
            JSONObject tls = new JSONObject();
            if (!isIp(host)) tls.put("serverName", host);
            out.put("streamSettings", new JSONObject()
                    .put("network", "tcp").put("security", "tls").put("tlsSettings", tls));
        }
        return new Parsed(scheme, host, port, creds != null, out);
    }

    // ---------- VLESS ----------

    private static Parsed parseVless(String s) throws JSONException {
        // 先去掉 fragment：备注常有中文/空格，会让 URI.create 直接抛异常
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        // 再对整串做 URI 非法字符百分号编码，未编码的 extra JSON、空格等也能解析
        s = encodeIllegalUriChars(s);
        URI uri = URI.create(s);
        String host = requireHost(uri);
        int port = uri.getPort();
        requirePort(port);
        String id = uri.getRawUserInfo();
        if (id == null || id.isEmpty()) throw new IllegalArgumentException("VLESS 缺少 UUID");
        id = pctDecode(id);
        Map<String, String> q = query(uri.getRawQuery());

        // encryption 大小写敏感（mlkem768x25519plus 的 base64 段），绝不转小写
        String encryption = first(q, "encryption");
        if (encryption.isEmpty()) encryption = "none";
        JSONObject user = new JSONObject()
                .put("id", id)
                .put("encryption", encryption);
        String flow = first(q, "flow");
        if (!flow.isEmpty()) user.put("flow", flow);
        JSONObject out = vnextOutbound("vless", host, port, user);

        String type = first(q, "type", "network", "net");
        if (type.isEmpty()) type = "tcp";
        // security 判定（保守）：显式值优先（哪怕 none 也尊重，不推断）
        String security = first(q, "security", "sec");
        if (security.isEmpty()) {
            if (!first(q, "pbk", "publickey", "public_key", "password").isEmpty()) {
                security = "reality";
            } else {
                String tlsAlias = first(q, "tls").toLowerCase(Locale.ROOT);
                if (tlsAlias.equals("tls") || tlsAlias.equals("1")
                        || tlsAlias.equals("true") || tlsAlias.equals("xtls")) {
                    security = "tls";
                } else if (tlsAlias.equals("reality")) {
                    security = "reality";
                } else {
                    security = "none";
                }
            }
        }
        out.put("streamSettings", streamSettings(type, security, host, q));
        return new Parsed("vless", host, port, true, out);
    }

    // ---------- VMess ----------

    private static Parsed parseVmess(String b64) throws JSONException {
        String t = b64.trim();
        int hash = t.indexOf('#');
        if (hash >= 0) t = t.substring(0, hash);
        t = t.replace('-', '+').replace('_', '/');
        while (t.length() % 4 != 0) t += "=";
        JSONObject j;
        try {
            j = new JSONObject(new String(Base64.getDecoder().decode(t), StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalArgumentException("VMess 链接不是合法 base64 JSON");
        }
        String host = j.optString("add", "").trim();
        if (host.isEmpty()) throw new IllegalArgumentException("VMess 缺少服务器地址");
        int port = parseInt(j.opt("port"), -1);
        requirePort(port);
        String id = j.optString("id", "").trim();
        if (id.isEmpty()) throw new IllegalArgumentException("VMess 缺少 UUID");

        JSONObject user = new JSONObject()
                .put("id", id)
                .put("alterId", parseInt(j.opt("aid"), 0))
                .put("security", emptyTo(j.optString("scy", ""), "auto"));
        JSONObject out = vnextOutbound("vmess", host, port, user);

        Map<String, String> q = new LinkedHashMap<>();
        q.put("host", j.optString("host", ""));
        q.put("path", j.optString("path", ""));
        String sni = j.optString("sni", "");
        if (sni.trim().isEmpty()) sni = j.optString("peer", "");
        q.put("sni", sni);
        q.put("alpn", j.optString("alpn", ""));
        q.put("fp", j.optString("fp", ""));
        q.put("headertype", j.optString("type", ""));
        q.put("servicename", j.optString("path", ""));
        String security = "tls".equalsIgnoreCase(j.optString("tls", "")) ? "tls" : "none";
        out.put("streamSettings", streamSettings(
                emptyTo(j.optString("net", ""), "tcp"), security, host, q));
        return new Parsed("vmess", host, port, true, out);
    }

    private static JSONObject vnextOutbound(String protocol, String host, int port,
                                            JSONObject user) throws JSONException {
        return new JSONObject()
                .put("tag", "proxy")
                .put("protocol", protocol)
                .put("settings", new JSONObject().put("vnext", new JSONArray().put(
                        new JSONObject().put("address", host).put("port", port)
                                .put("users", new JSONArray().put(user)))));
    }

    /**
     * 传输层：tcp / ws / grpc / httpupgrade / xhttp × none / tls / reality。
     * 键名大小写不敏感并接受常见别名；allowInsecure 不输出（上游已移除）。
     */
    private static JSONObject streamSettings(String type, String security, String serverHost,
                                             Map<String, String> q) throws JSONException {
        String net = type == null ? "tcp" : type.trim().toLowerCase(Locale.ROOT);
        if (net.equals("raw")) net = "tcp";
        if (net.equals("websocket")) net = "ws";
        if (net.equals("splithttp")) net = "xhttp";
        if (net.equals("http-upgrade")) net = "httpupgrade";
        if (!net.equals("tcp") && !net.equals("ws") && !net.equals("grpc")
                && !net.equals("httpupgrade") && !net.equals("xhttp")) {
            throw new IllegalArgumentException("不支持的传输类型：" + net);
        }
        String sec = security == null ? "none" : security.trim().toLowerCase(Locale.ROOT);
        if (sec.isEmpty()) sec = "none";
        if (sec.equals("xtls")) sec = "tls";
        if (!sec.equals("none") && !sec.equals("tls") && !sec.equals("reality")) {
            throw new IllegalArgumentException("不支持的安全层：" + sec);
        }
        JSONObject ss = new JSONObject().put("network", net).put("security", sec);
        String host = first(q, "host");
        String path = emptyTo(first(q, "path"), "/");
        String sni = first(q, "sni", "servername", "server_name", "peer");

        if (sec.equals("reality")) {
            String pbk = first(q, "pbk", "publickey", "public_key", "password");
            if (pbk.isEmpty()) throw new IllegalArgumentException("Reality 缺少 pbk 公钥");
            String serverName = !sni.isEmpty() ? sni : (!host.isEmpty() ? host : serverHost);
            JSONObject reality = new JSONObject()
                    .put("serverName", serverName)
                    .put("fingerprint", emptyTo(first(q, "fp", "fingerprint"), "chrome"))
                    .put("publicKey", pbk)
                    .put("shortId", first(q, "sid", "shortid", "short_id"))
                    .put("spiderX", emptyTo(first(q, "spx", "spiderx"), "/"));
            String pqv = first(q, "pqv", "mldsa65verify");
            if (!pqv.isEmpty()) reality.put("mldsa65Verify", pqv);
            ss.put("realitySettings", reality);
        } else if (sec.equals("tls")) {
            JSONObject tls = new JSONObject();
            String serverName = sni;
            if (serverName.isEmpty() && !isIp(serverHost)) serverName = serverHost;
            if (!serverName.isEmpty()) tls.put("serverName", serverName);
            String fp = first(q, "fp", "fingerprint");
            if (!fp.isEmpty()) tls.put("fingerprint", fp);
            String alpnRaw = first(q, "alpn");
            if (!alpnRaw.isEmpty()) {
                JSONArray alpn = new JSONArray();
                for (String a : alpnRaw.split(",")) {
                    if (!a.trim().isEmpty()) alpn.put(a.trim());
                }
                if (alpn.length() > 0) tls.put("alpn", alpn);
            }
            String pcs = first(q, "pcs", "pinnedpeercertsha256");
            if (!pcs.isEmpty()) tls.put("pinnedPeerCertSha256", pcs);
            String vcn = first(q, "vcn", "verifypeercertbyname");
            if (!vcn.isEmpty()) tls.put("verifyPeerCertByName", vcn);
            String ech = first(q, "ech", "echconfiglist");
            if (!ech.isEmpty() && !ech.contains("://")) tls.put("echConfigList", ech);
            // allowInsecure/insecure 参数忽略：上游 v26.2.6 起已移除该字段，
            // 输出会导致核心启动失败；自签证书应改用 pcs（pinnedPeerCertSha256）。
            ss.put("tlsSettings", tls);
        }

        switch (net) {
            case "ws": {
                JSONObject ws = new JSONObject().put("path", path);
                if (!host.isEmpty()) ws.put("host", host);
                String hb = first(q, "heartbeatperiod");
                if (!hb.isEmpty()) {
                    int period = parseInt(hb, -1);
                    if (period > 0) ws.put("heartbeatPeriod", period);
                }
                ss.put("wsSettings", ws);
                break;
            }
            case "grpc": {
                String serviceName = first(q, "servicename", "service_name", "service");
                if (serviceName.isEmpty()) {
                    String rawPath = first(q, "path");
                    if (!rawPath.isEmpty()) {
                        serviceName = rawPath.startsWith("/") ? rawPath.substring(1) : rawPath;
                    }
                }
                String mode = first(q, "mode");
                String multiMode = first(q, "multimode");
                boolean multi = mode.equalsIgnoreCase("multi")
                        || multiMode.equals("1") || multiMode.equalsIgnoreCase("true");
                JSONObject grpc = new JSONObject()
                        .put("serviceName", serviceName)
                        .put("multiMode", multi);
                String authority = first(q, "authority");
                if (!authority.isEmpty()) grpc.put("authority", authority);
                ss.put("grpcSettings", grpc);
                break;
            }
            case "httpupgrade": {
                JSONObject hu = new JSONObject().put("path", path);
                if (!host.isEmpty()) hu.put("host", host);
                ss.put("httpupgradeSettings", hu);
                break;
            }
            case "xhttp": {
                JSONObject xhttp = new JSONObject();
                // extra 是百分号编码的 JSON 对象，里面是额外的 xhttpSettings 字段
                String extra = first(q, "extra");
                if (!extra.isEmpty()) {
                    try {
                        JSONObject extraJson = new JSONObject(extra);
                        Iterator<String> keys = extraJson.keys();
                        while (keys.hasNext()) {
                            String k = keys.next();
                            xhttp.put(k, extraJson.get(k));
                        }
                    } catch (JSONException ignored) {
                        // extra 解析失败忽略，不抛
                    }
                }
                // 显式参数覆盖 extra
                xhttp.put("path", path);
                if (!host.isEmpty()) xhttp.put("host", host);
                String mode = first(q, "mode");
                if (!mode.isEmpty()) xhttp.put("mode", mode);
                ss.put("xhttpSettings", xhttp);
                break;
            }
            default:
                if (first(q, "headertype", "header_type", "header").equalsIgnoreCase("http")) {
                    JSONArray pathArr = splitCsv(path);
                    JSONArray hostArr = splitCsv(emptyTo(host, serverHost));
                    ss.put("tcpSettings", new JSONObject().put("header", new JSONObject()
                            .put("type", "http")
                            .put("request", new JSONObject()
                                    .put("path", pathArr)
                                    .put("headers", new JSONObject().put("Host", hostArr)))));
                }
        }
        return ss;
    }

    // ---------- 完整 Xray 配置 ----------

    public static JSONObject xrayConfig(Parsed p, int socksPort, int httpPort) {
        try {
            JSONObject sniffing = new JSONObject().put("enabled", true)
                    .put("destOverride", new JSONArray().put("http").put("tls").put("quic"));
            JSONArray inbounds = new JSONArray()
                    .put(new JSONObject().put("tag", "socks-in").put("listen", "127.0.0.1")
                            .put("port", socksPort).put("protocol", "socks")
                            .put("settings", new JSONObject().put("udp", true))
                            .put("sniffing", new JSONObject(sniffing.toString())))
                    .put(new JSONObject().put("tag", "http-in").put("listen", "127.0.0.1")
                            .put("port", httpPort).put("protocol", "http")
                            .put("settings", new JSONObject())
                            .put("sniffing", sniffing));
            return new JSONObject()
                    .put("log", new JSONObject().put("loglevel", "warning"))
                    .put("dns", new JSONObject().put("servers",
                            new JSONArray().put("1.1.1.1").put("8.8.8.8")))
                    .put("inbounds", inbounds)
                    .put("outbounds", new JSONArray()
                            .put(new JSONObject(p.outbound.toString()))
                            .put(new JSONObject().put("tag", "direct").put("protocol", "freedom")));
        } catch (JSONException e) {
            throw new IllegalStateException("生成核心配置失败", e);
        }
    }

    // ---------- 小工具 ----------

    private static String requireHost(URI uri) {
        String host = uri.getHost();
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("代理缺少主机名");
        // URI.getHost() 对 IPv6 带方括号，核心配置里不要
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        return host;
    }

    private static void requirePort(int port) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("代理端口无效");
    }

    private static String[] userInfo(URI uri) {
        String ui = uri.getRawUserInfo();
        if (ui == null || ui.isEmpty()) return null;
        int c = ui.indexOf(':');
        if (c < 0) return new String[]{pctDecode(ui), ""};
        return new String[]{pctDecode(ui.substring(0, c)), pctDecode(ui.substring(c + 1))};
    }

    /** 解析查询串：键 pctDecode 后 trim 并转小写，值 pctDecode 后原样保留。 */
    private static Map<String, String> query(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            if (eq < 0) out.put(pctDecode(pair).trim().toLowerCase(Locale.ROOT), "");
            else out.put(pctDecode(pair.substring(0, eq)).trim().toLowerCase(Locale.ROOT),
                    pctDecode(pair.substring(eq + 1)));
        }
        return out;
    }

    /** 按顺序返回第一个非 null 且 trim 后非空的值（返回 trim 后的值），都没有返回 ""。 */
    private static String first(Map<String, String> q, String... names) {
        if (q == null || names == null) return "";
        for (String name : names) {
            if (name == null) continue;
            String v = q.get(name);
            if (v != null) {
                String t = v.trim();
                if (!t.isEmpty()) return t;
            }
        }
        return "";
    }

    /**
     * 对 URI 非法字符做百分号编码（UTF-8，%XX 大写十六进制）：
     * 字符 <= 0x20、>= 0x7f、或属于 "\"<>\\^`{|}" 时编码，其余原样。
     * 已有的 %XX 不动，之后由 pctDecode 还原。
     */
    private static String encodeIllegalUriChars(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int len = Character.charCount(cp);
            boolean illegal = cp <= 0x20 || cp >= 0x7f
                    || cp == '"' || cp == '<' || cp == '>' || cp == '\\'
                    || cp == '^' || cp == '`' || cp == '{' || cp == '|' || cp == '}';
            if (illegal) {
                byte[] bytes = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    sb.append('%');
                    sb.append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xF, 16)));
                    sb.append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
                }
            } else {
                sb.append(s, i, i + len);
            }
            i += len;
        }
        return sb.toString();
    }

    /** 百分号解码（UTF-8）；+ 保持原样，分享链接与 userinfo 都不是表单编码。 */
    static String pctDecode(String s) {
        if (s == null) return "";
        ByteArrayOutputStream buf = new ByteArrayOutputStream(s.length());
        for (int i = 0; i < s.length(); ) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                int hi = Character.digit(s.charAt(i + 1), 16);
                int lo = Character.digit(s.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    buf.write((hi << 4) + lo);
                    i += 3;
                    continue;
                }
            }
            byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
            buf.write(b, 0, b.length);
            i++;
        }
        return new String(buf.toByteArray(), StandardCharsets.UTF_8);
    }

    /** 逗号拆数组：去空、trim。 */
    private static JSONArray splitCsv(String s) {
        JSONArray arr = new JSONArray();
        if (s == null) return arr;
        for (String part : s.split(",")) {
            String t = part.trim();
            if (!t.isEmpty()) arr.put(t);
        }
        return arr;
    }

    private static boolean isIp(String host) {
        return host.contains(":") || host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
    }


    private static String emptyTo(String s, String def) {
        return s == null || s.isEmpty() ? def : s;
    }

    private static int parseInt(Object v, int def) {
        if (v instanceof Number) return ((Number) v).intValue();
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return def;
        }
    }
}
