package com.seekstars.muselauncher;

import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.Collections;

/** Muse 的云浏览器在连接前会用一个 63 字节的 H.264 测试帧探测解码支持。
 * 部分 Android 硬解码器报告支持，但测试帧的 flush() 一直不返回。
 * 仅对这组探测参数返回不支持，让网页使用自带的兼容显示路径。
 */
final class CloudBrowserCompat {
    private CloudBrowserCompat() {}

    static final String SCRIPT = """
            (() => {
              if (window !== window.top || location.origin !== 'https://muse.ai') return;
              const decoder = window.VideoDecoder;
              const check = decoder?.isConfigSupported;
              if (typeof check !== 'function') return;
              decoder.isConfigSupported = function(config) {
                if (config?.codec === 'avc1.42401f' && config.codedWidth === 1920 &&
                    config.codedHeight === 1080 && config.optimizeForLatency === true &&
                    Object.keys(config).length === 4) {
                  return Promise.resolve({supported: false, config});
                }
                return Reflect.apply(check, this, arguments);
              };
            })();
            """;

    static void install(WebView view) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        try {
            WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, Collections.singleton("https://muse.ai"));
        } catch (RuntimeException unavailable) {
            // A WebView without this optional workaround can still load chats.
        }
    }
}
