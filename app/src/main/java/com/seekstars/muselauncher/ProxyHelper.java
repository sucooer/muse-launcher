package com.seekstars.muselauncher;

import android.content.Context;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.util.concurrent.Executor;

/**
 * 按账号应用/清除 WebView 代理。
 * ProxyController 是 App 级全局开关，本应用同一时刻只有一个账号在前台，切换时应用对应代理即可。
 * proxy 为空表示清除覆盖，走系统网络。
 *
 * 优先级（ProxySelection 统一决策，apply/原生/autostart 共用）：
 * 本应用模式账号代理 > 全局代理 > 直连，账号核心失败绝不回退全局/直连；
 * VPN 模式单核心单端口，保持全局，账号代理忽略并记日志。
 *
 * 隔离纪律：
 * 1. 任何账号的 WebView 被激活 / 加载前，优先通过 applyForAccount() 按该账号重设代理；
 * 2. 每次应用代理记录脱敏日志（账号 id + 协议/主机/端口，绝不含账密）。
 */
public class ProxyHelper {

    private static ProxyController controller;
    private static final Executor EXEC = Runnable::run;
    /** 记录最近一次已下发给 ProxyController 的归一化值，避免 onResume 重复重置网络栈 */
    private static String lastApplied;
    /** 最近一次应用代理的账号 id（-1 表示未指定账号的通用调用） */
    private static long lastAppliedAccountId = -1;

    private static AccountsStore store;
    private static boolean loggedUnsupported;

    private ProxyHelper() {
    }

    /** 启动时注入：核心需要 Context，全局代理从 store 读。 */
    public static void init(Context ctx, AccountsStore accountsStore) {
        ProxyCore.init(ctx);
        store = accountsStore;
    }

    public static String globalProxy() {
        return store == null ? "" : store.getGlobalProxy();
    }

    /**
     * 把一条代理链接变成 WebView 能用的地址：无认证 http/socks 直连原样；
     * 认证/https/vless/vmess 先桥接到内置核心，返回本机 mixed 口。
     * 核心起不来也返回本机口（fail-closed，不悄悄直连泄漏）。
     */
    static String bridge(String proxy) {
        // UI 路径：异步启动核心、立即返回本机口，绝不在主线程等核心
        // （旧代码同步 ensure 最长阻塞主线程 4 秒）。失败进 AppLog/lastError。
        String t = proxy == null ? "" : proxy.trim();
        if (t.isEmpty()) return "";
        if (!ProxyLink.needsCore(t)) return normalize(t);
        ProxyCore.ensureAsync(t);
        return ProxyCore.LOCAL_PROXY;
    }

    /**
     * 当前决策：账号优先/VPN 模式全局，见 ProxySelection。
     * VPN 已选但未授权/未运行也按 VPN 模式：单核心单端口，先起账号核心
     * 再起 VPN（或 onResume 重新 apply）会 flip-flop 打架；未授权时
     * 本应用内走全局核心仍 fail-closed，权限被拒时 MainActivity 会清
     * VPN 标志回到账号优先。VPN 运行中即使用户改了范围标志也保持全局，
     * 直到 VPN 真停。
     */
    private static ProxySelection.Decision resolveCurrent(String accountProxy) {
        // STARTING 也算 VPN 模式：scope 只在 TUN+hev 真起来后才落盘，
        // 启动窗口里 apply 不能把单核心翻回账号链接
        boolean vpnMode = (store != null && store.isGlobalProxyVpn())
                || GlobalProxyVpnService.isRunningOrStarting();
        return ProxySelection.resolve(accountProxy, globalProxy(), vpnMode);
    }

    /** 实际该起的链接（账号优先/VPN 模式全局/都空返回 ""），autostart 用。 */
    public static String effectiveProxyLink(String accountProxy) {
        return resolveCurrent(accountProxy).link;
    }

    /** 实际来源："account" / "global" / "direct"。 */
    public static String effectiveProxySource(String accountProxy) {
        return resolveCurrent(accountProxy).source;
    }

    /**
     * 原生网络（下载/更新/插件）该用的代理：与 apply 同一决策（账号优先，
     * VPN 模式全局）。用核心时后台线程阻塞等核心起来（15 秒超时），
     * 主线程只异步启动、立即返回；核心失败一律本机口，不回退全局/直连。
     */
    public static String effectiveNativeProxy(String accountProxy) {
        ProxySelection.Decision d = resolveCurrent(accountProxy);
        if ("direct".equals(d.source)) return "";
        if (!ProxySelection.usesCore(d, ProxyLink.needsCore(d.link))) {
            return normalize(d.link);
        }
        if (d.accountIgnoredForVpn) {
            // 上层有 60 秒缓存，频率可控；保留便于排查账号代理为何没生效
            AppLog.log("Proxy", "native source=global vpn-mode account proxy ignored="
                    + sanitizeForLog(accountProxy));
        }
        if (ProxyCore.isMainThread()) {
            ProxyCore.ensureAsync(d.link);
        } else {
            String err = ProxyCore.ensure(d.link);
            if (err != null) {
                AppLog.log("Proxy", "core ensure failed source=" + d.source + ": " + err);
            }
        }
        return ProxyCore.LOCAL_PROXY;
    }

