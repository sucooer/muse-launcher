package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** ProxyCore 纯逻辑：核心输出脱敏（日志在公共目录，极严）、尾部缓冲、等待/失败原因。 */
public class ProxyCoreTest {

    @Test
    public void redactKeepsDiagnosticInfo() {
        String line = "Failed to start: app/proxyman/inbound: failed to listen TCP on 1081"
                + " > listen tcp 127.0.0.1:1081: bind: address already in use";
        String out = ProxyCore.redactCoreLine(line);
        assertTrue(out.contains("127.0.0.1:1081"));
        assertTrue(out.contains("address already in use"));
        assertTrue(out.contains("failed to listen"));
        String ok = ProxyCore.redactCoreLine(
                "2026/12/14 01:06:56.359093 [Warning] core: Xray 26.11.9 started");
        assertTrue(ok.contains("[Warning] core: Xray 26.11.9 started"));
    }

    @Test
    public void redactStripsSecrets() {
        String uuid = "11111111-2222-3333-4444-555555555555";
        assertFalse(ProxyCore.redactCoreLine("user " + uuid + " rejected").contains(uuid));

        String userinfo = ProxyCore.redactCoreLine(
                "dial socks5://fakeuser:fakepass123@203.0.113.10:1080 failed");
        assertFalse(userinfo.contains("fakeuser"));
        assertFalse(userinfo.contains("fakepass123"));
        assertTrue(userinfo.contains("203.0.113.10:1080"));

        String vless = ProxyCore.redactCoreLine(
                "bad vless://" + uuid + "@example.com:443?pbk=FAKEPBK123456&sid=abcd#x");
        assertFalse(vless.contains(uuid));
        assertFalse(vless.contains("FAKEPBK123456"));

        String json = ProxyCore.redactCoreLine("{\"id\": \"" + uuid
                + "\", \"pass\": \"fakepass123\", \"publicKey\": \"FAKEKEY123456789\"}");
        assertFalse(json.contains(uuid));
        assertFalse(json.contains("fakepass123"));
        assertFalse(json.contains("FAKEKEY123456789"));

        assertFalse(ProxyCore.redactCoreLine("pass=fakepass123 token: FAKETOKEN99")
                .contains("fakepass123"));
        assertFalse(ProxyCore.redactCoreLine("pass=fakepass123 token: FAKETOKEN99")
                .contains("FAKETOKEN99"));

        String b64 = "RkFLRV9CQVNFRDY0X1NFQ1JFVF8xMjM0NTY3ODkw";
        assertFalse(ProxyCore.redactCoreLine("payload " + b64 + " end").contains(b64));

        assertFalse(ProxyCore.redactCoreLine("GET https://example.com/x?key=fakesecret99")
                .contains("fakesecret99"));
        assertEquals("", ProxyCore.redactCoreLine(null));
        // mihomo 转换失败会整条回显链接；全部核心协议 + 控制器 Bearer 都要盖住
        for (String scheme : new String[]{"ss", "ssr", "trojan", "hysteria", "hysteria2",
                "hy2", "tuic", "anytls", "vmess"}) {
            String out = ProxyCore.redactCoreLine(
                    "level=warning msg=\"error:bad line:" + scheme + "://fakepass123@h:443?x=1\"");
            assertFalse(scheme, out.contains("fakepass123"));
        }
        assertFalse(ProxyCore.redactCoreLine("Authorization: Bearer fakesecret99")
                .contains("fakesecret99"));
        assertFalse(ProxyCore.redactCoreLine("secret: fakesecret99").contains("fakesecret99"));
    }

    @Test
    public void subscriptionErrorsReadable() {
        assertNull(ProxyCore.subscriptionError(SubscriptionStore.RefStatus.OK));
        assertNull(ProxyCore.subscriptionError(SubscriptionStore.RefStatus.NOT_SUBSCRIPTION));
        assertTrue(ProxyCore.subscriptionError(SubscriptionStore.RefStatus.MALFORMED).contains("重新选择"));
        assertTrue(ProxyCore.subscriptionError(SubscriptionStore.RefStatus.SUBSCRIPTION_MISSING).contains("已删除"));
        assertTrue(ProxyCore.subscriptionError(SubscriptionStore.RefStatus.NO_CACHE).contains("更新订阅"));
        assertTrue(ProxyCore.subscriptionError(SubscriptionStore.RefStatus.NODE_MISSING).contains("已不存在"));
    }

