package com.seekstars.muselauncher;

import android.content.Context;
import android.util.Log;
import androidx.webkit.ProxyConfig;
import androidx.webkit.ProxyController;
import androidx.webkit.WebViewFeature;

import java.util.concurrent.Executor;

/**
 * 按账号应用/清除 WebView 代理（fork 与上游 v1.7.1 合并版）。
 *
 * 决策（fork，ProxySelection 统一）：本应用模式账号代理 > 全局代理 > 直连，
 * 账号核心失败绝不回退全局/直连；VPN 模式单核心单端口，保持全局，
 * 账号代理忽略并记日志。
 *
 * 落地分工：
 * 1. 核心类链接（vless/vmess/ss/trojan/hysteria2/tuic/anytls/https、
 *    带认证 http/socks5、订阅引用，以及一切全局代理）走内置 mihomo
 *    核心本机口，fail-closed，绝不 addDirect()；
 * 2. 账号的普通 http/https/socks5/socks4（无认证，认证类已归核心）
 *    走上游的进程内 {@link LocalProxyRelay}：WebView 只连无认证本地
 *    HTTP 转发口，获得 force 强制刷新、生效回调、resetActiveConnections
 *    断僵死 Socket 与 407/连不通失败诊断；relay 起不来时退回直连规则
 *    （保留 fork 旧行为的 addDirect()，见 proxyConfig）；
 * 3. 直连清除 ProxyController 覆盖并清空 relay 上游。
 *
 * 隔离纪律：任何账号的 WebView 被激活/加载前，先 applyForAccount()
 * 按该账号重设代理；日志只记账号 id + 脱敏协议/主机/端口，绝不含账密。
 */
public class ProxyHelper {

