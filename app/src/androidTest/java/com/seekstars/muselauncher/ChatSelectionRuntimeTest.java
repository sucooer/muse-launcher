package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.AndroidTestSupport.await;
import static com.seekstars.muselauncher.AndroidTestSupport.onMain;
import static com.seekstars.muselauncher.AndroidTestSupport.targetContext;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.webkit.WebView;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicReference;

/** Local HTML only. No account, clipboard or network access. */
@RunWith(AndroidJUnit4.class)
public class ChatSelectionRuntimeTest {
    private static final String PAGE = "https://muse.ai/thread/sample-1";
    private static final String HTML = "<title>ready</title><p id=answer>Selected <b>answer</b></p>"
            + "<div id=draft contenteditable=true>Draft text</div>"
            + "<div id=mixed>Before<input type=password>After</div>";

    @Test public void readsOnlySelectedBodyTextOnTheSameConversation() throws Exception {
        WebView page = onMain(() -> {
            WebView view = new WebView(targetContext());
            view.getSettings().setBlockNetworkLoads(true);
            view.getSettings().setJavaScriptEnabled(true);
            view.loadDataWithBaseURL(PAGE, HTML, "text/html", "UTF-8", PAGE);
            return view;
        });
        try {
            await(() -> PAGE.equals(page.getUrl()) && "ready".equals(page.getTitle()) && page.getProgress() == 100);
            assertEquals("Selected answer", read(page, "answer", ""));
            assertNull(read(page, "draft", ""));
            assertNull(read(page, "mixed", ""));
            assertNull(read(page, "answer", "window.getSelection().removeAllRanges();"));
            assertNull(read(page, "answer", "history.pushState(null,'','/thread/other');"));
        } finally {
            onMain(() -> { page.destroy(); return null; });
        }
    }

    private String read(WebView page, String id, String afterSelection) throws Exception {
        AtomicReference<String> result = new AtomicReference<>();
        onMain(() -> {
            page.evaluateJavascript("window.getSelection().selectAllChildren(document.getElementById('" + id
                    + "'));" + afterSelection + ChatSelectionWebView.Selection.READ, result::set);
            return null;
        });
        await(() -> result.get() != null);
        return ChatSelectionWebView.Selection.decode(result.get(), PAGE);
    }
}
