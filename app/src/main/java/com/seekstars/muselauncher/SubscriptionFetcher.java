package com.seekstars.muselauncher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

import javax.net.ssl.SSLException;

/**
 * 订阅内容拉取（阻塞调用，调用方必须放后台线程，绝不能在主线程跑）。
 *
 * <p>纪律：订阅 URL 常带 token、内容含节点凭据 —— 本类不打任何日志，
 * 异常消息只给固定分类（超时 / DNS / TLS / HTTP 状态码 / 过大），
 * 绝不带 URL、主机名或底层异常的 message（UnknownHostException 等的
 * message 里就有主机名）。UI 直接展示 {@link FetchException#getMessage()} 是安全的。
 *
 * <p>默认直连（{@link Proxy#NO_PROXY}，不吃系统 HTTP 代理设置）：订阅服务
 * 多数可直连，直连避免「节点已死 → 订阅也刷不了」的死循环，也不用把带
 * token 的 URL 交给节点运营方。确实需要代理才能打开的订阅，由集成层通过
 * {@link Options#proxy} 传入一个 {@link Proxy} —— 建议传内置核心的本地
 * 混合端口（127.0.0.1，无认证），不要试图把 vless 等原始链接塞进来。
 * 注意全手机 VPN 开着时，直连流量在网络层仍会进 VPN，NO_PROXY 管不到那层。
 *
 * <p>不用 AppUpdateHelper.openConnectionWithRedirects：它的 UA 是
 * MuseLauncher/...，多数面板按 UA 决定返回 Clash YAML 还是 base64，
 * 且它按代理字符串解析、无 NO_PROXY 路径。
 */
public final class SubscriptionFetcher {

    /**
     * 面板普遍按 UA 里的 clash/mihomo 字样返回 Clash YAML；返回 base64
     * 列表也能解析（见 SubscriptionParser），所以这里只需「像 Clash」。
     */
    // 与内置 mihomo v1.19.35 对齐；保留小写 clash 字样供面板按 UA 选 Clash YAML。
    // 注：同一 UA 曾 403 后又成功，说明 403 不由 UA 单独决定（面板/WAF/IP 状态也会变），
    // 这里只是不再报一个与内置核心不符的旧版本，不伪装浏览器。
    public static final String DEFAULT_USER_AGENT = "clash.meta/1.19.35";

    /** 带规则的 Clash YAML 可以到几 MB，16 MiB 足够且挡得住异常响应。 */
    public static final int DEFAULT_MAX_BYTES = 16 * 1024 * 1024;

    private static final int MAX_REDIRECTS = 5;

    /** 可调参数；字段直接改，null/非正数回退默认值。 */
    public static final class Options {
        /** null = 直连（默认）。要走代理传本地核心端口的 Proxy。 */
        public Proxy proxy;
        public int connectTimeoutMs = 10_000;
        public int readTimeoutMs = 20_000;
        public int maxBytes = DEFAULT_MAX_BYTES;
        public String userAgent = DEFAULT_USER_AGENT;

        public Options() {
        }

        public Options(Proxy proxy) {
            this.proxy = proxy;
        }
    }

    /** 已脱敏的拉取失败：message 可直接展示/落盘记录。 */
    public static final class FetchException extends Exception {
        FetchException(String safeMessage) {
            super(safeMessage);
        }
    }

    private SubscriptionFetcher() {
    }

    /** 直连拉取（阻塞，后台线程调用）。 */
    public static String fetch(String url) throws FetchException {
        return fetch(url, null);
    }

    /** 按 options 拉取（阻塞，后台线程调用）。只接受 http/https，重定向也只跟 http/https。 */
    public static String fetch(String url, Options options) throws FetchException {
        Options o = options == null ? new Options() : options;
        URL current = parseHttpUrl(url);
        for (int redirect = 0; redirect <= MAX_REDIRECTS; redirect++) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) current.openConnection(
                        o.proxy == null ? Proxy.NO_PROXY : o.proxy);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(o.connectTimeoutMs > 0 ? o.connectTimeoutMs : 10_000);
                conn.setReadTimeout(o.readTimeoutMs > 0 ? o.readTimeoutMs : 20_000);
                conn.setRequestProperty("User-Agent",
                        o.userAgent == null || o.userAgent.isEmpty()
                                ? DEFAULT_USER_AGENT : o.userAgent);
                conn.setRequestProperty("Accept", "*/*");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) {
                        throw new FetchException("订阅服务器重定向无效");
                    }
                    if (redirect == MAX_REDIRECTS) {
                        throw new FetchException("订阅服务器重定向次数过多");
                    }
                    URL next;
                    try {
                        next = new URL(current, loc.trim());
                    } catch (Exception e) {
                        throw new FetchException("订阅服务器重定向无效");
                    }
                    current = requireHttp(next);
                    continue;
                }
                if (code < 200 || code >= 300) {
                    throw new FetchException("订阅服务器返回 HTTP " + code);
                }
                int max = o.maxBytes > 0 ? o.maxBytes : DEFAULT_MAX_BYTES;
                return readBody(conn, max);
            } catch (FetchException e) {
                throw e;
            } catch (SocketTimeoutException e) {
                throw new FetchException("拉取订阅超时");
            } catch (UnknownHostException e) {
                throw new FetchException("订阅域名解析失败");
            } catch (SSLException e) {
                throw new FetchException("订阅 TLS 连接失败");
            } catch (IOException | RuntimeException e) {
                // 不带 e.getMessage()：里面可能有主机名/URL
                throw new FetchException("拉取订阅失败（网络错误）");
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new FetchException("订阅服务器重定向次数过多");
    }

    /**
     * 清洗粘贴进来的订阅地址：去掉全部空白（面板/聊天里复制长链接常被折行，
     * 中间混进换行或空格）与零宽字符。URL 本身不含裸空白（应已百分号编码），
     * 所以全删不会改变合法地址的含义；其余字符原样保留，不做任何解码。
     */
    public static String normalizeUrl(String url) {
        if (url == null) return "";
        StringBuilder out = new StringBuilder(url.length());
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (Character.isWhitespace(c) || c == '\u00A0' || c == '\u200B'
                    || c == '\u200C' || c == '\u200D' || c == '\uFEFF') {
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    /** URL 是否为可拉取的 http/https（保存订阅前校验用，不发网络请求）。 */
    public static boolean isHttpUrl(String url) {
        try {
            parseHttpUrl(url);
            return true;
        } catch (FetchException e) {
            return false;
        }
    }

    private static URL parseHttpUrl(String url) throws FetchException {
        String cleaned = normalizeUrl(url);
        if (cleaned.isEmpty()) {
            throw new FetchException("订阅地址为空");
        }
        URL u;
        try {
            u = new URL(cleaned);
        } catch (Exception e) {
            throw new FetchException("订阅地址无效");
        }
        return requireHttp(u);
    }

    private static URL requireHttp(URL u) throws FetchException {
        String scheme = u.getProtocol() == null ? "" : u.getProtocol().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new FetchException("订阅地址只支持 http/https");
        }
        if (u.getHost() == null || u.getHost().isEmpty()) {
            throw new FetchException("订阅地址无效");
        }
        return u;
    }

    private static String readBody(HttpURLConnection conn, int maxBytes)
            throws IOException, FetchException {
        InputStream in = conn.getInputStream();
        String enc = conn.getContentEncoding();
        if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
            in = new GZIPInputStream(in);
        }
        try (InputStream body = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = body.read(buf)) != -1) {
                if (out.size() + n > maxBytes) {
                    throw new FetchException("订阅内容过大");
                }
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
