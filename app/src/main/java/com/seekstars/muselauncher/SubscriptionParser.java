package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 订阅内容 → 节点名列表（纯 Java，可单元测试）。不是完整 Clash 解析器：
 * YAML 只抽 {@code proxies:} 里每项的 {@code name}（配置本体留给 mihomo
 * 自己读缓存文件），所以不引 YAML 库；另一种常见格式是 base64/明文的
 * URI 列表（一行一条链接），节点名取 fragment/remarks 等，链接原样保留。
 *
 * <p>容错原则：单条坏数据只跳过该条；有 {@code proxies:} 键就按 YAML 判，
 * 抽不到节点也返回空的 YAML 结果（不拿里面的 URL 猜节点）；只有
 * proxy-providers、没有 proxies 的订阅不支持（节点在远端另一份文件里），
 * 返回 UNKNOWN/空，集成层应提示用户换完整订阅。
 *
 * <p>纪律：内容含节点凭据，本类不打日志、不把内容放进异常。
 */
public final class SubscriptionParser {

    public enum Format { YAML, URI_LIST, UNKNOWN }

    public static final class Node {
        public final String name;
        /** URI_LIST 时的原始链接；YAML 时为 null（节点定义在缓存文件里）。 */
        public final String link;

        Node(String name, String link) {
            this.name = name;
            this.link = link;
        }
    }

    public static final class Result {
        public final Format format;
        public final List<Node> nodes;

        Result(Format format, List<Node> nodes) {
            this.format = format;
            this.nodes = nodes;
        }

        public List<String> nodeNames() {
            List<String> out = new ArrayList<>();
            for (Node n : nodes) out.add(n.name);
            return out;
        }

        public Node find(String name) {
            if (name == null) return null;
            for (Node n : nodes) {
                if (name.equals(n.name)) return n;
            }
            return null;
        }
    }

