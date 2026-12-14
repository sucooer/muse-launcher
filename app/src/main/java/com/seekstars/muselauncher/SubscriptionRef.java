package com.seekstars.muselauncher;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 订阅节点引用：存进现有 proxy 字符串字段的 {@code sub://<订阅id>/<编码后节点名>}。
 *
 * <p>为什么用引用字符串而不是给账号/全局代理加独立字段，见
 * {@link SubscriptionStore} 类注释。要点：引用不含凭据，节点名里的
 * {@code @ / # ? %} 等全部百分号编码，所以现有按 {@code @} 判凭据的
 * 加密（ProxyCrypto.hasCredentials）和备份剥凭据
 * （AccountBackup.stripProxyCredentials）都不会误伤它，覆盖安装零迁移。
 *
 * <p>集成层判定顺序：先 {@link #isSubscriptionRef}（畸形 sub:// 也算，
 * 绝不能落到 ProxyLink 当普通链接解析），再 {@link #parse}；
 * {@link #needsCore} 供 ProxyLink.needsCore 的集成点或调用方合并判定。
 */
public final class SubscriptionRef {

    private static final String PREFIX = "sub://";
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    public final long subscriptionId;
    public final String nodeName;

    private SubscriptionRef(long subscriptionId, String nodeName) {
        this.subscriptionId = subscriptionId;
        this.nodeName = nodeName;
    }

    /** 编码引用；id 非正或节点名为空返回 null。节点名原样保留（含首尾空格）。 */
    public static String encode(long subscriptionId, String nodeName) {
        if (subscriptionId <= 0 || nodeName == null || nodeName.isEmpty()) return null;
        return PREFIX + subscriptionId + "/" + pctEncode(nodeName);
    }

    /** 是否是订阅引用（只看前缀，畸形也算，免得落到普通链接解析）。 */
    public static boolean isSubscriptionRef(String raw) {
        return raw != null
                && raw.trim().toLowerCase(Locale.ROOT).startsWith(PREFIX);
    }

    /** 订阅节点一律走内置核心；畸形引用也返回 true，让核心路径报明确错误。 */
    public static boolean needsCore(String raw) {
        return isSubscriptionRef(raw);
    }

    /** 解析引用；格式不对（id 非数字/非正、缺节点名、裸分隔符、坏转义）返回 null。 */
    public static SubscriptionRef parse(String raw) {
        if (!isSubscriptionRef(raw)) return null;
        String rest = raw.trim().substring(PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0) return null;
        String idPart = rest.substring(0, slash);
        String namePart = rest.substring(slash + 1);
        if (namePart.isEmpty()) return null;
        for (int i = 0; i < idPart.length(); i++) {
            if (!Character.isDigit(idPart.charAt(i))) return null;
        }
        for (int i = 0; i < namePart.length(); i++) {
            char c = namePart.charAt(i);
            if (c == '/' || c == '?' || c == '#' || c == '@'
                    || Character.isWhitespace(c)) {
                return null;
            }
        }
        long id;
        try {
            id = Long.parseLong(idPart);
        } catch (NumberFormatException e) {
            return null;
        }
        if (id <= 0) return null;
        String name = pctDecode(namePart);
        if (name == null || name.isEmpty()) return null;
        return new SubscriptionRef(id, name);
    }

    public String toProxyString() {
        return encode(subscriptionId, nodeName);
    }

    // ---------- 百分号编解码（+ 是字面加号，不是空格） ----------

    static String pctEncode(String s) {
        StringBuilder out = new StringBuilder();
        for (byte b : s.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            boolean unreserved = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '_' || c == '.' || c == '~';
            if (unreserved) {
                out.append((char) c);
            } else {
                out.append('%').append(HEX[c >> 4]).append(HEX[c & 0xF]);
            }
        }
        return out.toString();
    }

    /** 严格解码：坏转义或坏 UTF-8 返回 null。 */
    static String pctDecode(String s) {
        return decode(s, true);
    }

    /** 宽容解码（订阅链接的 fragment 等外来数据）：坏转义原样保留。 */
    static String pctDecodeLenient(String s) {
        return s == null ? null : decode(s, false);
    }

    private static String decode(String s, boolean strict) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '%') {
                int hi = i + 1 < s.length() ? Character.digit(s.charAt(i + 1), 16) : -1;
                int lo = i + 2 < s.length() ? Character.digit(s.charAt(i + 2), 16) : -1;
                if (hi < 0 || lo < 0) {
                    if (strict) return null;
                    bytes.write('%');
                    i++;
                    continue;
                }
                bytes.write((hi << 4) | lo);
                i += 3;
            } else {
                int cp = s.codePointAt(i);
                byte[] b = new String(Character.toChars(cp))
                        .getBytes(StandardCharsets.UTF_8);
                bytes.write(b, 0, b.length);
                i += Character.charCount(cp);
            }
        }
        if (!strict) return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray())).toString();
        } catch (Exception e) {
            return null;
        }
    }
}
