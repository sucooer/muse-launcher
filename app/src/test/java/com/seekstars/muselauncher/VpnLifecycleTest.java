package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/** 1.8.2 范围生效/自动启动：状态机、决策表、就绪语义、UDP DNS。合成数据。 */
public class VpnLifecycleTest {

    @Test
    public void failuresRollbackWithDistinctStage() {
        VpnLifecycle.Failure[] stages = {
                VpnLifecycle.Failure.PERMISSION_DENIED, VpnLifecycle.Failure.CORE,
                VpnLifecycle.Failure.ESTABLISH_NULL, VpnLifecycle.Failure.HEV,
                VpnLifecycle.Failure.EMPTY_LINK, VpnLifecycle.Failure.FOREGROUND};
        for (VpnLifecycle.Failure f : stages) {
            VpnLifecycle life = new VpnLifecycle();
            long gen = life.begin();
            assertTrue(life.markFailed(gen, f, "detail-" + f));
            VpnLifecycle.Snapshot s = life.snapshot();
            assertEquals(VpnLifecycle.Phase.FAILED, s.phase);
            assertEquals(f, s.failure);
            assertEquals("detail-" + f, s.detail);
            assertFalse(VpnLifecycle.scopeAfterFailedStart(false)); // 点击失败回本应用
            assertTrue(VpnLifecycle.scopeAfterFailedStart(true));   // 保存失败保留原 scope
            assertFalse(life.markUp(gen)); // 失败后不能又假 UP
        }
    }

    @Test
    public void upOnlyFromStartingAndUdpFlag() {
        VpnLifecycle life = new VpnLifecycle();
        long gen = life.begin();
        assertTrue(life.markUp(gen));
        assertFalse(life.markFailed(gen, VpnLifecycle.Failure.CORE, "late"));
        assertTrue(life.setUdpDns(gen, false));
        assertEquals(Boolean.FALSE, life.snapshot().udpDnsOk);
        assertFalse(life.setUdpDns(gen + 1, true));
    }

    @Test
    public void stopDuringStartInvalidatesGeneration() {
        VpnLifecycle life = new VpnLifecycle();
        long gen = life.begin();
        VpnLifecycle.Snapshot s = life.cancel("scope-cancel");
        assertEquals(gen, s.generation); // 等待者拿得到终态
        assertEquals(VpnLifecycle.Phase.DOWN, s.phase);
        assertEquals(VpnLifecycle.Failure.CANCELLED, s.failure);
        assertFalse(life.isStarting(gen));
        assertFalse(life.markUp(gen)); // 启动中途切回不会又建立 VPN
        long gen2 = life.begin();
        assertTrue(gen2 > gen);
        assertFalse(life.markUp(gen));
        assertTrue(life.markUp(gen2));
    }

    @Test
    public void revokeSurvivesDestroyAndBlocksResumeRelaunch() {
        VpnLifecycle life = new VpnLifecycle();
        long gen = life.begin();
        life.markUp(gen);
        life.markRevoked("system-revoke");
        assertEquals(VpnLifecycle.Phase.REVOKED, life.markDown().phase);
        assertTrue(life.wasRevoked());
        assertFalse(VpnLifecycle.shouldRelaunchOnResume(true, true, false, true, false, true));
        assertTrue(VpnLifecycle.shouldRelaunchOnResume(true, true, false, true, false, false));
        assertFalse(VpnLifecycle.shouldRelaunchOnResume(false, true, false, true, false, false));
        assertFalse(VpnLifecycle.shouldRelaunchOnResume(true, false, false, true, false, false));
        assertFalse(VpnLifecycle.shouldRelaunchOnResume(true, true, true, true, false, false));
        assertFalse(VpnLifecycle.shouldRelaunchOnResume(true, true, false, false, false, false));
        assertFalse(VpnLifecycle.shouldRelaunchOnResume(true, true, false, true, true, false));
        life.begin(); // 显式新启动解除抑制
        assertFalse(life.wasRevoked());
    }

    @Test
    public void failedReasonSurvivesDestroy() {
        VpnLifecycle life = new VpnLifecycle();
        life.markFailed(life.begin(), VpnLifecycle.Failure.HEV, "hev not running");
        assertEquals(VpnLifecycle.Phase.FAILED, life.markDown().phase);
        assertEquals(VpnLifecycle.Failure.HEV, life.snapshot().failure);
    }

