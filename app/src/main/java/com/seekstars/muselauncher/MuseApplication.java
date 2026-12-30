package com.seekstars.muselauncher;

import android.app.Application;
import android.os.Build;

/**
 * 自定义 Application：在任何 WebView 初始化之前，按隔离策略为主进程绑定
 * {@link android.webkit.WebView#setDataDirectorySuffix(String)}。
 *
 * {@code :switcher} 辅助进程仅负责安全交接重启，不初始化任何 WebView 或业务存储。
 */
public class MuseApplication extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        String processName = resolveProcessName();
        // 仅在主进程执行 WebView 目录绑定；:switcher 等辅助进程绝不触碰 WebView 或业务存储
        if (processName != null && !getPackageName().equals(processName)) {
            return;
        }
        WebViewIsolationManager.prepareMainProcess(this);
    }

    private String resolveProcessName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return Application.getProcessName();
            } catch (Throwable ignored) {
            }
        }
        return getPackageName();
    }
}
