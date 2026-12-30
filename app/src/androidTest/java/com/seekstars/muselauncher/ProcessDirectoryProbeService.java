package com.seekstars.muselauncher;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 仅存在于 androidTest APK 的双进程真实 WebView 探针服务：
 * 在独立子进程中于 WebView 初始化前调用 {@link WebView#setDataDirectorySuffix(String)}，
 * 在 Android 15 模拟器上真实验证不使用 MULTI_PROFILE 时两个目录在 https://muse.ai/ 下的
 * Cookie 与 LocalStorage 彻底物理隔离（100% 离线，不发起任何真实网络请求）。
 */
public abstract class ProcessDirectoryProbeService extends Service {

    static final int CMD_RUN = 1;
    static final String KEY_URL = "url";
    static final String KEY_OP = "op";
    static final String KEY_VALUE = "value";
    static final String KEY_RESULT = "result";
    static final String KEY_ERROR = "error";

    private static final String BASE_ORIGIN = "https://muse.ai/";
    private static final String PROBE_HTML = "<!doctype html><html><head><title>MuseIso</title></head>"
            + "<body><div id='ok'>ready</div></body></html>";

    private static final AtomicBoolean suffixApplied = new AtomicBoolean(false);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private Messenger incomingMessenger;

    protected abstract String directorySuffix();

    @Override
    public void onCreate() {
        super.onCreate();
        if (suffixApplied.compareAndSet(false, true)) {
            WebView.setDataDirectorySuffix(directorySuffix());
        }
        incomingMessenger = new Messenger(new Handler(Looper.getMainLooper()) {
            @Override
            public void handleMessage(Message msg) {
                if (msg.what != CMD_RUN) return;
                Bundle req = msg.getData();
                String op = req.getString(KEY_OP, "read");
                String val = req.getString(KEY_VALUE, "");
                Messenger replyTo = msg.replyTo;
                runProbe(op, val, replyTo);
            }
        });
    }

    @Override
    public IBinder onBind(Intent intent) {
        return incomingMessenger.getBinder();
    }

    private void runProbe(String op, String val, Messenger replyTo) {
        try {
            if ("clear".equals(op)) {
                CookieManager cm = CookieManager.getInstance();
                cm.removeAllCookies(ignored -> {
                    cm.flush();
                    WebStorage.getInstance().deleteAllData();
                    sendReply(replyTo, "CLEARED", null);
                });
                return;
            }
            WebView wv = new WebView(this);
            WebSettings s = wv.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(wv, true);

            final AtomicBoolean done = new AtomicBoolean(false);
            Runnable timeout = () -> {
                if (done.compareAndSet(false, true)) {
                    try { wv.destroy(); } catch (Exception ignored) {}
                    sendReply(replyTo, null, "timeout");
                }
            };
            mainHandler.postDelayed(timeout, 15_000L);

            wv.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageFinished(WebView view, String loadedUrl) {
                    if (loadedUrl == null || !loadedUrl.startsWith("https://muse.ai")) return;
                    String script;
                    if ("write".equals(op)) {
                        script = "(function(){"
                                + "document.cookie='hatch_sess=" + val + "; path=/; Secure';"
                                + "localStorage.setItem('muse_uid','" + val + "');"
                                + "return document.cookie+'|'+localStorage.getItem('muse_uid');"
                                + "})()";
                    } else {
                        script = "(function(){"
                                + "return (document.cookie||'')+'|'+(localStorage.getItem('muse_uid')||'');"
                                + "})()";
                    }
                    view.evaluateJavascript(script, res -> {
                        if (done.compareAndSet(false, true)) {
                            mainHandler.removeCallbacks(timeout);
                            cm.flush();
                            try { view.destroy(); } catch (Exception ignored) {}
                            sendReply(replyTo, res, null);
                        }
                    });
                }
            });
            wv.loadDataWithBaseURL(BASE_ORIGIN, PROBE_HTML, "text/html", "utf-8", BASE_ORIGIN);
        } catch (Throwable t) {
            sendReply(replyTo, null, t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    private void sendReply(Messenger replyTo, String result, String error) {
        if (replyTo == null) return;
        try {
            Message out = Message.obtain();
            Bundle b = new Bundle();
            if (result != null) b.putString(KEY_RESULT, result);
            if (error != null) b.putString(KEY_ERROR, error);
            out.setData(b);
            replyTo.send(out);
        } catch (Exception ignored) {
        }
    }

    public static final class ProcessA extends ProcessDirectoryProbeService {
        @Override protected String directorySuffix() { return "iso_test_a"; }
    }

    public static final class ProcessB extends ProcessDirectoryProbeService {
        @Override protected String directorySuffix() { return "iso_test_b"; }
    }
}
