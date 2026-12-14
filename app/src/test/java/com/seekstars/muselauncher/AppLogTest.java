package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;

/** AppLog 脱敏/轮转纯逻辑（日志在公共 Download 目录，脱敏必须严；全是假值） */
public class AppLogTest {

    @Test
    public void proxyLinksFullyRedacted() {
        String out = AppLog.redact("core failed vless://11111111-2222-3333-4444-555555555555"
                + "@example.com:443?security=reality&pbk=FakePublicKey123&sid=abcd#node");
        assertFalse(out.contains("11111111"));
        assertFalse(out.contains("FakePublicKey123"));
        assertFalse(out.contains("example.com"));
        assertTrue(out.contains("vless://[redacted]"));

        String vm = AppLog.redact("vmess://eyJ2IjoiMiIsInBzIjoiZmFrZSIsImlkIjoiMTExMTExMTEifQ==");
        assertFalse(vm.contains("eyJ2"));
        assertTrue(vm.contains("vmess://[redacted]"));
    }

    @Test
    public void userinfoRedactedHostKept() {
        String out = AppLog.redact("socks5://alice:FakePass123@203.0.113.7:1080 up");
        assertFalse(out.contains("alice"));
        assertFalse(out.contains("FakePass123"));
        assertTrue(out.contains("203.0.113.7:1080"));
        String http = AppLog.redact("http://bob:hunter2fake@proxy.example.net:8080");
        assertFalse(http.contains("hunter2fake"));
        assertTrue(http.contains("proxy.example.net:8080"));
    }

    @Test
    public void secretKeyValuesRedacted() {
        assertFalse(AppLog.redact("password=FakePass123 next").contains("FakePass123"));
        assertFalse(AppLog.redact("token: abcFakeTokenXYZ").contains("abcFakeTokenXYZ"));
        assertFalse(AppLog.redact("{\"cookie\":\"hatch_sess=FakeCookieValue\"}")
                .contains("FakeCookieValue"));
        assertFalse(AppLog.redact("hatch_sess=FakeSessionValue; other=1")
                .contains("FakeSessionValue"));
        assertFalse(AppLog.redact("api_key=FakeApiKey000").contains("FakeApiKey000"));
        assertFalse(AppLog.redact("Authorization: Bearer FakeBearerToken123")
                .contains("FakeBearerToken123"));
        assertFalse(AppLog.redact("'passwd' : 'FakeQuotedPass'").contains("FakeQuotedPass"));
    }

    @Test
    public void uuidHexAndBase64Redacted() {
        assertFalse(AppLog.redact("id 11111111-2222-3333-4444-555555555555 ok")
                .contains("11111111-2222"));
        String hex = "0123456789abcdef0123456789abcdef01234567";
        assertFalse(AppLog.redact("sha " + hex).contains(hex));
        String b64 = "Rm9vQmFyMTIzNDU2Nzg5MEFiY2REZWZHSElKS0xNTg=";
        assertFalse(AppLog.redact("blob " + b64 + " end").contains(b64));
    }

    @Test
    public void ordinaryLinesSurvive() {
        String line = "core up 127.0.0.1:1081 ver=1.7.2 plugin=my-plugin sdk=36 streak=1";
        assertEquals(line, AppLog.redact(line));
        String path = "logs at Download/MuseLauncherPlus/logs/muse-2026-12-14.txt";
        assertTrue(AppLog.redact(path).contains("Download/MuseLauncherPlus/logs"));
        assertEquals("", AppLog.redact(null));
        assertEquals("", AppLog.redact(""));
    }

    private static AppLog.LogFileInfo f(String name, long size, long mtime) {
        return new AppLog.LogFileInfo(name, size, mtime);
    }

    @Test
    public void rotationDeletesOldKeepsTodayAndRecent() {
        long now = 100L * 24 * 3600 * 1000;
        long day = 24L * 3600 * 1000;
        List<String> del = AppLog.filesToDelete(Arrays.asList(
                        f("muse-2026-12-14.txt", 1000, now),
                        f("muse-2026-12-13.log", 1000, now - day),
                        f("muse-2026-12-01.log", 1000, now - 13 * day),
                        f("muse-2026-11-20.log.txt", 1000, now - 24 * day),
                        f("notes.txt", 999999, now - 30 * day)),
                "muse-2026-12-14.txt", now, AppLog.MAX_AGE_MS, AppLog.MAX_TOTAL_BYTES);
        // 新旧扩展名都轮转；非日志不管
        assertEquals(2, del.size());
        assertTrue(del.contains("muse-2026-12-01.log"));
        assertTrue(del.contains("muse-2026-11-20.log.txt"));
    }

    @Test
    public void rotationTotalCapDeletesOldestFirstNeverToday() {
        long now = 100L * 24 * 3600 * 1000;
        long day = 24L * 3600 * 1000;
        long mb = 1024L * 1024;
        List<String> del = AppLog.filesToDelete(Arrays.asList(
                        f("muse-2026-12-14.txt", 4 * mb, now),
                        f("muse-2026-12-13.txt", 2 * mb, now - day),
                        f("muse-2026-12-12.log", 2 * mb, now - 2 * day)),
                "muse-2026-12-14.txt", now, AppLog.MAX_AGE_MS, AppLog.MAX_TOTAL_BYTES);
        assertEquals(Arrays.asList("muse-2026-12-12.log", "muse-2026-12-13.txt"), del);
        List<String> hugeToday = AppLog.filesToDelete(Arrays.asList(
                        f("muse-2026-12-14.txt", 50 * mb, now),
                        f(".pending-1797206400-muse-2026-12-14.txt", 50 * mb, now)),
                "muse-2026-12-14.txt", now, AppLog.MAX_AGE_MS, AppLog.MAX_TOTAL_BYTES);
        assertTrue(hugeToday.isEmpty()); // 今天的 pending 变体也不被轮转删
    }

    @Test
    public void fileNames() {
        long t = 1797206400000L; // 2026-12-14T00:00:00Z
        assertEquals("muse-2026-12-14.txt", AppLog.fileNameFor(t, TimeZone.getTimeZone("UTC")));
        assertEquals("muse-2026-12-13.txt",
                AppLog.fileNameFor(t, TimeZone.getTimeZone("GMT-5")));
        assertTrue(AppLog.isLogFileName("muse-2026-12-14.txt"));
        assertTrue(AppLog.isLogFileName("muse-2026-12-14.log"));
        assertTrue(AppLog.isLogFileName("muse-2026-12-14.log.txt"));
        assertTrue(AppLog.isLogFileName("muse-2026-12-14 (1).txt"));
        assertTrue(AppLog.isLogFileName(".pending-1797206400-muse-2026-12-14.log"));
        assertFalse(AppLog.isLogFileName("proxy-diag.log"));
        assertFalse(AppLog.isLogFileName("muse-2026-12-14.txt.bak"));
        assertFalse(AppLog.isLogFileName(null));
        assertEquals("muse-2026-12-14.txt",
                AppLog.canonicalLogName(".pending-1797206400-muse-2026-12-14 (2).txt"));
        assertEquals("muse-2026-12-14.log.txt",
                AppLog.canonicalLogName("muse-2026-12-14 (1).log.txt"));
        assertEquals("muse-2026-12-14.txt",
                AppLog.canonicalLogName("muse-2026-12-14.txt"));
    }
}
