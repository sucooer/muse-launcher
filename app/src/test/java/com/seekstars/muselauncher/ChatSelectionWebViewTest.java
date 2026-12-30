package com.seekstars.muselauncher;

import static com.seekstars.muselauncher.ChatSelectionWebView.Selection.decode;
import static com.seekstars.muselauncher.ChatSelectionWebView.Selection.isChat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class ChatSelectionWebViewTest {
    private static final String PAGE = "https://muse.ai/thread/sample-1";

    @Test public void acceptsOnlyMuseChatRoutesWithoutCredentialOrCallbackParameters() {
        assertTrue(isChat(PAGE));
        assertTrue(isChat("https://muse.ai/"));
        assertTrue(isChat("https://www.muse.ai/chat/one_2/"));
        assertTrue(isChat("https://muse.ai/space/work"));
        assertFalse(isChat(null));
        assertFalse(isChat("https://muse.ai/login"));
        assertFalse(isChat("https://muse.ai/settings/password"));
        assertFalse(isChat("https://muse.ai.evil.test/"));
        assertFalse(isChat("https://name@muse.ai/"));
        assertFalse(isChat("https://muse.ai:8443/"));
        assertFalse(isChat("http://muse.ai/"));
        assertFalse(isChat(PAGE + "?code=demo"));
        assertFalse(isChat(PAGE + "#access_token=demo"));
    }

    @Test public void keepsQuotedTextButRejectsStaleOrMalformedResults() {
        String text = "第一行\n\"Second\" \\ example";
        String result = payload(text);
        assertEquals(text, decode(result, PAGE));
        assertNull(decode(result, PAGE + "2"));
        assertNull(decode(null, PAGE));
        assertNull(decode("null", PAGE));
        assertNull(decode("{", PAGE));
        assertNull(decode(payload(10), PAGE));
        assertNull(decode(payload("\n \t"), PAGE));
        assertNull(decode(payload("x".repeat(QuickAskHelper.MAX_DRAFT_CHARS + 1)), PAGE));
    }

    @Test public void rejectsObviousCredentialLabelsAndTokens() {
        assertNull(decode(payload("password: example"), PAGE));
        assertNull(decode(payload("验证码：示例"), PAGE));
        assertNull(decode(payload("API_KEY=example"), PAGE));
        assertNull(decode(payload("Bearer example"), PAGE));
        assertEquals("Change password", decode(payload("Change password"), PAGE));
    }

    private static String payload(Object value) {
        try {
            return new JSONObject().put("url", PAGE).put("text", value).toString();
        } catch (org.json.JSONException e) {
            throw new AssertionError("Invalid selection fixture", e);
        }
    }
}