    @Test
    public void outputTailCapsAndTruncates() {
        ProxyCore.OutputTail tail = new ProxyCore.OutputTail(3);
        for (int i = 0; i < 5; i++) tail.add("line" + i);
        assertEquals(Arrays.asList("line2", "line3", "line4"), tail.snapshot());

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 500; i++) sb.append('x');
        tail.add(sb.toString());
        // 每行上限 1000（旧 240 会截掉 Failed 长行的关键尾部），500 字符原样保留
        assertEquals(500, tail.snapshot().get(2).length());

        ProxyCore.OutputTail t2 = new ProxyCore.OutputTail(40);
        t2.add("first");
        t2.add("last-error");
        String joined = t2.joined(10);
        assertEquals(10, joined.length());
        assertEquals("last-error", joined);
        assertTrue(t2.joined(600).contains("first"));
    }

    @Test
    public void waitUntilReadyTimeoutAborted() {
        assertTrue(ProxyCore.waitUntil(1000, 10, () -> true, () -> false));

        AtomicInteger n = new AtomicInteger();
        assertTrue(ProxyCore.waitUntil(2000, 10,
                () -> n.incrementAndGet() >= 3, () -> false));

        long start = System.currentTimeMillis();
        assertFalse(ProxyCore.waitUntil(150, 20, () -> false, () -> false));
        assertTrue(System.currentTimeMillis() - start >= 150);

        // 进程提前退出/请求作废时立即结束，不等满超时
        start = System.currentTimeMillis();
        assertFalse(ProxyCore.waitUntil(15000, 20, () -> false, () -> true));
        assertTrue(System.currentTimeMillis() - start < 2000);
    }

    @Test
    public void failureSummaryReadable() {
        assertTrue(ProxyCore.failureSummary(null, false, Arrays.asList(1081, 19090))
                .contains("1081/19090"));
        assertTrue(ProxyCore.failureSummary(null, false, Arrays.asList(1081))
                .contains("被其他应用占用"));
        assertTrue(ProxyCore.failureSummary(255, false, new ArrayList<>())
                .contains("exit=255"));
        assertTrue(ProxyCore.failureSummary(null, true, new ArrayList<>()).contains("超时"));
        // 端口被占优先于退出码
        assertTrue(ProxyCore.failureSummary(255, false, Arrays.asList(1081))
                .contains("1081"));
    }
    @Test
    public void failurePrefersFailedLineTail() throws Exception {
        ProxyCore.OutputTail tail = new ProxyCore.OutputTail(50);
        tail.add("Xray 1.8.0 (A unified platform for building proxy servers)");
        tail.add("WARNING: vless without TLS is deprecated");
        String reason = "vless without TLS or other encryption is prohibited unless the server address is a private IP or domain";
        StringBuilder sb = new StringBuilder();
        sb.append("Failed to start: main: failed to load config files: [config.json] > ");
        while (sb.length() < 300) sb.append("padding-");
        sb.append(reason);
        tail.add(sb.toString());
        String f = tail.failure(600);
        assertTrue(f.contains(reason));
        assertFalse(f.contains("A unified platform"));
    }

    @Test
    public void failureFallsBackToErrorLine() throws Exception {
        ProxyCore.OutputTail tail = new ProxyCore.OutputTail(50);
        tail.add("Xray 1.8.0 (A unified platform for building proxy servers)");
        tail.add("some error: dial tcp: connection refused");
        String f = tail.failure(600);
        assertTrue(f.contains("connection refused"));
        assertFalse(f.contains("A unified platform"));
    }

    @Test
    public void failureFallsBackToJoined() throws Exception {
        ProxyCore.OutputTail tail = new ProxyCore.OutputTail(50);
        tail.add("line one");
        tail.add("line two");
        String f = tail.failure(600);
        assertEquals(tail.joined(600), f);
    }

    @Test
    public void failurePicksLastFailedLine() throws Exception {
        ProxyCore.OutputTail tail = new ProxyCore.OutputTail(50);
        tail.add("Failed to start: first reason");
        tail.add("Failed to start: second reason");
        String f = tail.failure(600);
        assertTrue(f.contains("second reason"));
        assertFalse(f.contains("first reason"));
    }

    @Test
    public void outputTailKeepsLongLineTail() throws Exception {
        ProxyCore.OutputTail tail = new ProxyCore.OutputTail(50);
        StringBuilder sb = new StringBuilder();
        while (sb.length() < 1200) sb.append("x");
        sb.append("TAIL_MARKER");
        tail.add(sb.toString());
        java.util.List<String> snap = tail.snapshot();
        assertEquals(1, snap.size());
        String line = snap.get(0);
        assertEquals(1000, line.length());
        assertTrue(line.endsWith("TAIL_MARKER"));
    }

    // ---------- ProxyStartSingleflight（纯逻辑，与核心实现无关） ----------

    @Test
    public void singleflightSameTargetJoinsWithoutSuperseding() {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        ProxyStartSingleflight.Claim a = sf.claim("cfg-a", () -> false);
        ProxyStartSingleflight.Claim b = sf.claim("cfg-a", () -> false);
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER, a.kind);
        assertEquals(ProxyStartSingleflight.Claim.Kind.JOINED, b.kind);
        assertSame(a.flight, b.flight);
        // 合并不递增代次：owner 仍是 current，不会被自己人取代
        assertTrue(sf.isCurrent(a.flight));
        assertTrue(sf.isLatestGeneration(a.flight.generation));
    }

    @Test
    public void singleflightWaitersShareOneStartResult() throws Exception {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        AtomicInteger starts = new AtomicInteger();
        ProxyStartSingleflight.Claim owner = sf.claim("cfg-a", () -> false);
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER, owner.kind);
        starts.incrementAndGet(); // 只有 owner 真启动

        CountDownLatch joined = new CountDownLatch(2);
        AtomicReference<String> r1 = new AtomicReference<>("unset");
        AtomicReference<String> r2 = new AtomicReference<>("unset");
        Thread w1 = new Thread(() -> {
            ProxyStartSingleflight.Claim c = sf.claim("cfg-a", () -> false);
            joined.countDown();
            r1.set(c.flight.awaitResult());
        });
        Thread w2 = new Thread(() -> {
            ProxyStartSingleflight.Claim c = sf.claim("cfg-a", () -> false);
            joined.countDown();
            r2.set(c.flight.awaitResult());
        });
        w1.start();
        w2.start();
        assertTrue(joined.await(2, TimeUnit.SECONDS));
        sf.complete(owner.flight, null); // 启动成功
        w1.join(2000);
        w2.join(2000);
        assertFalse(w1.isAlive());
        assertFalse(w2.isAlive());
        assertNull(r1.get());
        assertNull(r2.get());
        assertEquals(1, starts.get());
    }

    @Test
    public void singleflightDifferentTargetSupersedes() {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        ProxyStartSingleflight.Claim a = sf.claim("cfg-a", () -> false);
        ProxyStartSingleflight.Claim aWaiter = sf.claim("cfg-a", () -> false);
        ProxyStartSingleflight.Claim b = sf.claim("cfg-b", () -> false);
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER, b.kind);
        assertFalse(sf.isCurrent(a.flight));
        assertTrue(sf.isCurrent(b.flight));
        // 旧 owner 发现被取代后以固定文案完成；它的等待者可区分，
        // 且旧 complete 不能清掉更新的 current
        sf.complete(a.flight, ProxyStartSingleflight.SUPERSEDED_ERROR);
        assertTrue(ProxyStartSingleflight.isSuperseded(aWaiter.flight.awaitResult()));
        assertTrue(sf.isCurrent(b.flight));
        assertFalse(sf.isLatestGeneration(a.flight.generation));
    }

    @Test
    public void singleflightFailureSharedThenRetryable() {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        ProxyStartSingleflight.Claim a = sf.claim("cfg-a", () -> false);
        ProxyStartSingleflight.Claim waiter = sf.claim("cfg-a", () -> false);
        sf.complete(a.flight, "核心启动超时");
        assertEquals("核心启动超时", waiter.flight.awaitResult());
        assertFalse(sf.isCurrent(a.flight));
        // 失败清 in-flight：下一次同配置是新 owner，能重试
        ProxyStartSingleflight.Claim again = sf.claim("cfg-a", () -> false);
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER, again.kind);
        assertTrue(sf.isCurrent(again.flight));
    }

    @Test
    public void singleflightStopArbitration() {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        ProxyStartSingleflight.Claim a = sf.claim("cfg-a", () -> false);
        long stopGen = sf.requestStop();
        assertFalse(sf.isCurrent(a.flight));
        assertTrue(sf.isStopCurrent(stopGen));
        // pending stop 期间同配置：旧核心就算还活着也不能走快捷，必须排队重启动
        ProxyStartSingleflight.Claim b = sf.claim("cfg-a", () -> true);
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER, b.kind);
        // 新启动之后旧 stop 不再 current，拿到工作锁会跳过、不杀新核心
        assertFalse(sf.isStopCurrent(stopGen));
        long stop2 = sf.requestStop();
        sf.finishStop(stopGen); // 旧 stop 收尾不能清掉更新的 stop
        assertTrue(sf.isStopCurrent(stop2));
        sf.finishStop(stop2);
        assertFalse(sf.isStopCurrent(stop2));
    }

    @Test
    public void singleflightAlreadyRunningOnlyWhenQuiet() {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        assertEquals(ProxyStartSingleflight.Claim.Kind.ALREADY_RUNNING,
                sf.claim("cfg-a", () -> true).kind);
        ProxyStartSingleflight.Claim own = sf.claim("cfg-b", () -> false);
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER, own.kind);
        // 有不同 in-flight 时旧核心活着也不能快捷（马上要被换掉）
        assertEquals(ProxyStartSingleflight.Claim.Kind.OWNER,
                sf.claim("cfg-a", () -> true).kind);
    }

    @Test
    public void isSupersededExactMatchOnly() {
        assertTrue(ProxyStartSingleflight.isSuperseded(ProxyStartSingleflight.SUPERSEDED_ERROR));
        assertFalse(ProxyStartSingleflight.isSuperseded(null));
        assertFalse(ProxyStartSingleflight.isSuperseded("核心启动超时"));
        assertFalse(ProxyStartSingleflight.isSuperseded(
                "失败：" + ProxyStartSingleflight.SUPERSEDED_ERROR));
        assertFalse(ProxyStartSingleflight.isSuperseded(
                ProxyStartSingleflight.SUPERSEDED_ERROR + "。"));
    }

    @Test
    public void singleflightAwaitInterruptedStillGetsResult() throws Exception {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        ProxyStartSingleflight.Claim a = sf.claim("cfg-a", () -> false);
        CountDownLatch started = new CountDownLatch(1);
        AtomicReference<String> got = new AtomicReference<>("unset");
        AtomicBoolean interruptKept = new AtomicBoolean();
        Thread waiter = new Thread(() -> {
            started.countDown();
            got.set(a.flight.awaitResult());
            interruptKept.set(Thread.currentThread().isInterrupted());
        });
        waiter.start();
        assertTrue(started.await(2, TimeUnit.SECONDS));
        waiter.interrupt();
        sf.complete(a.flight, "boom");
        waiter.join(2000);
        assertFalse(waiter.isAlive());
        assertEquals("boom", got.get());
        assertTrue(interruptKept.get());
    }

    @Test
    public void singleflightCompleteOnlyOnce() {
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        ProxyStartSingleflight.Claim a = sf.claim("cfg-a", () -> false);
        sf.complete(a.flight, "first");
        sf.complete(a.flight, "second");
        assertEquals("first", a.flight.awaitResult());
    }

    @Test
    public void subscriptionRefreshTargetMatching() {
        String ref = SubscriptionRef.encode(7, "香港 01");
        assertTrue(ProxyCore.isSubscriptionTarget(ref, 7));
        assertFalse(ProxyCore.isSubscriptionTarget(ref, 8));
        assertFalse(ProxyCore.isSubscriptionTarget("sub://broken", 7));
        assertFalse(ProxyCore.isSubscriptionTarget("vless://x@example.com:443", 7));
        assertFalse(ProxyCore.isSubscriptionTarget(null, 7));
        ProxyStartSingleflight sf = new ProxyStartSingleflight();
        assertNull(sf.currentTarget());
        ProxyStartSingleflight.Claim a = sf.claim(ref, () -> false);
        assertEquals(ref, sf.currentTarget());
        sf.complete(a.flight, null);
        assertNull(sf.currentTarget());
    }
}