    private static boolean supportedOrLog() {
        if (supported()) return true;
        if (!loggedUnsupported) {
            loggedUnsupported = true;
            AppLog.log("Proxy", "WebView PROXY_OVERRIDE not supported, proxy not applied");
        }
        return false;
    }

    public static boolean supported() {
        return WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE);
    }

    public static void apply(String proxy) {
        applyForAccount(-1L, proxy);
    }

    /**
     * 按账号应用代理：先设代理，再由调用方加载/激活该账号的 WebView。
     * 记一条脱敏日志（账号 id + 协议/主机/端口，绝不含账密）。
     */
    public static void applyForAccount(long accountId, String proxy) {
        if (!supportedOrLog()) return;
        // 优先级：账号 > 全局 > 直连；VPN 模式保持全局（ProxySelection）
        ProxySelection.Decision d = resolveCurrent(proxy);
        String target;
        if ("direct".equals(d.source)) {
            target = "";
        } else if (ProxySelection.usesCore(d, ProxyLink.needsCore(d.link))) {
            // 先触发核心再 dedup：不同核心链接的 target 都是本机口，
            // 顺序反了切账号/改链接时 ensureAsync 会被 dedup 吞掉
            ProxyCore.ensureAsync(d.link);
            target = ProxyCore.LOCAL_PROXY;
        } else {
            target = normalize(d.link);
        }
        // 同一代理目标切账号不重复下发：setProxyOverride 会重置网络栈，
        // 8 个账号共用同一代理时每次切号都重设是切号慢的主因之一。
        if (target.equals(lastApplied)) { lastAppliedAccountId = accountId; return; }
        try {
            if (controller == null) controller = ProxyController.getInstance();
            if (target.isEmpty()) {
                controller.clearProxyOverride(EXEC, () -> {
                });
                lastApplied = "";
            } else {
                ProxyConfig config = proxyConfig(target);
                controller.setProxyOverride(config, EXEC, () -> {
                });
                lastApplied = target;
            }
            lastAppliedAccountId = accountId;
            AppLog.log("Proxy", "apply id=" + accountId
                    + " source=" + d.source
                    + " upstream=" + sanitizeForLog(d.link)
                    + " target=" + sanitizeForLog(target)
                    + " coreRunning=" + ProxyCore.isRunning()
                    + (d.accountIgnoredForVpn
                            ? " vpn-mode account proxy ignored=" + sanitizeForLog(proxy)
                            : ""));
        } catch (Exception e) {
            AppLog.log("Proxy", "apply failed id=" + accountId + " "
                    + e.getClass().getSimpleName());
        }
    }

    /** 测活等场景临时应用指定代理，绕过全局代理。 */
    public static void applyExplicit(String proxy) {
        if (!supportedOrLog()) return;
        String target = bridge(proxy);
        try {
            if (controller == null) controller = ProxyController.getInstance();
            if (target.isEmpty()) {
                controller.clearProxyOverride(EXEC, () -> {
                });
            } else {
                controller.setProxyOverride(proxyConfig(target), EXEC, () -> {
                });
            }
            lastApplied = null; // 下次按账号应用时强制重设
            lastAppliedAccountId = -1;
            AppLog.log("Proxy", "apply explicit upstream="
                    + sanitizeForLog(proxy) + " target=" + sanitizeForLog(target)
                    + " coreRunning=" + ProxyCore.isRunning());
        } catch (Exception e) {
            AppLog.log("Proxy", "apply explicit failed " + e.getClass().getSimpleName());
        }
    }

    /**
     * 核心本机口绝不带 addDirect()：那是「代理失败就直连」的回退，违背
     * fail-closed，还可能直连挂几十秒掩盖核心未就绪。无认证直连代理
     * （旧行为，目标不是本机核心口）保留 addDirect 不误伤。
     */
    private static ProxyConfig proxyConfig(String target) {
        ProxyConfig.Builder b = new ProxyConfig.Builder().addProxyRule(target);
        if (allowsDirectFallback(target)) b.addDirect();
        return b.build();
    }

    static boolean allowsDirectFallback(String target) {
        return target != null && !ProxyCore.LOCAL_PROXY.equals(target.trim());
    }

    /** 最近一次应用代理的账号 id（测试/日志用）。 */
    public static long getLastAppliedAccountId() {
        return lastAppliedAccountId;
    }

    /** 脱敏：只保留协议 + 主机 + 端口，去掉 user:pass@，空代理显示 (direct)。 */
    public static String sanitizeForLog(String proxy) {
        if (proxy == null || proxy.trim().isEmpty()) return "(direct)";
        String p = proxy.trim();
        if (ProxyLink.needsCore(p)) return ProxyLink.redacted(p);
        int at = p.indexOf('@');
        if (at < 0) return p;
        int scheme = p.indexOf("://");
        String head = scheme >= 0 ? p.substring(0, scheme + 3) : "";
        return head + p.substring(at + 1);
    }

    /** 统一代理地址格式：补全 scheme（默认 http） */
    public static String normalize(String p) {
        String lower = p.toLowerCase();
        if (lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("socks5://") || lower.startsWith("socks4://")
                || lower.startsWith("vless://") || lower.startsWith("vmess://")) {
            return p;
        }
        return "http://" + p;
    }
}
