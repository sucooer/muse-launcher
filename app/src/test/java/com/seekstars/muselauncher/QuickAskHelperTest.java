package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Collections;

public class QuickAskHelperTest {
    private static final String PAGE = "https://muse.ai/thread/test?name=\"quoted\"";

    @Test public void onlyAnImageWithAnActiveSignedInTargetCanHaveAnEmptyCaption() {
        Account account = new Account(42L, "Alice");
        var list = Collections.singletonList(account);
        assertEquals("SIGNED_OUT", QuickAskHelper.validateDraft(42L, list, "", true).errorCode);
        account.logged = true;
        assertTrue(QuickAskHelper.validateDraft(42L, list, "", true).ok);
        assertFalse(QuickAskHelper.validateSend(42L, list, "").ok);
        assertFalse(QuickAskHelper.validateDraft(43L, list, "text", true).ok);
        account.hibernated = true;
        assertFalse(QuickAskHelper.validateDraft(42L, list, "text", true).ok);
    }

    @Test public void imageLimitAppliesToActualBytesEvenWithoutProviderMetadata() throws IOException {
        byte[] bytes = new byte[QuickAskImage.MAX_BYTES + 1];
        assertEquals(QuickAskImage.MAX_BYTES, QuickAskImage.readBounded(
                new ByteArrayInputStream(bytes, 0, QuickAskImage.MAX_BYTES), null).length);
        assertThrows(QuickAskImage.TooLarge.class,
                () -> QuickAskImage.readBounded(new ByteArrayInputStream(bytes), null));
        assertThrows(IOException.class, () -> QuickAskImage.readBounded(new ByteArrayInputStream(new byte[0]), null));
    }

    @Test public void imageNameCannotImpersonateAnotherFileOrCarryAPath() {
        assertEquals("截图 (2).png", QuickAskImage.safeName("截图 (2).png", "image/png"));
        assertEquals("image.jpg", QuickAskImage.safeName("../private.jpg", "image/jpeg"));
        assertEquals("image.webp", QuickAskImage.safeName("file.html", "image/webp"));
        assertEquals("image.png", QuickAskImage.safeName("a\u202eb.png", "image/png"));
        assertThrows(IllegalArgumentException.class, () -> QuickAskImage.safeName("file.svg", "image/svg+xml"));
    }

    @Test public void composerPassesQuotedDraftAndPageAsData() {
        String text = "Line one\r\n'\"\\</script>\n下一行";
        String script = QuickAskHelper.buildFillComposerOnlyScript(text, PAGE);
        assertTrue(script.endsWith("(" + JSONObject.quote(text.replace("\r\n", "\n"))
                + "," + JSONObject.quote(PAGE) + ");"));
        assertEquals(QuickAskHelper.buildFillComposerOnlyScript(text),
                QuickAskHelper.buildFillComposerOnlyScript(text, null));
        assertTrue(QuickAskHelper.buildFillComposerOnlyScript(null).endsWith("(\"\",location.href);"));
    }

    @Test public void composerRechecksAfterFocusAndVerifiesInputWithoutSending() {
        String script = QuickAskHelper.buildFillComposerOnlyScript("正文", PAGE);
        int focus = script.indexOf("el.focus()");
        int write = script.indexOf(".set.call(el, draft)");
        int input = script.indexOf("new Event('input'");
        assertTrue(script.contains("location.href !== page"));
        assertTrue(script.contains("return 'occupied'"));
        assertTrue(script.contains("return 'no_composer'"));
        assertTrue(script.contains("return 'page_changed'"));
        assertTrue(script.indexOf("status = check()") > 0 && script.indexOf("status = check()") < focus);
        assertTrue(focus < script.lastIndexOf("status = check()") && script.lastIndexOf("status = check()") < write);
        assertTrue(input > write && script.lastIndexOf("read() === draft") > input);
        assertFalse(script.contains(".click("));
        assertFalse(script.contains(".submit("));
        assertFalse(script.contains("requestSubmit("));
        assertFalse(script.contains("KeyboardEvent"));
        assertFalse(script.contains("innerHTML"));
    }
}