    private static ProxyController controller;
    private static final Executor EXEC = Runnable::run;
    /** 进程内共享的轻量转发代理实例（懒启动，仅普通代理使用） */
    private static final LocalProxyRelay RELAY = new LocalProxyRelay();
    static {
        RELAY.setLogger(msg -> Log.w("MuseProxy", "relay: " + msg));
    }
    /** 最近一次决策的逻辑上游链接（applyExplicit 后为 null，强制下次重设） */
    private static String lastApplied;
    /** 最近一次实际下发给 ProxyController 的地址（核心口/relay 口/直连规则/空串） */
    private static String lastEffectiveProxy;
    /** relay 当前上游（归一化普通代理），非 relay 路径时为 "" */
    private static String lastRelayUpstream = "";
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
     * 当前决策：账号优先/VPN 模式全局，见 ProxySelection。
     * VPN 已选但未授权/未运行也按 VPN 模式：单核心单端口，先起账号核心
     * 再起 VPN（或 onResume 重新 apply）会 flip-flop 打架；未授权时
     * 本应用内走全局核心仍 fail-closed，权限被拒时 MainActivity 会清
     * VPN 标志回到账号优先。VPN 运行中即使用户改了范围标志也保持全局，
     * 直到 VPN 真停。
     */
    private static ProxySelection.Decision resolveCurrent(String accountProxy) {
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
     * 普通代理返回归一化原样（调用方可用 getLocalRelayUrlFor 复用 relay）。
     */
    public static String effectiveNativeProxy(String accountProxy) {
        ProxySelection.Decision d = resolveCurrent(accountProxy);
        if ("direct".equals(d.source)) return "";
        if (!ProxySelection.usesCore(d, ProxyLink.needsCore(d.link))) {
            return normalize(d.link);
        }
        if (d.accountIgnoredForVpn) {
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
        applyForAccount(-1L, proxy, false, null);
    }

    public static void apply(String proxy, boolean force, Runnable onApplied) {
        applyForAccount(-1L, proxy, force, onApplied);
    }

    /** 按账号应用代理：先设代理，再由调用方加载/激活该账号的 WebView。 */
    public static void applyForAccount(long accountId, String proxy) {
        applyForAccount(accountId, proxy, false, null);
    }

    /**
     * 按账号应用代理（支持强制刷新网络栈与异步生效回调，上游 v1.7.1）。
     *
     * @param force     true 时绕过 dedup，断开 relay 旧连接并重新下发
     *                  ProxyController（强制重连/网络切换恢复用）
     * @param onApplied ProxyController 生效后触发的回调（可为 null）；
     *                  不支持代理覆盖时也触发，避免调用方等不到加载时机
     */
    public static void applyForAccount(long accountId, String proxy, boolean force,
                                       Runnable onApplied) {
        if (!supportedOrLog()) {
            runSafe(onApplied);
            return;
        }
        ProxySelection.Decision d = resolveCurrent(proxy);
        applyDecision(accountId, d.link, d.source,
                ProxySelection.usesCore(d, ProxyLink.needsCore(d.link)),
                force, onApplied,
                d.accountIgnoredForVpn
                        ? " vpn-mode account proxy ignored=" + sanitizeForLog(proxy) : "");
    }

    /** 测活等场景临时应用指定代理，绕过账号/全局优先级。 */
    public static void applyExplicit(String proxy) {
        applyExplicit(proxy, false, null);
    }

    /** applyExplicit 的 force/回调版：回调在 ProxyController 生效后触发。 */
    public static void applyExplicit(String proxy, boolean force, Runnable onApplied) {
        if (!supportedOrLog()) {
            runSafe(onApplied);
            return;
        }
        String link = proxy == null ? "" : proxy.trim();
        applyDecision(-1L, link, "explicit", ProxyLink.needsCore(link),
                force, onApplied, "");
        // explicit 不进 dedup 键：下次按账号应用强制重设
        lastApplied = null;
        lastAppliedAccountId = -1;
    }

    /**
     * 把一条已决策链接落地到 ProxyController：核心类走 mihomo 本机口，
     * 普通代理走 relay，直连清覆盖。先触发核心/relay 再 dedup：不同
     * 核心链接的 target 都是本机口，顺序反了切账号/改链接时
     * ensureAsync/setUpstream 会被 dedup 吞掉。
     */
    private static void applyDecision(long accountId, String link, String source,
                                      boolean usesCore, boolean force,
                                      Runnable onApplied, String logSuffix) {
        try {
            if (controller == null) controller = ProxyController.getInstance();
            if (link.isEmpty()) {
                if (!force && "".equals(lastApplied) && "".equals(lastEffectiveProxy)) {
                    lastAppliedAccountId = accountId;
                    runSafe(onApplied);
                    return;
                }
                if (RELAY.isRunning()) RELAY.setUpstream("", force);
                lastRelayUpstream = "";
                lastApplied = "";
                lastEffectiveProxy = "";
                lastAppliedAccountId = accountId;
                AppLog.log("Proxy", "apply id=" + accountId + " source=" + source
                        + " proxy=(direct)" + (force ? " [force]" : "") + logSuffix);
                controller.clearProxyOverride(EXEC, () -> runSafe(onApplied));
                return;
            }

            String effective;
            boolean viaRelay = false;
            if (usesCore) {
                ProxyCore.ensureAsync(link);
                if (RELAY.isRunning()) RELAY.setUpstream("", force);
                lastRelayUpstream = "";
                effective = ProxyCore.LOCAL_PROXY;
            } else {
                String target = normalize(link);
                boolean relayReady = RELAY.start() && RELAY.setUpstream(target, force);
                if (relayReady && RELAY.getLocalProxyUrl() != null) {
                    effective = RELAY.getLocalProxyUrl();
                    viaRelay = true;
                    lastRelayUpstream = target;
                } else {
                    effective = target;
                    lastRelayUpstream = "";
                }
            }

            if (!force && link.equals(lastApplied) && effective.equals(lastEffectiveProxy)) {
                lastAppliedAccountId = accountId;
                runSafe(onApplied);
                return;
            }
            lastApplied = link;
            lastAppliedAccountId = accountId;
            AppLog.log("Proxy", "apply id=" + accountId
                    + " source=" + source
                    + " upstream=" + sanitizeForLog(link)
                    + " target=" + sanitizeForLog(effective)
                    + (viaRelay ? " via=relay" : "")
                    + " coreRunning=" + ProxyCore.isRunning()
                    + (force ? " [force]" : "") + logSuffix);
            final String finalEffective = effective;
            controller.setProxyOverride(proxyConfig(finalEffective), EXEC, () -> {
                lastEffectiveProxy = finalEffective;
                runSafe(onApplied);
            });
        } catch (Exception e) {
            AppLog.log("Proxy", "apply failed id=" + accountId + " "
                    + e.getClass().getSimpleName());
            runSafe(onApplied);
        }
    }

    /**
     * 核心本机口与 relay 本机口绝不带 addDirect()：那是「代理失败就
     * 直连」的回退，违背 fail-closed。只有 relay 起不来时退回的
     * 无认证直连规则保留 addDirect（fork 旧行为）。
     */
    private static ProxyConfig proxyConfig(String target) {
        ProxyConfig.Builder b = new ProxyConfig.Builder().addProxyRule(target);
        if (allowsDirectFallback(target) && !isRelayLocal(target)) b.addDirect();
        return b.build();
    }

    static boolean allowsDirectFallback(String target) {
        return target != null && !ProxyCore.LOCAL_PROXY.equals(target.trim());
    }

    private static boolean isRelayLocal(String target) {
        String local = RELAY.getLocalProxyUrl();
        return local != null && local.equals(target == null ? "" : target.trim());
    }

    /**
     * 立即断开 relay 的全部活跃 Socket（5G/Wi-Fi/VPN 切换或手动强制
     * 重连）。核心路径的连接由 mihomo 管理，不在此断开。
     */
    public static void resetActiveConnections() {
        RELAY.resetConnections();
    }

    /** 最近一次 relay 失败原因（407 过期/连不通）；非 relay 路径返回 null。 */
    public static LocalProxyRelay.RelayFailure getRecentRelayFailure(long maxAgeMs) {
        if (lastRelayUpstream.isEmpty() || !RELAY.isRunning()) return null;
        return RELAY.getLastFailure(maxAgeMs);
    }

    /** 供原生 HttpURLConnection（检查更新、下载）复用的 relay 地址；未启用时返回 null。 */
    public static String getLocalRelayUrlFor(String proxyUrl) {
        if (proxyUrl == null || proxyUrl.trim().isEmpty()) return null;
        String normalized = normalize(proxyUrl.trim());
        if (RELAY.isRunning() && normalized.equals(lastRelayUpstream)) {
            return RELAY.getLocalProxyUrl();
        }
        return null;
    }

    /** 停止 relay 并清理状态（Activity 彻底退出时调用）。 */
    public static void shutdownRelay() {
        RELAY.stop();
        lastRelayUpstream = "";
        lastEffectiveProxy = null;
        lastApplied = null;
        lastAppliedAccountId = -1L;
    }

    /** 解析代理 URL 中的 [user, pass]，无凭证返回 null（供 WebView 407 兜底使用）。 */
    public static String[] parseCredentials(String proxy) {
        LocalProxyRelay.UpstreamSpec spec = LocalProxyRelay.UpstreamSpec.parse(proxy);
        if (spec == null || !spec.hasCredentials()) return null;
        return new String[]{spec.user, spec.pass == null ? "" : spec.pass};
    }

    /** 最近一次应用代理的账号 id（测试/日志用）。 */
    public static long getLastAppliedAccountId() {
        return lastAppliedAccountId;
    }

    /** 脱敏：只保留协议 + 主机 + 端口，去掉 user:pass@，空代理显示 (direct)。 */
    public static String sanitizeForLog(String proxy) {
        if (proxy == null || proxy.trim().isEmpty()) return "(direct)";
        String p = proxy.trim();
        String lower = p.toLowerCase(java.util.Locale.ROOT);
        boolean plainProxy = lower.startsWith("http://") || lower.startsWith("https://")
                || lower.startsWith("socks://") || lower.startsWith("socks4://")
                || lower.startsWith("socks4a://") || lower.startsWith("socks5://");
        if (!plainProxy && ProxyLink.needsCore(p)) return ProxyLink.redacted(p);
        int at = p.lastIndexOf('@');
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
                || lower.startsWith("socks4a://") || lower.startsWith("socks://")
                || lower.startsWith("vless://") || lower.startsWith("vmess://")
                || lower.startsWith("ss://") || lower.startsWith("ssr://")
                || lower.startsWith("trojan://") || lower.startsWith("hysteria://")
                || lower.startsWith("hysteria2://") || lower.startsWith("hy2://")
                || lower.startsWith("tuic://") || lower.startsWith("anytls://")
                || lower.startsWith("sub://")) {
            return p;
        }
        return "http://" + p;
    }

    private static void runSafe(Runnable r) {
        if (r != null) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }
}
