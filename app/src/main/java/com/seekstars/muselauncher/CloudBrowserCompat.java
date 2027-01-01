package com.seekstars.muselauncher;

import android.util.Log;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Muse 云浏览器（noVNC）初始化时会通过 WebCodecs VideoDecoder 探测 H.264 解码能力并等待 flush()。
 * 部分 Android 设备硬解码器回报 supported=true 但 flush() 永久挂起，导致「接管浏览器」卡在连接中。
 * 仅对 Muse 域（含子域与同源 iframe）上的 H.264（avc1/avc3）能力查询返回不支持，
 * 让云浏览器自动回退到不依赖 WebCodecs 的兼容编码，不影响普通 &lt;video&gt; 播放与其他站点。
 */
final class CloudBrowserCompat {
    private static final String TAG = "MuseWebview";

    static final Set<String> ALLOWED_ORIGINS = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList("https://muse.ai", "https://*.muse.ai")));

    private CloudBrowserCompat() {}

    static final String SCRIPT = ""
            + "(function () {\n"
            + "  'use strict';\n"
            + "  var origin = '';\n"
            + "  try {\n"
            + "    origin = (typeof self !== 'undefined' && typeof self.origin === 'string' && self.origin)\n"
            + "      ? self.origin\n"
            + "      : (typeof location !== 'undefined' && typeof location.origin === 'string' ? location.origin : '');\n"
            + "  } catch (e) {\n"
            + "    return;\n"
            + "  }\n"
            + "  if (!/^https:\\/\\/(?:[a-z0-9-]+\\.)*muse\\.ai$/i.test(origin)) return;\n"
            + "  var decoder = typeof VideoDecoder !== 'undefined' ? VideoDecoder : null;\n"
            + "  if (!decoder) return;\n"
            + "  var check = decoder.isConfigSupported;\n"
            + "  if (typeof check !== 'function' || check.__museH264CompatWrapped) return;\n"
            + "  var desc = Object.getOwnPropertyDescriptor(decoder, 'isConfigSupported');\n"
            + "  if (desc && desc.configurable === false && desc.writable === false) return;\n"
            + "  function shallowCopy(obj) {\n"
            + "    var copy = {};\n"
            + "    for (var k in obj) {\n"
            + "      if (Object.prototype.hasOwnProperty.call(obj, k)) copy[k] = obj[k];\n"
            + "    }\n"
            + "    return copy;\n"
            + "  }\n"
            + "  var wrapped = function isConfigSupported(config) {\n"
            + "    if (config && typeof config === 'object' && typeof config.codec === 'string') {\n"
            + "      var codec = config.codec.replace(/^\\s+|\\s+$/g, '');\n"
            + "      if (/^avc[13]\\./i.test(codec)) {\n"
            + "        return Promise.resolve({ supported: false, config: shallowCopy(config) });\n"
            + "      }\n"
            + "    }\n"
            + "    return check.apply(this, arguments);\n"
            + "  };\n"
            + "  try {\n"
            + "    Object.defineProperty(wrapped, '__museH264CompatWrapped', {\n"
            + "      value: true, writable: false, enumerable: false, configurable: false\n"
            + "    });\n"
            + "  } catch (e) {\n"
            + "    wrapped.__museH264CompatWrapped = true;\n"
            + "  }\n"
            + "  try {\n"
            + "    if (desc && (desc.get || desc.set)) {\n"
            + "      Object.defineProperty(decoder, 'isConfigSupported', {\n"
            + "        value: wrapped, writable: true, enumerable: !!desc.enumerable, configurable: !!desc.configurable\n"
            + "      });\n"
            + "    } else if (desc) {\n"
            + "      Object.defineProperty(decoder, 'isConfigSupported', {\n"
            + "        value: wrapped, writable: !!desc.writable, enumerable: !!desc.enumerable, configurable: !!desc.configurable\n"
            + "      });\n"
            + "    } else {\n"
            + "      decoder.isConfigSupported = wrapped;\n"
            + "    }\n"
            + "  } catch (e) {\n"
            + "    // Leave native VideoDecoder untouched if host environment freezes it.\n"
            + "  }\n"
            + "})();\n";

    static void install(WebView view) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return;
        try {
            WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, ALLOWED_ORIGINS);
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "CloudBrowserCompat install failed", unavailable);
        }
    }
}
