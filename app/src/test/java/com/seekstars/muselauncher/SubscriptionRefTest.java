package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** sub:// 引用编解码（纯 JVM）。 */
public class SubscriptionRefTest {

    @Test
    public void roundTripCjkEmojiAndDelimiters() {
        String[] names = {
                "香港 01", "🇯🇵 JP|倍率 0.5", "a@b/c#d?e%f+g", "name: with colon",
                "  leading and trailing  ", "plain-_.~", "100% 剩余",
        };
        for (String n : names) {
            String ref = SubscriptionRef.encode(7, n);
            SubscriptionRef parsed = SubscriptionRef.parse(ref);
            assertEquals(7, parsed.subscriptionId);
            assertEquals(n, parsed.nodeName);
            assertEquals(ref, parsed.toProxyString());
        }
    }

    @Test
    public void encodedRefNeverLooksLikeCredentials() {
        // 关键兼容点：@ 被编码，账号代理不会被误加密，备份剥凭据也不会截断引用
        String ref = SubscriptionRef.encode(3, "user@host 节点");
        assertFalse(ref.contains("@"));
        assertFalse(ProxyCrypto.hasCredentials(ref));
        assertEquals(ref, AccountBackup.stripProxyCredentials(ref));
    }

    @Test
    public void detectionCoversMalformedRefs() {
        assertTrue(SubscriptionRef.isSubscriptionRef("sub://1/x"));
        assertTrue(SubscriptionRef.isSubscriptionRef("  SUB://坏的  "));
        assertTrue(SubscriptionRef.needsCore("sub://1/x"));
        assertFalse(SubscriptionRef.isSubscriptionRef("vless://x"));
        assertFalse(SubscriptionRef.isSubscriptionRef(""));
        assertFalse(SubscriptionRef.isSubscriptionRef(null));
        assertFalse(SubscriptionRef.needsCore("http://127.0.0.1:7891"));
    }

    @Test
    public void malformedRefsParseToNull() {
        String[] bad = {
                "sub://", "sub://1", "sub://1/", "sub://0/x", "sub://-1/x",
                "sub://a/x", "sub://1/a/b", "sub://1/a@b", "sub://1/a#b",
                "sub://1/a?b", "sub://1/%zz", "sub://1/%", "sub://1/a b",
                "sub://99999999999999999999/x", "vless://1/x", "", null,
        };
        for (String b : bad) assertNull(String.valueOf(b), SubscriptionRef.parse(b));
    }

    @Test
    public void encodeRejectsInvalidInput() {
        assertNull(SubscriptionRef.encode(0, "x"));
        assertNull(SubscriptionRef.encode(-2, "x"));
        assertNull(SubscriptionRef.encode(1, null));
        assertNull(SubscriptionRef.encode(1, ""));
    }

    @Test
    public void plusIsLiteralNotSpace() {
        assertEquals("a+b", SubscriptionRef.parse("sub://1/a%2Bb").nodeName);
        assertEquals("a+b", SubscriptionRef.parse("sub://1/a+b").nodeName);
    }
}