    @Test
    public void autostartDecisionTable() {
        assertEquals("safe-mode", VpnLifecycle.decideAutostart(
                false, true, false, true, false, false, true).reason);
        assertEquals(VpnLifecycle.Action.START_VPN, VpnLifecycle.decideAutostart(
                true, true, false, true, false, false, true).action);
        assertEquals("vpn-already", VpnLifecycle.decideAutostart(
                true, true, false, true, true, false, true).reason);
        VpnLifecycle.Decision unauth = VpnLifecycle.decideAutostart(
                true, true, false, false, false, false, true);
        assertEquals(VpnLifecycle.Action.START_APP_CORE, unauth.action);
        assertEquals("vpn-unauthorized", unauth.reason);
        assertTrue(unauth.warnUnauthorized); // 不静默
        assertEquals("vpn-empty-global", VpnLifecycle.decideAutostart(
                true, true, true, false, false, false, true).reason);
        assertEquals(VpnLifecycle.Action.SKIP, VpnLifecycle.decideAutostart(
                true, true, true, false, false, true, false).action);
        assertEquals(VpnLifecycle.Action.NO_CORE, VpnLifecycle.decideAutostart(
                true, false, true, false, false, false, false).action);
        assertEquals("app", VpnLifecycle.decideAutostart(
                true, false, false, false, false, false, true).reason);
        assertEquals(VpnLifecycle.Action.SKIP, VpnLifecycle.decideAutostart(
                true, false, true, false, false, true, false).action);
    }

    @Test
    public void scopeAndSourcesDoNotClobberEachOther() throws Exception {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        ProxyCrypto crypto = new ProxyCrypto(new ProxyCrypto.MemoryKeyProvider());
        AccountsStore store = new AccountsStore(kv, crypto);
        String manual = "vless://00000000-0000-0000-0000-000000000000@example.invalid:443?security=tls#m";
        String ref = SubscriptionRef.encode(7, "合成 01");
        store.setGlobalProxySources(ProxySources.of(manual, ref, ProxySources.SUBSCRIPTION));
        store.setGlobalProxyVpn(true);
        assertEquals(ProxySources.of(manual, ref, ProxySources.SUBSCRIPTION),
                new AccountsStore(kv, crypto).getGlobalProxySources());
        store.setGlobalProxySources(ProxySources.of(manual, ref, ProxySources.MANUAL));
        assertTrue(store.isGlobalProxyVpn());
        store.setGlobalProxyVpn(false);
        assertEquals(manual, store.getGlobalProxy());
        assertEquals(ref, store.getGlobalProxySources().subscription);
    }

    @Test
    public void coreReadyIsNotProcessAlive() {
        String link = "socks5://127.0.0.1:1080";
        assertFalse(ProxyCore.isReady(link, null, true));       // 半就绪：spawn 了没选节点
        assertFalse(ProxyCore.isReady(link, "other", true));
        assertFalse(ProxyCore.isReady(link, link, false));
        assertFalse(ProxyCore.isReady("", "", true));
        assertFalse(ProxyCore.isReady(null, link, true));
        assertTrue(ProxyCore.isReady(" " + link + " ", link, true));
    }

    @Test
    public void halfReadyStaysPendingThenReloadsOnce() {
        String link = "socks5://127.0.0.1:1080";
        boolean coreReady = ProxyCore.isReady(link, null, true); // 旧 isRunning 会是 true
        StartupReloadPolicy p = new StartupReloadPolicy("https://example.invalid/", true, coreReady);
        assertTrue(p.isPending());
        p.onMainFrameError(); // ERR_TIMED_OUT
        assertTrue(p.isPending());
        assertEquals("https://example.invalid/", p.consumeReloadOnCoreReady());
        assertNull(p.consumeReloadOnCoreReady());
    }

    @Test
    public void coreLocalPortHasNoDirectFallback() {
        assertFalse(ProxyHelper.allowsDirectFallback(ProxyCore.LOCAL_PROXY));
        assertTrue(ProxyHelper.allowsDirectFallback("http://127.0.0.1:7890")); // 旧无认证直连代理
        assertTrue(ProxyHelper.allowsDirectFallback("socks5://127.0.0.1:1080"));
    }

    @Test
    public void hevConfigPointsAtMixedPortWithUdpAndV6() {
        String y = GlobalProxyVpnService.hevConfig(1500, ProxyCore.MIXED_PORT);
        assertTrue(y.contains("port: 1081"));
        assertTrue(y.contains("udp: 'udp'"));
        assertTrue(y.contains("ipv6: 'fc00::1'"));
        assertTrue(y.contains("address: 127.0.0.1"));
        // IPv6 一致性：TUN 收 ::/0 + mihomo ipv6:false 立即断（合成真测 0ms）
        assertTrue(MihomoConfig.configYaml("s", 1081, 19090).contains("ipv6: false"));
    }

