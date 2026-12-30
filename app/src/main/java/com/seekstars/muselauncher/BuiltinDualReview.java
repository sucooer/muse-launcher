package com.seekstars.muselauncher;

import android.content.res.AssetManager;
import android.webkit.WebResourceResponse;

import androidx.webkit.WebViewAssetLoader;

import java.io.IOException;
import java.util.Arrays;

/** The built-in workbench never resolves an installed plugin, even if the IDs match. */
final class BuiltinDualReview implements WebViewAssetLoader.PathHandler {
    static final String HOST = "dual-review.workbench.muse.local";
    static final PluginManifest MANIFEST = new PluginManifest("builtin-dual-review",
            "双号对比与复核", "Compare & Review", "1.0.0", 1, "index.html", "", "", "Muse Launcher",
            Arrays.asList("muse.fuel.multi", "storage"));
    private final AssetManager assets;

    BuiltinDualReview(AssetManager assets) {
        this.assets = assets;
    }

    @Override public WebResourceResponse handle(String path) {
        String type = switch (path) {
            case "index.html" -> "text/html";
            case "dual-review-core.js", "dual-review-ui.js" -> "application/javascript";
            default -> null;
        };
        if (type == null) return null;
        try {
            return new WebResourceResponse(type, "UTF-8", assets.open("dual-review/" + path));
        } catch (IOException missing) {
            return null;
        }
    }
}
