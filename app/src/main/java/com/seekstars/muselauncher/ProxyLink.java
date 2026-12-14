package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;

/**
 * 代理链接校验与 mihomo 规范化（纯 Java，可单元测试）。
 *
 * <p>协议本体交给 mihomo 的 file provider（Clash YAML / URI 都吃），这里
 * 不再像 Xray 时代那样逐参数翻译配置：只校验 scheme/主机/端口、给脱敏
 * 描述，并把单条链接变成 provider 文件内容。核心不接受的节点会在启动后
 * 因「provider 无节点」被 ProxyCore 明确报错，不会悄悄直连。
 *
 * <p>单链接节点名统一 NODE（改 fragment / vmess 的 ps；ssr 名字在 base64
 * remarks 里改不了，运行时选唯一节点）。http/https/socks5 输出 YAML 而
 * 不是 URI：mihomo 的 URI 转换按 ':' 拆 userinfo，密码含 ':' 会被丢掉，
 * 且强制 skip-cert-verify——YAML 两样都保真。
 *
 * <p>纪律：异常与 describe() 绝不含密码、UUID、query 或完整链接。
 * 已知核心行为：vless/vmess URI 的 allowInsecure 被 mihomo 转换丢弃
 * （自签证书节点需在订阅 YAML 里写 skip-cert-verify）。
 */
public final class ProxyLink {

    public static final String NODE_NAME = "NODE";

    private ProxyLink() {}

    // 解析结果
    public static final class Parsed {
        public final String scheme;
        public final String host;
        public final int port;
        public final boolean hasAuth;
        private final String descOverride;

        Parsed(String scheme, String host, int port, boolean hasAuth) {
            this(scheme, host, port, hasAuth, null);
        }

        Parsed(String scheme, String host, int port, boolean hasAuth, String descOverride) {
            this.scheme = scheme;
            this.host = host;
            this.port = port;
            this.hasAuth = hasAuth;
            this.descOverride = descOverride;
        }

        /** 脱敏描述：只有协议 + 主机 + 端口（订阅引用为节点名）。 */
        public String describe() {
            if (descOverride != null) return descOverride;
            String h = host;
            if (h != null && h.indexOf(':') >= 0 && !h.startsWith("[")) h = "[" + h + "]";
            return scheme + "://" + h + ":" + port;
        }
    }

    // 需要核心代理的协议（含订阅引用）
    public static boolean needsCore(String raw) {
        if (raw == null) return false;
        String s = raw.trim();
        if (s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("sub://")) return true;
        int idx = lower.indexOf("://");
        if (idx < 0) {
            // 无协议：仅当带 userinfo 才需要核心
            return hasUserinfo(s);
        }
        String scheme = lower.substring(0, idx);
        switch (scheme) {
            case "vless":
            case "vmess":
            case "ss":
            case "ssr":
            case "trojan":
            case "hysteria":
            case "hysteria2":
            case "hy2":
            case "tuic":
            case "anytls":
            case "https":
                return true;
            case "socks4":
                return false;
            case "http":
            case "socks5":
            case "socks":
                return hasUserinfo(s.substring(idx + 3));
            default:
                return false;
        }
    }

    // 脱敏描述
    public static String redacted(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "(direct)";
        try {
            return parse(raw).describe();
        } catch (IllegalArgumentException e) {
            return "(invalid)";
        }
    }

    // 解析并校验，异常信息不含凭据/链接/查询串
    public static Parsed parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("代理为空");
        String s = raw.trim();
        String lower = s.toLowerCase(Locale.ROOT);

        if (lower.startsWith("sub://")) {
            SubscriptionRef ref = SubscriptionRef.parse(s);
            if (ref == null) throw new IllegalArgumentException("订阅引用无效");
            return new Parsed("sub", "", 0, false, "订阅节点 · " + ref.nodeName);
        }

        int idx = lower.indexOf("://");
        String scheme;
        String rest;
        if (idx < 0) {
            scheme = "http";
            rest = s;
        } else {
            scheme = lower.substring(0, idx);
            rest = s.substring(idx + 3);
        }