    @Test
    public void dnsAndSocksUdpHelpers() {
        byte[] q = SocksUdpDnsCheck.dnsQuery(0x1234, "example.com");
        assertEquals(0x12, q[0] & 0xFF);
        assertFalse(SocksUdpDnsCheck.isDnsResponse(q, 0, q.length, 0x1234)); // QR=0
        byte[] r = q.clone(); r[2] = (byte) 0x81; r[3] = (byte) 0x80;
        assertTrue(SocksUdpDnsCheck.isDnsResponse(r, 0, r.length, 0x1234));
        assertFalse(SocksUdpDnsCheck.isDnsResponse(r, 0, r.length, 0x9999));
        byte[] dg = SocksUdpDnsCheck.socksUdpDatagram("1.1.1.1", 53, q);
        assertEquals(10, SocksUdpDnsCheck.socksUdpHeaderLength(dg, dg.length));
        dg[2] = 1;
        assertEquals(-1, SocksUdpDnsCheck.socksUdpHeaderLength(dg, dg.length));
    }

    /** 本地假 SOCKS5（UDP associate + 中继到假 DNS），真走一遍自检路径。 */
    @Test
    public void socksUdpDnsCheckAgainstFakeServer() throws Exception {
        DatagramSocket dns = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        DatagramSocket relay = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"));
        ServerSocket tcp = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        Thread dnsT = new Thread(() -> {
            try {
                byte[] buf = new byte[512];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                dns.receive(p);
                byte[] r = java.util.Arrays.copyOf(buf, p.getLength());
                r[2] = (byte) 0x81; r[3] = (byte) 0x80;
                dns.send(new DatagramPacket(r, r.length, p.getAddress(), p.getPort()));
            } catch (Exception ignored) {}
        });
        Thread relayT = new Thread(() -> {
            try {
                byte[] buf = new byte[512];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                relay.receive(p);
                int hdr = SocksUdpDnsCheck.socksUdpHeaderLength(buf, p.getLength());
                byte[] payload = java.util.Arrays.copyOfRange(buf, hdr, p.getLength());
                DatagramSocket out = new DatagramSocket();
                out.send(new DatagramPacket(payload, payload.length,
                        InetAddress.getByName("127.0.0.1"), dns.getLocalPort()));
                byte[] rb = new byte[512];
                DatagramPacket rp = new DatagramPacket(rb, rb.length);
                out.receive(rp);
                byte[] dg = SocksUdpDnsCheck.socksUdpDatagram("127.0.0.1", dns.getLocalPort(),
                        java.util.Arrays.copyOf(rb, rp.getLength()));
                relay.send(new DatagramPacket(dg, dg.length, p.getAddress(), p.getPort()));
                out.close();
            } catch (Exception ignored) {}
        });
        Thread tcpT = new Thread(() -> {
            try (Socket c = tcp.accept()) {
                InputStream in = c.getInputStream();
                OutputStream o = c.getOutputStream();
                byte[] b = new byte[16];
                in.read(b, 0, 3);
                o.write(new byte[]{0x05, 0x00}); o.flush();
                in.read(b, 0, 10);
                int port = relay.getLocalPort();
                o.write(new byte[]{0x05, 0x00, 0x00, 0x01, 127, 0, 0, 1,
                        (byte) (port >> 8), (byte) port});
                o.flush();
                Thread.sleep(3000);
            } catch (Exception ignored) {}
        });
        dnsT.setDaemon(true); relayT.setDaemon(true); tcpT.setDaemon(true);
        dnsT.start(); relayT.start(); tcpT.start();
        try {
            SocksUdpDnsCheck.Result r = SocksUdpDnsCheck.check("127.0.0.1",
                    tcp.getLocalPort(), "127.0.0.1", dns.getLocalPort(), "example.com", 3000);
            assertTrue("stage=" + r.stage, r.ok);
            SocksUdpDnsCheck.Result dead = SocksUdpDnsCheck.check("127.0.0.1",
                    tcp.getLocalPort() == 1 ? 2 : 1, "127.0.0.1", 53, "example.com", 500);
            assertFalse(dead.ok);
        } finally {
            dns.close(); relay.close(); tcp.close();
        }
    }
}
