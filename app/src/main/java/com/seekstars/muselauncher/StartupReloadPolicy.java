package com.seekstars.muselauncher;

import java.util.Locale;

/**
 * 纯逻辑状态机：每个 WebView 一个实例，决定「首次加载因代理核心未就绪而
 * 失败/挂起白屏」后，核心就绪时是否自动重载一次。无 Android 依赖，可单测。
 *
 * 纪律：只有需要核心、且加载开始时核心未就绪的首次加载才待恢复；成功
 * 加载过的页面永不自动刷新；自动重载一生最多一次，重载后再失败也不循环
 * （错误遮罩的手动重试仍在）。
 */
public final class StartupReloadPolicy {

    private final String targetUrl;
    private final boolean needsProxyCore;
    private final boolean coreReadyAtStart;

    private boolean pending;
    private boolean succeeded;
    private boolean reloadUsed;

    public StartupReloadPolicy(String targetUrl, boolean needsProxyCore,
                               boolean coreReadyAtStart) {
        this.targetUrl = targetUrl;
        this.needsProxyCore = needsProxyCore;
        this.coreReadyAtStart = coreReadyAtStart;
        // 仅：需要核心 + 开始时未就绪 + 目标是 http/https 才待恢复
        this.pending = needsProxyCore && !coreReadyAtStart && isHttpOrHttps(targetUrl);
    }

    /**
     * 主框架报错时调用。不会新增待恢复（核心就绪后开始的加载报错不自动
     * 重载）；原本待恢复的保持；自动重载已用掉的不能再待恢复。
     */
    public void onMainFrameError() {
        if (succeeded || reloadUsed) {
            pending = false;
        }
        // 否则保持原状：待恢复仍待恢复，非待恢复仍非待恢复
    }

    /**
     * 页面加载结束。返回 true 表示算成功加载。
     * errored / null / 空白 / about:blank / 非 http(s) 都不算成功，也不清
     * 待恢复——注意 WebView 错误页同样会触发 onPageFinished，靠 errored
     * 标记（MainActivity 的 webErrored）区分。http(s) 且未报错算成功
     * （含重定向到登录页等其他 https 页面），此后永不自动重载。
     */
    public boolean onPageFinished(String url, boolean errored) {
        if (errored || !isHttpOrHttps(url)) return false;
        succeeded = true;
        pending = false;
        return true;
    }

    /**
     * 核心就绪时调用。仅仍待恢复时返回要重载的原目标，且一次性消费：
     * 第二次调用、重载后再报错再就绪、已成功——都返回 null，绝不循环。
     * 调用方应先消费再 stopLoading，避免 stop 触发的回调干扰状态机。
     */
    public String consumeReloadOnCoreReady() {
        if (!pending || succeeded || reloadUsed) return null;
        pending = false;
        reloadUsed = true;
        return targetUrl;
    }

    public boolean isPending() {
        return pending;
    }

    public boolean hasSucceeded() {
        return succeeded;
    }

    public boolean wasReloadUsed() {
        return reloadUsed;
    }

    public String getTargetUrl() {
        return targetUrl;
    }

    public boolean needsProxyCore() {
        return needsProxyCore;
    }

    public boolean wasCoreReadyAtStart() {
        return coreReadyAtStart;
    }

    static boolean isHttpOrHttps(String url) {
        if (url == null) return false;
        String s = url.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("http://") || s.startsWith("https://");
    }
}
