package com.seekstars.muselauncher;

import android.webkit.WebChromeClient;
import android.webkit.WebView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.webkit.WebViewFeature;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class CloudBrowserCompatTest {
    @Test public void skipsAllH264ProbesOnMuseApexAndSubdomainsWithStub() throws Exception {
        assertEquals("[false,true,false,false,false,1]", checkPageWithStub("https://muse.ai/"));
        assertEquals("[false,true,false,false,false,1]", checkPageWithStub("https://www.muse.ai/"));
        assertEquals("[false,true,false,false,false,1]", checkPageWithStub("https://cloud.vm.muse.ai/"));
        assertEquals("[true,true,true,true,true,5]", checkPageWithStub("https://other.invalid/"));
        assertEquals("[true,true,true,true,true,5]", checkPageWithStub("https://evil-muse.ai/"));
    }

    @Test public void installWrapsRealWebViewVideoDecoderOnlyOnMuseOrigins() throws Exception {
        assumeTrue("Requires DOCUMENT_START_SCRIPT",
                WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT));
        String probeHtml = """
                <script>
                (async function () {
                  if (typeof VideoDecoder === 'undefined' || typeof VideoDecoder.isConfigSupported !== 'function') {
                    document.title = '[no_vd]';
                    return;
                  }
                  var wrapped = !!(VideoDecoder.isConfigSupported.__museH264CompatWrapped);
                  var r = await VideoDecoder.isConfigSupported({
                    codec: 'avc1.42401f', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true
                  });
                  document.title = JSON.stringify([wrapped, r.supported]);
                })();
                </script>
                """;
        String museApex = runHtml("https://muse.ai/", probeHtml, true);
        if (!"[no_vd]".equals(museApex)) {
            assertEquals("[true,false]", museApex);
            assertEquals("[true,false]", runHtml("https://www.muse.ai/", probeHtml, true));
            assertTrue(runHtml("https://other.invalid/", probeHtml, true).startsWith("[false,"));
            assertTrue(runHtml("https://evil-muse.ai/", probeHtml, true).startsWith("[false,"));
        }
    }

    @Test public void blocksH264InsideNestedSrcdocIframeOnMuse() throws Exception {
        String html = "<script>"
                + "window.addEventListener('message', function (ev) {"
                + "  if (typeof ev.data === 'string' && ev.data.charAt(0) === '[') document.title = ev.data;"
                + "});"
                + "</script>"
                + "<iframe id='f'></iframe>"
                + "<script>"
                + "var f = document.getElementById('f');"
                + "f.srcdoc = '<script>var calls=0;window.VideoDecoder={isConfigSupported:function(c){"
                + "if(this!==window.VideoDecoder)throw Error();calls++;return Promise.resolve({supported:true,config:c});}};<\\/script>';"
                + "f.onload = function () {"
                + "  var s = f.contentDocument.createElement('script');"
                + "  s.textContent = " + org.json.JSONObject.quote(CloudBrowserCompat.SCRIPT) + ";"
                + "  f.contentDocument.head.appendChild(s);"
                + "  Promise.all(["
                + "    f.contentWindow.VideoDecoder.isConfigSupported({codec:'avc1.42401f',codedWidth:1920,codedHeight:1080,optimizeForLatency:true}),"
                + "    f.contentWindow.VideoDecoder.isConfigSupported({codec:'avc3.640028',codedWidth:1280,codedHeight:720}),"
                + "    f.contentWindow.VideoDecoder.isConfigSupported({codec:'vp09.00.10.08',codedWidth:1920,codedHeight:1080})"
                + "  ]).then(function (r) {"
                + "    parent.postMessage(JSON.stringify([r[0].supported,r[1].supported,r[2].supported,f.contentWindow.calls]),'*');"
                + "  });"
                + "};"
                + "</script>";
        assertEquals("[false,false,true,1]", runHtml("https://www.muse.ai/", html, false));
    }

    private String checkPageWithStub(String origin) throws Exception {
        String html = """
                <script>
                var calls = 0;
                window.VideoDecoder = {
                  isConfigSupported: function (config) {
                    if (this !== window.VideoDecoder) throw Error('lost receiver');
                    calls++;
                    return Promise.resolve({ supported: true, config: config });
                  }
                };
                """ + CloudBrowserCompat.SCRIPT + """
                var probe = { codec: 'avc1.42401f', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true };
                var list = [
                  probe,
                  { codec: 'vp09.00.10.08', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true },
                  { codec: 'avc3.640028', codedWidth: 1280, codedHeight: 720 },
                  { codec: ' AVC1.42E01E ', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: false },
                  { codec: 'avc1.42401f', codedWidth: 1920, codedHeight: 1080, optimizeForLatency: true, description: new Uint8Array(1) }
                ];
                Promise.all(list.map(function (c) { return VideoDecoder.isConfigSupported(c); }))
                  .then(function (results) {
                    document.title = JSON.stringify(results.map(function (r) { return r.supported; }).concat([calls]));
                  });
                </script>
                """;
        return runHtml(origin, html, false);
    }

    private String runHtml(String origin, String html, boolean installCompat) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<String> title = new AtomicReference<>();
        WebView page = AndroidTestSupport.onMain(() -> {
            WebView view = new WebView(AndroidTestSupport.targetContext());
            view.getSettings().setJavaScriptEnabled(true);
            view.getSettings().setBlockNetworkLoads(true);
            if (installCompat) CloudBrowserCompat.install(view);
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