        switch (scheme) {
            case "socks4":
                throw new IllegalArgumentException("内置核心不支持 SOCKS4");
            case "http":
            case "https":
            case "socks5":
            case "socks":
                return parseHttpLike(scheme, rest);
            case "vmess":
                return parseVmess(s);
            case "ssr":
                return parseSsr(s);
            case "ss":
                return parseSs(s);
            case "vless":
            case "trojan":
            case "hysteria":
            case "hysteria2":
            case "hy2":
            case "tuic":
            case "anytls":
                return parseStandard(scheme, s);
            default:
                throw new IllegalArgumentException("不支持的代理协议");
        }
    }

    // 生成 mihomo provider 文件内容（单链接）
    public static String mihomoProviderContent(String raw) {
        Parsed p = parse(raw);
        if ("sub".equals(p.scheme)) throw new IllegalArgumentException("订阅引用不走单链接规范化");
        String s = raw.trim();

        switch (p.scheme) {
            case "http":
            case "https":
            case "socks5":
            case "socks":
                return buildClashYaml(p, s);
            case "vmess":
                if (!stripFragment(s).contains("@")) return buildVmess(s);
                break; // AEAD URI 形式走下面的 fragment 改名
            case "ssr":
                return stripFragment(s) + "\n";
            case "ss": {
                String legacy = legacySsToSip002(s);
                if (legacy != null) return legacy;
                break;
            }
            default:
                break;
        }

        String body = stripFragment(s);
        if (containsWhitespace(body)) throw new IllegalArgumentException("代理链接含有空白字符");
        return body + "#" + NODE_NAME + "\n";
    }

    // UTF-8 百分号解码，'+' 保持原样
    static String pctDecode(String s) {
        if (s == null) return null;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(s.length());
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            byte b = bytes[i];
            if (b == '%' && i + 2 < bytes.length) {
                int hi = hexVal(bytes[i + 1]);
                int lo = hexVal(bytes[i + 2]);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out.write(b);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static int hexVal(byte b) {
        if (b >= '0' && b <= '9') return b - '0';
        if (b >= 'a' && b <= 'f') return b - 'a' + 10;
        if (b >= 'A' && b <= 'F') return b - 'A' + 10;
        return -1;
    }

    // ---- 内部实现 ----

    private static boolean hasUserinfo(String rest) {
        int end = rest.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = rest.indexOf(c);
            if (i >= 0) end = Math.min(end, i);
        }
        return rest.substring(0, end).lastIndexOf('@') > 0;
    }

    private static Parsed parseHttpLike(String scheme, String rest) {
        String normScheme = "socks".equals(scheme) ? "socks5" : scheme;
        rest = stripFragment(rest); // 备注常有中文/空格，会让 URI.create 直接抛
        URI uri;
        try {
            uri = URI.create(normScheme + "://" + rest);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("代理链接格式错误");
        }
        String host = cleanHost(uri.getHost());
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("代理缺少主机名");
        int port = uri.getPort();
        if (port < 0) {
            if ("https".equals(normScheme)) port = 443;
            else if ("http".equals(normScheme)) port = 80;
            else throw new IllegalArgumentException("代理缺少端口");
        }
        checkPort(port);
        boolean auth = uri.getUserInfo() != null;
        return new Parsed(normScheme, host, port, auth);
    }

    private static Parsed parseVmess(String s) {
        // Xray VMessAEAD 分享链接 vmess://uuid@host:port?...，mihomo 也认
        if (stripFragment(s).contains("@")) return parseStandard("vmess", s);
        String body = stripFragment(s);
        int idx = body.indexOf("://");
        String b64 = idx >= 0 ? body.substring(idx + 3) : body;
        String json = decodeBase64(b64);
        if (json == null) throw new IllegalArgumentException("VMess 链接无效");
        JSONObject obj;
        try {
            obj = new JSONObject(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("VMess 链接无效");
        }
        String add = obj.optString("add", "");
        if (add.isEmpty()) throw new IllegalArgumentException("VMess 缺少主机");
        String id = obj.optString("id", "");
        if (id.isEmpty()) throw new IllegalArgumentException("VMess 缺少 UUID");
        int port;
        Object portObj = obj.opt("port");
        if (portObj instanceof Number) port = ((Number) portObj).intValue();
        else {
            try {
                port = Integer.parseInt(String.valueOf(portObj).trim());
            } catch (Exception e) {
                throw new IllegalArgumentException("VMess 端口无效");
            }
        }
        checkPort(port);
        return new Parsed("vmess", cleanHost(add), port, true);
    }

    private static Parsed parseSsr(String s) {
        String body = stripFragment(s);
        int idx = body.indexOf("://");
        String b64 = idx >= 0 ? body.substring(idx + 3) : body;
        String decoded = decodeBase64(b64);
        if (decoded == null) throw new IllegalArgumentException("SSR 链接无效");
        int q = decoded.indexOf("/?");
        String head = q >= 0 ? decoded.substring(0, q) : decoded;
        String[] parts = head.split(":", -1);
        if (parts.length < 6) throw new IllegalArgumentException("SSR 链接无效");
        String host = cleanHost(parts[0]);
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("SSR 缺少主机");
        int port;
        try {
            port = Integer.parseInt(parts[1].trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("SSR 端口无效");
        }
        checkPort(port);
        return new Parsed("ssr", host, port, true);
    }

    private static Parsed parseSs(String s) {
        String body = stripFragment(s);
        int idx = body.indexOf("://");
        String rest = idx >= 0 ? body.substring(idx + 3) : body;
        int at = rest.indexOf('@');
        if (at < 0) {
            // 旧式整段 base64：method:pass@host:port
            int q = rest.indexOf('?');
            String b64 = q >= 0 ? rest.substring(0, q) : rest;
            String decoded = decodeBase64(b64);
            if (decoded == null) throw new IllegalArgumentException("SS 链接无效");
            int lastAt = decoded.lastIndexOf('@');
            if (lastAt < 0) throw new IllegalArgumentException("SS 链接无效");
            String hostPort = decoded.substring(lastAt + 1);
            int cut = hostPort.length();
            for (char c : new char[]{'/', '?'}) {
                int i = hostPort.indexOf(c);
                if (i >= 0) cut = Math.min(cut, i);
            }
            hostPort = hostPort.substring(0, cut);
            return parseHostPort("ss", hostPort, true);
        }
        URI uri;
        try {
            uri = URI.create("ss://" + encodeIllegal(rest));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("SS 链接格式错误");
        }
        String host = cleanHost(uri.getHost());
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("SS 缺少主机");
        int port = uri.getPort();
        checkPort(port);
        return new Parsed("ss", host, port, uri.getUserInfo() != null);
    }

    /**
     * ss 旧式整串 base64 -> SIP002。mihomo 转换器用 RawStdEncoding 解
     * 整串，带 padding/标准字母表的常见旧链接会被整条丢弃（真测 provider
     * 无节点），所以这里解开重拼；非旧式返回 null 走原样。
     */
    private static String legacySsToSip002(String raw) {
        String body = stripFragment(raw.trim());
        int idx = body.indexOf("://");
        String rest = idx >= 0 ? body.substring(idx + 3) : body;
        if (rest.contains("@")) return null;
        int q = rest.indexOf('?');
        String query = q >= 0 ? rest.substring(q) : "";
        String decoded = decodeBase64(q >= 0 ? rest.substring(0, q) : rest);
        if (decoded == null) throw new IllegalArgumentException("SS 链接无效");
        int lastAt = decoded.lastIndexOf('@');
        if (lastAt < 0) throw new IllegalArgumentException("SS 链接无效");
        String userinfo = Base64.getUrlEncoder().withoutPadding().encodeToString(
                decoded.substring(0, lastAt).getBytes(StandardCharsets.UTF_8));
        String hostPort = decoded.substring(lastAt + 1);
        int slash = hostPort.indexOf('/');
        if (slash >= 0) hostPort = hostPort.substring(0, slash);
        return "ss://" + userinfo + "@" + hostPort + query + "#" + NODE_NAME + "\n";
    }

    private static Parsed parseHostPort(String scheme, String hostPort, boolean auth) {
        String host;
        String portStr;
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            if (close < 0) throw new IllegalArgumentException("代理缺少主机名");
            host = hostPort.substring(1, close);
            int colon = hostPort.indexOf(':', close);
            if (colon < 0) throw new IllegalArgumentException("代理缺少端口");
            portStr = hostPort.substring(colon + 1);
        } else {
            int colon = hostPort.lastIndexOf(':');
            if (colon < 0) throw new IllegalArgumentException("代理缺少端口");
            host = hostPort.substring(0, colon);
            portStr = hostPort.substring(colon + 1);
        }
        if (host.isEmpty()) throw new IllegalArgumentException("代理缺少主机名");
        int port;
        try {
            port = Integer.parseInt(portStr.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("代理端口无效");
        }
        checkPort(port);
        return new Parsed(scheme, host, port, auth);
    }

    private static Parsed parseStandard(String scheme, String s) {
        String body = stripFragment(s);
        int idx = body.indexOf("://");
        String rest = idx >= 0 ? body.substring(idx + 3) : body;
        String encoded = encodeIllegal(rest);
        URI uri;
        try {
            uri = URI.create(scheme + "://" + encoded);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("代理链接格式错误");
        }
        String host = cleanHost(uri.getHost());
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("代理缺少主机名");
        int port = uri.getPort();
        if (port < 0) throw new IllegalArgumentException("代理缺少端口");
        checkPort(port);
        if ("vless".equals(scheme) && (uri.getUserInfo() == null || uri.getUserInfo().isEmpty())) {
            throw new IllegalArgumentException("VLESS 缺少 UUID");
        }
        return new Parsed(scheme, host, port, true);
    }

    private static String buildClashYaml(Parsed p, String raw) {
        String type = "socks5".equals(p.scheme) ? "socks5" : "http";
        StringBuilder sb = new StringBuilder();
        sb.append("proxies:\n");
        sb.append("  - name: ").append(NODE_NAME).append("\n");
        sb.append("    type: ").append(type).append("\n");
        sb.append("    server: ").append(MihomoConfig.yamlQuote(p.host)).append("\n");
        sb.append("    port: ").append(p.port).append("\n");

        String userinfo = extractUserinfo(raw);
        if (userinfo != null) {
            int colon = userinfo.indexOf(':');
            String user = colon >= 0 ? userinfo.substring(0, colon) : userinfo;
            String pass = colon >= 0 ? userinfo.substring(colon + 1) : "";
            sb.append("    username: ").append(MihomoConfig.yamlQuote(pctDecode(user))).append("\n");
            sb.append("    password: ").append(MihomoConfig.yamlQuote(pctDecode(pass))).append("\n");
        }
        if ("socks5".equals(p.scheme)) sb.append("    udp: true\n");
        if ("https".equals(p.scheme)) {
            sb.append("    tls: true\n");
            if (!isIpLiteral(p.host)) {
                sb.append("    sni: ").append(MihomoConfig.yamlQuote(p.host)).append("\n");
            }
        }
        return sb.toString();
    }

    private static String buildVmess(String raw) {
        String body = stripFragment(raw);
        int idx = body.indexOf("://");
        String b64 = idx >= 0 ? body.substring(idx + 3) : body;
        String json = decodeBase64(b64);
        if (json == null) throw new IllegalArgumentException("VMess 链接无效");
        JSONObject obj;
        try {
            obj = new JSONObject(json);
            obj.put("ps", NODE_NAME);
        } catch (Exception e) {
            throw new IllegalArgumentException("VMess 链接无效");
        }
        String out = Base64.getEncoder().encodeToString(obj.toString().getBytes(StandardCharsets.UTF_8));
        return "vmess://" + out + "\n";
    }

    private static String extractUserinfo(String raw) {
        String s = stripFragment(raw.trim());
        int idx = s.indexOf("://");
        String rest = idx >= 0 ? s.substring(idx + 3) : s;
        int end = rest.length();
        for (char c : new char[]{'/', '?'}) {
            int i = rest.indexOf(c);
            if (i >= 0) end = Math.min(end, i);
        }
        // 密码里未编码的 @ 以最后一个为准（与 URI 解析一致）
        int at = rest.substring(0, end).lastIndexOf('@');
        return at > 0 ? rest.substring(0, at) : null;
    }

    private static String stripFragment(String s) {
        int hash = s.indexOf('#');
        return hash >= 0 ? s.substring(0, hash) : s;
    }

    private static boolean containsWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c == 0x7f) return true;
        }
        return false;
    }

    // 对 URI 非法字符做百分号编码，保留原有 %XX
    private static String encodeIllegal(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 16);
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < bytes.length; i++) {
            int b = bytes[i] & 0xff;
            if (b <= 0x20 || b >= 0x7f || b == '"' || b == '<' || b == '>' || b == '\\'
                    || b == '^' || b == '`' || b == '{' || b == '|' || b == '}') {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit((b >> 4) & 0xf, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(b & 0xf, 16)));
            } else {
                sb.append((char) b);
            }
        }
        return sb.toString();
    }

    private static String decodeBase64(String s) {
        if (s == null) return null;
        String t = s.trim();
        int pad = t.length() % 4;
        if (pad == 2) t = t + "==";
        else if (pad == 3) t = t + "=";
        else if (pad == 1) return null;
        try {
            byte[] raw = Base64.getUrlDecoder().decode(t);
            return new String(raw, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            try {
                byte[] raw = Base64.getDecoder().decode(t);
                return new String(raw, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e2) {
                return null;
            }
        }
    }

    private static String cleanHost(String host) {
        if (host == null) return null;
        if (host.startsWith("[") && host.endsWith("]")) return host.substring(1, host.length() - 1);
        return host;
    }

    private static void checkPort(int port) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException("代理端口无效");
    }

    private static boolean isIpLiteral(String host) {
        if (host == null) return false;
        if (host.indexOf(':') >= 0) return true;
        String[] parts = host.split("\\.");
        if (parts.length != 4) return false;
        for (String p : parts) {
            try {
                int v = Integer.parseInt(p);
                if (v < 0 || v > 255) return false;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }
}
