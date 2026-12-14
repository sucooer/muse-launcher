package com.seekstars.muselauncher;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 账号备份导出 / 导入（纯 Java，可单元测试）。
 *
 * 导出内容只有账号列表：名称、代理（手动链接 + 订阅引用 + 当前来源）、
 * 顺序、标签、文字头像。订阅本身（URL 与节点缓存）从不导出，引用只有
 * 订阅 id 与节点名、不含其背后的任何凭据。
 * 不导出登录态、Cookie、WebView Profile 数据（那些留在本机），
 * 也不导出图片头像文件和桌面快捷方式令牌（令牌是本机防冒开用的，
 * 导入后需重新创建快捷方式）。
 */
public final class AccountBackup {

    private AccountBackup() {
    }

    /** 导出 JSON；序列化失败返回 null。默认不含代理凭据（见 exportJson 的重载）。 */
    public static String exportJson(List<Account> accounts) {
        return exportJson(accounts, false);
    }

    /**
     * 导出 JSON；序列化失败返回 null。
     *
     * @param includeCredentials false（默认）：代理地址去掉 user:pass@，只留
     *                           协议 + 主机 + 端口，恢复后需重新填账密；
     *                           true：显式勾选后才含凭据，调用方必须先警告用户。
     */
    public static String exportJson(List<Account> accounts, boolean includeCredentials) {
        if (accounts == null) return null;
        List<Account> copies = new ArrayList<>();
        for (Account src : accounts) {
            if (src == null) continue;
            Account a = new Account(src.id, src.name);
            a.avatar = src.avatar;
            a.hasImage = false; // 图片文件不导出，导入后用文字头像
            a.shortcutToken = null;
            // 手动链接按凭据开关脱敏；订阅引用不含凭据、两种模式都原样保留
            // （含凭据导出也不会带订阅 URL/缓存），当前来源一并保留，
            // 恢复后切来源不丢另一份。
            ProxySources v = src.proxySources();
            a.proxy = includeCredentials ? v.manual : stripProxyCredentials(v.manual);
            a.proxySubscription = v.subscription;
            a.proxySource = v.active;
            a.tags = src.tags != null ? new ArrayList<>(src.tags) : new ArrayList<>();
            copies.add(a);
        }
        return AccountJsonCodec.toJson(copies);
    }

    /**
     * 去掉代理地址里的凭据，只留协议 + 主机 + 端口。核心协议整条都算
     * 凭据（vmess/ssr 的 base64、ss 旧式整串 base64 没有 @，旧判定会把
     * 完整链接漏进默认备份），
     * 走 ProxyLink.redacted，解析不了就整条丢弃；其余去掉 user:pass@，
     * 并截掉 query/fragment（订阅 token 可能在里面）。
     */
    public static String stripProxyCredentials(String proxy) {
        if (proxy == null) return "";
        String s = proxy.trim();
        String lower = s.toLowerCase(java.util.Locale.ROOT);
        for (String scheme : new String[]{"vless", "vmess", "ss", "ssr", "trojan",
                "hysteria", "hysteria2", "hy2", "tuic", "anytls"}) {
            if (lower.startsWith(scheme + "://")) {
                String redacted = ProxyLink.redacted(s);
                return redacted.startsWith("(") ? "" : redacted;
            }
        }
        // sub:// 引用不含凭据，原样保留（订阅本身不进备份，导入后会提示重选）
        int scheme = s.indexOf("://");
        int authorityStart = scheme >= 0 ? scheme + 3 : 0;
        int authorityEnd = s.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = s.indexOf(c, authorityStart);
            if (i >= 0) authorityEnd = Math.min(authorityEnd, i);
        }
        int at = s.substring(0, authorityEnd).lastIndexOf('@');
        if (at >= authorityStart) {
            s = s.substring(0, authorityStart) + s.substring(at + 1);
        }
        int cut = s.length();
        int q = s.indexOf('?');
        if (q >= 0) cut = Math.min(cut, q);
        int hash = s.indexOf('#');
        if (hash >= 0) cut = Math.min(cut, hash);
        return s.substring(0, cut);
    }

    /**
     * 解析导入文件。
     *
     * @return 顶层不是合法 JSON 数组、或文件为空时返回 null（调用方按损坏文件处理）；
     *         合法数组返回账号列表（单条损坏的条目由编解码器跳过）。
     */
    public static List<Account> parseImport(String raw) {
        if (raw == null || raw.trim().isEmpty()) return null;
        return AccountJsonCodec.fromJsonOrNull(raw);
    }

    /** 导入前确认弹窗用的统计：总数 / 已存在（按 id 覆盖更新）/ 新增。 */
    public static final class ImportSummary {
        public final int total;
        public final int update;
        public final int add;

        public ImportSummary(int total, int update, int add) {
            this.total = total;
            this.update = update;
            this.add = add;
        }
    }

    /** 按 id 统计导入列表：id 已存在于现有账号中为更新，否则为新增；文件内重复的 id 只计一次。 */
    public static ImportSummary summarize(List<Account> existing, List<Account> imported) {
        Set<Long> existingIds = new HashSet<>();
        if (existing != null) {
            for (Account a : existing) {
                if (a != null && a.id > 0) existingIds.add(a.id);
            }
        }
        int update = 0;
        int add = 0;
        Set<Long> seen = new HashSet<>();
        if (imported != null) {
            for (Account src : imported) {
                if (src == null) continue;
                if (src.id > 0 && !seen.add(src.id)) continue; // 文件内重复 id 只计一次
                if (src.id > 0 && existingIds.contains(src.id)) {
                    update++;
                } else {
                    add++;
                }
            }
        }
        return new ImportSummary(update + add, update, add);
    }
}
