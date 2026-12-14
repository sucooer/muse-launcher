package com.seekstars.muselauncher;

/**
 * 代理优先级纯决策（不依赖 Android、与核心实现无关）：
 * 本应用模式账号代理 &gt; 全局代理 &gt; 直连；VPN 模式保持全局。
 *
 * VPN 为何例外：核心是单实例单端口，GlobalProxyVpnService 的 hev
 * 把全手机流量转发到核心 SOCKS5 口。VPN 期间账号再起不同核心，
 * 全手机流量会悄悄改走账号节点，onResume/切号还会来回 flip-flop。
 * 所以 VPN 模式且全局链接非空时一律全局，账号代理忽略并在日志标明。
 *
 * 决策层没有「核心失败」输入：账号核心起不来也绝不回退全局/直连，
 * 调用方 fail-closed 到本机口。
 */
final class ProxySelection {

    static final class Decision {
        /** 实际该用的链接（已 trim）；direct 时为 ""。 */
        final String link;
        /** "account" / "global" / "direct" */
        final String source;
        /** VPN 模式下账号填了不同代理但被忽略，日志用。 */
        final boolean accountIgnoredForVpn;

        Decision(String link, String source, boolean accountIgnoredForVpn) {
            this.link = link == null ? "" : link;
            this.source = source;
            this.accountIgnoredForVpn = accountIgnoredForVpn;
        }
    }

    private ProxySelection() {
    }

    private static String trimToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    static Decision resolve(String accountProxy, String globalProxy, boolean vpnMode) {
        String a = trimToEmpty(accountProxy);
        String g = trimToEmpty(globalProxy);
        if (vpnMode && !g.isEmpty()) {
            return new Decision(g, "global", !a.isEmpty() && !a.equals(g));
        }
        // vpnMode 但全局空落回正常规则：无全局链接 VPN 跑不起来，且清空
        // 全局时 VPN 停止是异步的、running 标志可能滞后，不能挡账号代理
        if (!a.isEmpty()) return new Decision(a, "account", false);
        if (!g.isEmpty()) return new Decision(g, "global", false);
        return new Decision("", "direct", false);
    }

    /**
     * 是否走内置核心本机口：全局一律核心（无认证也一样，mixed 口与
     * VPN 行为一致）；账号看链接本身（无认证 http/socks 直连原样，
     * 认证/https/vless/vmess 走核心）；直连不用。
     */
    static boolean usesCore(Decision d, boolean linkNeedsCore) {
        if (d == null || "direct".equals(d.source)) return false;
        if ("global".equals(d.source)) return true;
        return linkNeedsCore;
    }
}