    private static final Pattern LINK =
            Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*)://\\S+$");

    private SubscriptionParser() {
    }

    public static Result parse(String content) {
        return parse(content, true);
    }

    private static Result parse(String content, boolean tryBase64) {
        if (content == null) return new Result(Format.UNKNOWN, new ArrayList<>());
        String text = content.startsWith("\uFEFF") ? content.substring(1) : content;
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        if (text.trim().isEmpty()) return new Result(Format.UNKNOWN, new ArrayList<>());
        List<String> lines = new ArrayList<>();
        for (String l : text.split("\n", -1)) lines.add(expandLeadingTabs(l));

        int proxiesLine = findProxiesLine(lines);
        if (proxiesLine >= 0) {
            return new Result(Format.YAML, yamlNodes(lines, proxiesLine));
        }
        List<Node> links = uriNodes(lines);
        if (!links.isEmpty()) return new Result(Format.URI_LIST, links);
        if (tryBase64) {
            String decoded = decodeBase64Text(text.replaceAll("\\s", ""));
            if (decoded != null && !decoded.equals(text)) return parse(decoded, false);
        }
        return new Result(Format.UNKNOWN, new ArrayList<>());
    }

    /** 旧列表里有、新列表里没了的节点名（旧顺序、去重、null 安全）。 */
    public static List<String> disappeared(List<String> before, List<String> after) {
        List<String> out = new ArrayList<>();
        if (before == null) return out;
        Set<String> now = new HashSet<>();
        if (after != null) now.addAll(after);
        for (String n : before) {
            if (n != null && !now.contains(n) && !out.contains(n)) out.add(n);
        }
        return out;
    }

    // ---------- YAML：只抽 proxies 的 name ----------

    private static int findProxiesLine(List<String> lines) {
        int best = -1;
        int bestIndent = Integer.MAX_VALUE;
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.isEmpty() || t.startsWith("#") || t.equals("---")) continue;
            if (keyRest(t, "proxies") == null) continue;
            int indent = indentOf(lines.get(i));
            if (indent < bestIndent) {
                best = i;
                bestIndent = indent;
                if (indent == 0) break;
            }
        }
        return best;
    }

    private static List<Node> yamlNodes(List<String> lines, int at) {
        String rest = keyRest(lines.get(at).trim(), "proxies");
        String value = rest == null ? "" : rest.trim();
        List<String> names = new ArrayList<>();
        if (value.startsWith("[")) {
            StringBuilder flow = new StringBuilder(value);
            for (int i = at + 1; i < lines.size(); i++) {
                flow.append('\n').append(lines.get(i));
            }
            names.addAll(flowListNames(flow.toString()));
        } else if (value.isEmpty() || value.startsWith("#")) {
            names.addAll(blockNames(lines, at));
        }
        // proxies: null / ~ / 其他标量：无节点
        List<Node> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String n : names) {
            // YAML 节点名必须与 mihomo 看到的一致，重名只能保留第一条，不能改名
            if (n != null && !n.isEmpty() && seen.add(n)) out.add(new Node(n, null));
        }
        return out;
    }

    private static List<String> blockNames(List<String> lines, int at) {
        int proxiesIndent = indentOf(lines.get(at));
        int dashIndent = -1;
        List<List<String>> items = new ArrayList<>();
        List<String> current = null;
        for (int i = at + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            int indent = indentOf(line);
            boolean dash = t.equals("-") || t.startsWith("- ");
            if (dashIndent < 0) {
                if (indent < proxiesIndent || (indent == proxiesIndent && !dash)) break;
                if (!dash) continue; // 列表前的杂行
                dashIndent = indent;
            } else if (indent < dashIndent
                    || (indent <= proxiesIndent && !(indent == dashIndent && dash))) {
                break; // proxy-groups 等下一个段，里面的 name 不是节点
            }
            if (indent == dashIndent && dash) {
                current = new ArrayList<>();
                items.add(current);
            }
            if (current != null) current.add(line);
        }
        List<String> names = new ArrayList<>();
        for (List<String> item : items) {
            String n = blockItemName(item);
            if (n != null) names.add(n);
        }
        return names;
    }

    private static String blockItemName(List<String> item) {
        String first = item.get(0);
        int pos = indentOf(first) + 1; // 跳过 '-'
        while (pos < first.length() && first.charAt(pos) == ' ') pos++;
        String content = pos < first.length() ? first.substring(pos) : "";
        if (content.startsWith("{")) {
            StringBuilder flow = new StringBuilder(content);
            for (int i = 1; i < item.size(); i++) flow.append('\n').append(item.get(i));
            return flowMapName(flow.toString());
        }
        int keyColumn = !content.isEmpty() ? pos
                : item.size() > 1 ? indentOf(item.get(1)) : pos;
        List<String> candidates = new ArrayList<>();
        if (!content.isEmpty()) candidates.add(content);
        for (int i = 1; i < item.size(); i++) {
            // 只认本项键列的 name，ws-opts/headers 等嵌套 map 的 name 不算
            if (indentOf(item.get(i)) == keyColumn) candidates.add(item.get(i).trim());
        }
        for (String c : candidates) {
            String rest = keyRest(c, "name");
            if (rest == null) continue;
            String name = blockScalar(rest);
            if (name != null && !name.isEmpty()) return name;
        }
        return null;
    }

    /** 行是 {@code wanted: ...}（键可带引号）时返回冒号后部分，否则 null。 */
    private static String keyRest(String content, String wanted) {
        if (content == null || content.isEmpty()) return null;
        int[] pos = {0};
        String key;
        char c = content.charAt(0);
        if (c == '"' || c == '\'') {
            key = parseQuoted(content, pos);
        } else {
            if (!content.startsWith(wanted)) return null;
            key = wanted;
            pos[0] = wanted.length();
            if (pos[0] < content.length()) {
                char next = content.charAt(pos[0]);
                if (next != ':' && next != ' ' && next != '\t') return null;
            }
        }
        if (!wanted.equals(key)) return null;
        while (pos[0] < content.length() && content.charAt(pos[0]) == ' ') pos[0]++;
        if (pos[0] >= content.length() || content.charAt(pos[0]) != ':') return null;
        return content.substring(pos[0] + 1);
    }

    private static String blockScalar(String rest) {
        String s = rest.trim();
        // 锚点/标签前缀（name: &a 香港）跳过第一个词
        while ((s.startsWith("&") || s.startsWith("!")) && s.contains(" ")) {
            s = s.substring(s.indexOf(' ') + 1).trim();
        }
        if (s.isEmpty()) return null;
        if (s.charAt(0) == '"' || s.charAt(0) == '\'') {
            return parseQuoted(s, new int[]{0});
        }
        int comment = s.indexOf(" #");
        if (comment >= 0) s = s.substring(0, comment).trim();
        if (s.isEmpty() || s.equals("~") || s.equals("null")
                || s.equals(">") || s.equals("|")) {
            return null;
        }
        return s;
    }

    // ---------- YAML flow 风格 ----------

    private static List<String> flowListNames(String text) {
        List<String> names = new ArrayList<>();
        int[] pos = {0};
        skipWs(text, pos);
        if (pos[0] >= text.length() || text.charAt(pos[0]) != '[') return names;
        pos[0]++;
        while (pos[0] < text.length()) {
            skipWsAndCommas(text, pos);
            if (pos[0] >= text.length() || text.charAt(pos[0]) == ']') break;
            if (text.charAt(pos[0]) == '{') {
                int start = pos[0];
                skipBalanced(text, pos);
                String n = flowMapName(text.substring(start, pos[0]));
                if (n != null) names.add(n);
            } else {
                pos[0]++; // 杂质字符，跳过防死循环
            }
        }
        return names;
    }

    /** {@code {name: "HK, 01", type: ss, ws-opts: {...}}} 里顶层的 name。 */
    private static String flowMapName(String text) {
        int[] pos = {0};
        skipWs(text, pos);
        if (pos[0] >= text.length() || text.charAt(pos[0]) != '{') return null;
        pos[0]++;
        while (pos[0] < text.length()) {
            skipWsAndCommas(text, pos);
            if (pos[0] >= text.length() || text.charAt(pos[0]) == '}') return null;
            String key;
            char c = text.charAt(pos[0]);
            if (c == '"' || c == '\'') {
                key = parseQuoted(text, pos);
            } else {
                int start = pos[0];
                while (pos[0] < text.length() && ":,}".indexOf(text.charAt(pos[0])) < 0) {
                    pos[0]++;
                }
                key = text.substring(start, pos[0]).trim();
            }
            skipWs(text, pos);
            if (pos[0] >= text.length() || text.charAt(pos[0]) != ':') {
                if (pos[0] < text.length() && text.charAt(pos[0]) != '}') pos[0]++;
                continue;
            }
            pos[0]++;
            skipWs(text, pos);
            String value = null;
            if (pos[0] < text.length()) {
                char v = text.charAt(pos[0]);
                if (v == '"' || v == '\'') {
                    value = parseQuoted(text, pos);
                } else if (v == '{' || v == '[') {
                    skipBalanced(text, pos);
                } else {
                    int start = pos[0];
                    while (pos[0] < text.length() && ",}".indexOf(text.charAt(pos[0])) < 0) {
                        pos[0]++;
                    }
                    value = blockScalar(text.substring(start, pos[0]));
                }
            }
            if ("name".equals(key) && value != null && !value.isEmpty()) return value;
        }
        return null;
    }

    private static void skipBalanced(String s, int[] pos) {
        StringBuilder stack = new StringBuilder();
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (c == '"' || c == '\'') {
                parseQuoted(s, pos);
                continue;
            }
            pos[0]++;
            if (c == '{' || c == '[') {
                stack.append(c);
            } else if (c == '}' || c == ']') {
                if (stack.length() > 0) stack.deleteCharAt(stack.length() - 1);
                if (stack.length() == 0) return;
            }
        }
    }

    private static void skipWs(String s, int[] pos) {
        while (pos[0] < s.length() && Character.isWhitespace(s.charAt(pos[0]))) pos[0]++;
    }

    private static void skipWsAndCommas(String s, int[] pos) {
        while (pos[0] < s.length()
                && (Character.isWhitespace(s.charAt(pos[0])) || s.charAt(pos[0]) == ',')) {
            pos[0]++;
        }
    }

    /** 解析引号标量并推进 pos 过闭引号；未闭合就取到结尾。 */
    private static String parseQuoted(String s, int[] pos) {
        char quote = s.charAt(pos[0]);
        pos[0]++;
        StringBuilder out = new StringBuilder();
        while (pos[0] < s.length()) {
            char c = s.charAt(pos[0]);
            if (quote == '\'') {
                if (c == '\'') {
                    if (pos[0] + 1 < s.length() && s.charAt(pos[0] + 1) == '\'') {
                        out.append('\'');
                        pos[0] += 2;
                        continue;
                    }
                    pos[0]++;
                    return out.toString();
                }
                out.append(c);
                pos[0]++;
            } else if (c == '"') {
                pos[0]++;
                return out.toString();
            } else if (c == '\\' && pos[0] + 1 < s.length()) {
                pos[0]++;
                char e = s.charAt(pos[0]);
                pos[0]++;
                switch (e) {
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case 'r': out.append('\r'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case '0': out.append('\0'); break;
                    case 'x': appendHex(s, pos, 2, out); break;
                    case 'u': appendHex(s, pos, 4, out); break;
                    case 'U': appendHex(s, pos, 8, out); break;
                    default: out.append(e); break; // \" \\ \/ 等
                }
            } else {
                out.append(c);
                pos[0]++;
            }
        }
        return out.toString();
    }

    private static void appendHex(String s, int[] pos, int digits, StringBuilder out) {
        if (pos[0] + digits > s.length()) return;
        try {
            int cp = Integer.parseInt(s.substring(pos[0], pos[0] + digits), 16);
            out.append(Character.toChars(cp));
            pos[0] += digits;
        } catch (Exception ignored) {
            // 坏转义：丢掉这一段，不让整条节点消失
        }
    }

    private static int indentOf(String line) {
        int i = 0;
        while (i < line.length() && line.charAt(i) == ' ') i++;
        return i;
    }

    private static String expandLeadingTabs(String line) {
        int i = 0;
        StringBuilder head = new StringBuilder();
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            head.append(line.charAt(i) == '\t' ? "  " : " ");
            i++;
        }
        return head + line.substring(i);
    }

    // ---------- URI 列表 ----------

    private static List<Node> uriNodes(List<String> lines) {
        List<Node> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        int index = 0;
        for (String line : lines) {
            String link = line.trim();
            java.util.regex.Matcher m = LINK.matcher(link);
            if (!m.matches()) continue;
            String scheme = m.group(1).toLowerCase(Locale.ROOT);
            if (scheme.equals("sub")) continue;
            index++;
            String name = linkName(scheme, link);
            if (name == null || name.trim().isEmpty()) {
                name = scheme.toUpperCase(Locale.ROOT) + "-" + index;
            }
            // 链接列表重名可以改名消歧（引用按名找链接），与 YAML 不同
            String unique = name;
            for (int k = 2; used.contains(unique); k++) unique = name + " (" + k + ")";
            used.add(unique);
            out.add(new Node(unique, link));
        }
        return out;
    }

    private static String linkName(String scheme, String link) {
        String rest = link.substring(scheme.length() + 3);
        if (scheme.equals("vmess") && !rest.contains("@")) {
            String ps = vmessPs(rest);
            if (ps != null && !ps.trim().isEmpty()) return ps;
        }
        if (scheme.equals("ssr")) {
            String remarks = ssrRemarks(rest);
            if (remarks != null && !remarks.trim().isEmpty()) return remarks;
        }
        int hash = link.indexOf('#');
        if (hash >= 0 && hash + 1 < link.length()) {
            String frag = SubscriptionRef.pctDecodeLenient(link.substring(hash + 1));
            if (frag != null && !frag.trim().isEmpty()) return frag;
        }
        String noFrag = hash >= 0 ? link.substring(0, hash) : link;
        int q = noFrag.indexOf('?');
        if (q >= 0) {
            for (String key : new String[]{"remarks", "remark", "name", "ps"}) {
                String v = queryParam(noFrag.substring(q + 1), key);
                if (v != null && !v.trim().isEmpty()) {
                    return SubscriptionRef.pctDecodeLenient(v);
                }
            }
        }
        return null;
    }

    private static String vmessPs(String rest) {
        String b64 = rest;
        int cut = b64.length();
        for (char c : new char[]{'#', '?'}) {
            int i = b64.indexOf(c);
            if (i >= 0) cut = Math.min(cut, i);
        }
        String json = decodeBase64Text(b64.substring(0, cut));
        if (json == null) return null;
        try {
            return new JSONObject(json).optString("ps", null);
        } catch (Exception e) {
            return null;
        }
    }

    private static String ssrRemarks(String rest) {
        int hash = rest.indexOf('#');
        String decoded = decodeBase64Text(hash >= 0 ? rest.substring(0, hash) : rest);
        if (decoded == null) return null;
        int q = decoded.indexOf("/?");
        if (q < 0) return null;
        String remarks = queryParam(decoded.substring(q + 2), "remarks");
        return remarks == null ? null : decodeBase64Text(remarks);
    }

    private static String queryParam(String query, String wanted) {
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            if (pair.substring(0, eq).equalsIgnoreCase(wanted)) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }

    /** 标准/url-safe、缺 padding 都收；不是 base64 返回 null。 */
    static String decodeBase64Text(String s) {
        if (s == null || s.length() < 4) return null;
        String b64 = s.replace('-', '+').replace('_', '/');
        for (int i = 0; i < b64.length(); i++) {
            char c = b64.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '+' || c == '/' || c == '=';
            if (!ok) return null;
        }
        int rem = b64.length() % 4;
        if (rem == 1) return null;
        if (rem > 0) b64 = b64 + "====".substring(0, 4 - rem);
        try {
            return new String(Base64.getDecoder().decode(b64), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
