package com.seekstars.muselauncher;

import android.webkit.WebChromeClient;
import android.webkit.WebView;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class CloudBrowserCompatTest {
    @Test public void skipsOnlyTheCloudBrowserProbeOnMuse() throws Exception {
        assertEquals("[false,true,true,true,true,4]", checkPage("https://muse.ai/"));
        assertEquals("[true,true,true,true,true,5]", checkPage("https://other.invalid/"));
    }

    private String checkPage(String origin) throws Exception {
        // A deterministic decoder stub keeps the result independent of codec availability.
        String html = """
                <script>
                let calls = 0;
                window.VideoDecoder = {isConfigSupported(config) {
                  if (this !== window.VideoDecoder) throw Error('lost receiver');
                  calls++;
                  return Promise.resolve({supported: true, config});
                }};
                """ + CloudBrowserCompat.SCRIPT + """
                const probe = {codec:'avc1.42401f', codedWidth:1920, codedHeight:1080,
                               optimizeForLatency:true};
                Promise.all([probe, {...probe, codec:'vp09.00.10.08'}, {...probe, codedWidth:1280},
                    {...probe, optimizeForLatency:false}, {...probe, description:new Uint8Array(1)}]
                  .map(config => VideoDecoder.isConfigSupported(config)))
                  .then(results => document.title = JSON.stringify([...results.map(r => r.supported), calls]));
                </script>
                """;
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> title = new AtomicReference<>();
        WebView page = AndroidTestSupport.onMain(() -> {
            WebView view = new WebView(AndroidTestSupport.targetContext());
            view.getSettings().setJavaScriptEnabled(true);
            view.getSettings().setBlockNetworkLoads(true);
            view.setWebChromeClient(new WebChromeClient() {
                @Override public void onReceivedTitle(WebView v, String value) {
                    if (value != null && value.startsWith("[")) {
                        title.set(value);
                        done.countDown();
                    }
                }
            });
            view.loadDataWithBaseURL(origin, html, "text/html", "UTF-8", null);
            return view;
        });
        try {
            assertTrue(done.await(10, TimeUnit.SECONDS));
            return title.get();
        } finally {
            AndroidTestSupport.onMain(() -> { page.destroy(); return null; });
        }
    }
}
