package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** ProxyCrypto AES/GCM 加密/解密（内存密钥提供者，纯 JVM 测试） */
public class ProxyCryptoTest {

    @Test
    public void roundTripPreservesCredentials() throws Exception {
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        String enc = crypto.encrypt("http://user:pass@127.0.0.1:7891");
        assertTrue(ProxyCrypto.isEncrypted(enc));
        assertFalse(enc.contains("user:pass"));
        assertEquals("http://user:pass@127.0.0.1:7891", crypto.decrypt(enc));
    }

    @Test
    public void differentIvEachTime() throws Exception {
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        String a = crypto.encrypt("http://u:p@1.2.3.4:3129");
        String b = crypto.encrypt("http://u:p@1.2.3.4:3129");
        assertFalse(a.equals(b));
        assertEquals("http://u:p@1.2.3.4:3129", crypto.decrypt(a));
        assertEquals("http://u:p@1.2.3.4:3129", crypto.decrypt(b));
    }

    @Test
    public void emptyAndPlainValuesAreNotEncrypted() throws Exception {
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        assertNull(crypto.encrypt(null));
        assertNull(crypto.encrypt(""));
        assertNull(crypto.decrypt(null));
        assertNull(crypto.decrypt(""));
        assertNull(crypto.decrypt("http://127.0.0.1:7891"));
        assertFalse(ProxyCrypto.isEncrypted("http://127.0.0.1:7891"));
        assertFalse(ProxyCrypto.isEncrypted(""));
        assertFalse(ProxyCrypto.isEncrypted(null));
    }

    @Test
    public void tamperedCiphertextFailsToDecrypt() throws Exception {
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        String enc = crypto.encrypt("http://user:pass@127.0.0.1:7891");
        String tampered = enc.substring(0, enc.length() - 2) + "AA";
        assertNull(crypto.decrypt(tampered));
        assertNull(crypto.decrypt("ENC1:not-base64!!!"));
        assertNull(crypto.decrypt("ENC1:"));
    }

    @Test
    public void hasCredentialsDetection() {
        assertTrue(ProxyCrypto.hasCredentials("http://user:pass@1.2.3.4:3129"));
        assertTrue(ProxyCrypto.hasCredentials("socks5://user@127.0.0.1:1080"));
        assertFalse(ProxyCrypto.hasCredentials("http://127.0.0.1:7891"));
        assertFalse(ProxyCrypto.hasCredentials(""));
        assertFalse(ProxyCrypto.hasCredentials(null));
    }

    @Test
    public void hasCredentialsVlessVmessAlways() {
        // vmess 的 base64 没有 @，旧判定会漏掉明文落盘；vless 同理一律算
        assertTrue(ProxyCrypto.hasCredentials("vmess://eyJwbGFjZWhvbGRlciI6dHJ1ZX0="));
        assertTrue(ProxyCrypto.hasCredentials("  VMESS://eyJwbGFjZWhvbGRlciI6dHJ1ZX0=  "));
        assertTrue(ProxyCrypto.hasCredentials("vless://placeholder-id@host.example:443?security=none"));
        assertTrue(ProxyCrypto.hasCredentials("  VLESS://placeholder  "));
    }

    @Test
    public void hasCredentialsQueryAndPlainAndMalformed() {
        // 订阅 URL 的 token 常在 query 里；普通无认证代理没有 query
        assertTrue(ProxyCrypto.hasCredentials("https://example.com/sub?token=placeholder"));
        assertTrue(ProxyCrypto.hasCredentials("http://127.0.0.1:7890?x=1"));
        assertFalse(ProxyCrypto.hasCredentials("http://127.0.0.1:7890"));
        assertFalse(ProxyCrypto.hasCredentials("socks5://127.0.0.1:1080"));
        assertFalse(ProxyCrypto.hasCredentials("127.0.0.1:7890"));
        assertFalse(ProxyCrypto.hasCredentials("http://127.0.0.1:7890/?"));
        assertTrue(ProxyCrypto.hasCredentials("user:pass@127.0.0.1:7890"));
        assertFalse(ProxyCrypto.hasCredentials("   "));
        assertFalse(ProxyCrypto.hasCredentials("@"));
        assertFalse(ProxyCrypto.hasCredentials("http://@127.0.0.1:7890"));
        assertFalse(ProxyCrypto.hasCredentials("a@b://host.example"));
    }

    @Test
    public void decryptFailureLeavesAccountUsable() throws Exception {
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        assertNull(crypto.decrypt("ENC1:aGVsbG8gd29ybGQ="));
    }
}
