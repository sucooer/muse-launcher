package com.seekstars.muselauncher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import hev.htproxy.TProxyService;

/**
 * 全手机 VPN/TUN：VpnService 收包 -> hev-socks5-tunnel -> 核心 mixed 口。
 * 本应用自身排除在 VPN 外（核心出站不能回环），应用内仍走本机 mixed 口。
 * DNS 指向 1.1.1.1，查询包进 TUN 经代理出去。
 *
 * 1.8.2：真实状态回传（VpnLifecycle）。start() 先占代次并置 STARTING，
 * 只有 TUN establish + hev 真跑起来才 UP；失败带阶段（空链接/核心/
 * establish null/hev/前台）回调，UI 不再假装运行中。停止/撤销使进行中
 * 的代次失效，启动线程每步复查，启动中途切回不会又建立 VPN。
 *
 * IPv6 取舍（合成 mihomo v1.19.35 实测）：TUN 收 ::/0 且 mihomo
 * ipv6:false 时，v6 目标被核心以 "ip version error" 立即断开（0ms），
 * 既不直连泄漏、也不长时间超时，应用快速回落 IPv4；去掉 v6 路由会
 * 泄漏，ipv6:true 则 v4-only 节点要等出站失败。故保留两者并在此写明。
 */
public class GlobalProxyVpnService extends VpnService {

    public static final String ACTION_STOP = "io.muselauncher.plus.VPN_STOP";
    private static final String EXTRA_GEN = "vpn_gen";
    private static final String EXTRA_WHY = "vpn_why";
    static final int MTU = 1500;
    static final String DNS_SERVER = "1.1.1.1";

    public interface Listener {
        void onVpnState(VpnLifecycle.Snapshot s);
    }

    private static final VpnLifecycle LIFE = new VpnLifecycle();
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();
    private static final Map<Long, List<Listener>> PENDING = new HashMap<>();
    private static final Object START_LOCK = new Object();

    private final Object tunLock = new Object();
    private ParcelFileDescriptor tun;
    private long tunGen;

    public static VpnLifecycle.Snapshot snapshot() { return LIFE.snapshot(); }
    public static boolean isRunning() { return LIFE.snapshot().phase == VpnLifecycle.Phase.UP; }
    public static boolean isRunningOrStarting() {
        VpnLifecycle.Phase p = LIFE.snapshot().phase;
        return p == VpnLifecycle.Phase.UP || p == VpnLifecycle.Phase.STARTING;
    }
    public static boolean wasRevokedInProcess() { return LIFE.wasRevoked(); }
    public static void addListener(Listener l) { if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l); }
    public static void removeListener(Listener l) { LISTENERS.remove(l); }

    /**
     * 请求启动（已在 STARTING 则合并到同代次；UP 时显式调用 = 重建，
     * 如改了节点保存）。onTerminal 在该代次 UP/FAILED/DOWN/REVOKED 时
     * 回调一次（任意线程，UI 调用方自己切线程）。
     */
    public static long start(Context ctx, String why, Listener onTerminal) {
        long gen;
        boolean joined;
        synchronized (START_LOCK) {
            VpnLifecycle.Snapshot cur = LIFE.snapshot();
            joined = cur.phase == VpnLifecycle.Phase.STARTING;
            gen = joined ? cur.generation : LIFE.begin();
            if (onTerminal != null) {
                synchronized (PENDING) {
                    PENDING.computeIfAbsent(gen, k -> new ArrayList<>()).add(onTerminal);
                }
            }
        }
        ProxyCore.diag("vpn start requested why=" + why + " gen=" + gen + (joined ? " joined" : ""));
        if (joined) return gen;
        notifyState(LIFE.snapshot());
        try {
            Intent i = new Intent(ctx, GlobalProxyVpnService.class);
            i.putExtra(EXTRA_GEN, gen);
            i.putExtra(EXTRA_WHY, why);
            ctx.startService(i);
        } catch (Throwable e) {
            ProxyCore.diag("vpn startService failed gen=" + gen + " " + e.getClass().getSimpleName());
            if (LIFE.markFailed(gen, VpnLifecycle.Failure.UNKNOWN, e.getClass().getSimpleName())) {
                notifyState(LIFE.snapshot());
            }
        }
        return gen;
    }

    public static void stop(Context ctx) { stop(ctx, "stop"); }

    /** 立即使进行中的代次失效再发停止命令，启动中途也能停。 */
    public static void stop(Context ctx, String why) {
        VpnLifecycle.Snapshot s = LIFE.cancel(why);
        ProxyCore.diag("vpn stop requested why=" + why + " gen=" + s.generation + " phase=" + s.phase);
        notifyState(s);
        try {
            Intent i = new Intent(ctx, GlobalProxyVpnService.class);
            i.setAction(ACTION_STOP);
            ctx.startService(i);
        } catch (Throwable e) {
            ProxyCore.diag("vpn stopService failed " + e.getClass().getSimpleName());
        }
    }

    private static void notifyState(VpnLifecycle.Snapshot s) {
        for (Listener l : LISTENERS) {
            try { l.onVpnState(s); } catch (Throwable ignored) {}
        }
        if (!s.isTerminalStart()) return;
        List<Listener> waiters;
        synchronized (PENDING) { waiters = PENDING.remove(s.generation); }
        if (waiters != null) {
            for (Listener l : waiters) {
                try { l.onVpnState(s); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            // 静态 stop() 已取消代次；直接收到命令时也取消（REVOKED 保留）
            notifyState(LIFE.cancel("stop-command"));
            cleanupTun("stop");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        long gen = intent == null ? 0L : intent.getLongExtra(EXTRA_GEN, 0L);
        String why = intent == null ? "sticky-restart" : intent.getStringExtra(EXTRA_WHY);
        if (gen == 0L) {
            // 系统 STICKY 重拉：只有落盘 scope=true 且链接非空才真重启
            AccountsStore store = new AccountsStore(this);
            if (!store.isGlobalProxyVpn() || store.getGlobalProxy().trim().isEmpty()) {
                ProxyCore.diag("vpn sticky restart skipped scope=" + store.isGlobalProxyVpn()
                        + " linkEmpty=" + store.getGlobalProxy().trim().isEmpty());
                stopSelf();
                return START_NOT_STICKY;
            }
            synchronized (START_LOCK) {
                gen = LIFE.snapshot().phase == VpnLifecycle.Phase.STARTING
                        ? LIFE.snapshot().generation : LIFE.begin();
            }
            ProxyCore.diag("vpn sticky restart gen=" + gen);
            notifyState(LIFE.snapshot());
        }
        if (!LIFE.isStarting(gen)) {
            ProxyCore.diag("vpn start command stale gen=" + gen + " state=" + LIFE.snapshot());
            return START_NOT_STICKY;
        }
        // 立即前台再等核心（最长 15s）：旧代码核心起来后才 startForeground
        try {
            startForegroundWithNotification(false);
        } catch (Throwable e) {
            ProxyCore.diag("vpn foreground failed gen=" + gen + " " + e.getClass().getSimpleName());
            fail(gen, VpnLifecycle.Failure.FOREGROUND, e.getClass().getSimpleName());
            return START_NOT_STICKY;
        }
        final long g = gen;
        final String w = why == null ? "?" : why;
        Thread t = new Thread(() -> startVpn(g, w), "vpn-start");
        t.setDaemon(true);
        t.start();
        return START_STICKY;
    }

    private void startVpn(long gen, String why) {
        VpnLifecycle.Failure stage = VpnLifecycle.Failure.UNKNOWN;
        try {
            ProxyCore.init(this);
            String link = new AccountsStore(this).getGlobalProxy();
            if (link.trim().isEmpty()) {
                ProxyCore.diag("vpn failed gen=" + gen + " stage=EMPTY_LINK why=" + why);
                fail(gen, VpnLifecycle.Failure.EMPTY_LINK, "");
                return;
            }
            stage = VpnLifecycle.Failure.CORE;
            ProxyCore.diag("vpn core ensure gen=" + gen + " why=" + why + " " + ProxyLink.redacted(link));
            String err = ProxyCore.ensure(link);
            if (!LIFE.isStarting(gen)) {
                ProxyCore.diag("vpn start cancelled after core gen=" + gen);
                return;
            }
            if (err != null) {
                ProxyCore.diag("vpn failed gen=" + gen + " stage=CORE: " + err);
                fail(gen, VpnLifecycle.Failure.CORE, err);
                return;
            }
            stage = VpnLifecycle.Failure.ESTABLISH_NULL;
            synchronized (tunLock) {
                if (!LIFE.isStarting(gen)) return;
                cleanupTunLocked("restart");
                Builder b = new Builder()
                        .setSession("Muse Launcher")
                        .setMtu(MTU)
                        .addAddress("198.18.0.1", 32)
                        .addRoute("0.0.0.0", 0)
                        .addAddress("fc00::1", 128)
                        .addRoute("::", 0) // v6 fail-closed，见类注释
                        .addDnsServer(DNS_SERVER)
                        .setBlocking(false);
                b.addDisallowedApplication(getPackageName());
                tun = b.establish();
                tunGen = gen;
            }
            if (tun == null) {
                ProxyCore.diag("vpn failed gen=" + gen + " stage=ESTABLISH_NULL");
                fail(gen, VpnLifecycle.Failure.ESTABLISH_NULL, "");
                return;
            }
            ProxyCore.diag("vpn tun established gen=" + gen);
            stage = VpnLifecycle.Failure.HEV;
            File cfg = writeHevConfig();
            if (!TProxyService.TProxyStartService(cfg.getAbsolutePath(), tun.getFd())) {
                ProxyCore.diag("vpn failed gen=" + gen + " stage=HEV hev-start-false");
                fail(gen, VpnLifecycle.Failure.HEV, "hev start returned false");
                return;
            }
            boolean up = false;
            for (int i = 0; i < 40; i++) {
                if (!LIFE.isStarting(gen)) {
                    ProxyCore.diag("vpn start cancelled during hev gen=" + gen);
                    cleanupTunIfGen(gen);
                    return;
                }
                if (TProxyService.TProxyIsRunning()) { up = true; break; }
                Thread.sleep(50);
            }
            if (!up) {
                ProxyCore.diag("vpn failed gen=" + gen + " stage=HEV hev-not-running");
                fail(gen, VpnLifecycle.Failure.HEV, "hev not running");
                return;
            }
            if (!LIFE.markUp(gen)) {
                ProxyCore.diag("vpn start cancelled before up gen=" + gen);
                cleanupTunIfGen(gen);
                return;
            }
            ProxyCore.diag("vpn up gen=" + gen + " why=" + why + " " + ProxyLink.redacted(link)
                    + " nodeUdp=" + ProxyCore.selectedNodeUdp());
            try { startForegroundWithNotification(true); } catch (Throwable ignored) {}
            notifyState(LIFE.snapshot());
            udpDnsSelfCheck(gen);
        } catch (Throwable e) {
            // Throwable：hev native UnsatisfiedLinkError 不能留已 establish 的 TUN 无人转发
            ProxyCore.diag("vpn failed gen=" + gen + " stage=" + stage + " " + e.getClass().getSimpleName());
            fail(gen, stage, e.getClass().getSimpleName());
        }
    }

    /**
     * VPN 起来后经 SOCKS5 UDP 真查一次 DNS。节点 UDP 不通时全手机 DNS
     * 会全灭（override udp:true 会掩盖节点真实能力），必须明确报出来；
     * 但不自动关 VPN——TCP 可能仍可用，关掉反而泄漏直连，决定权给用户。
     */
    private void udpDnsSelfCheck(long gen) {
        Thread t = new Thread(() -> {
            SocksUdpDnsCheck.Result r = SocksUdpDnsCheck.check("127.0.0.1",
                    ProxyCore.MIXED_PORT, DNS_SERVER, 53, "example.com", 4000);
            ProxyCore.diag("vpn udp-dns gen=" + gen + " ok=" + r.ok + " stage=" + r.stage
                    + " ms=" + r.ms + " nodeUdp=" + ProxyCore.selectedNodeUdp());
            if (LIFE.setUdpDns(gen, r.ok)) notifyState(LIFE.snapshot());
        }, "vpn-udp-dns");
        t.setDaemon(true);
        t.start();
    }

    private void fail(long gen, VpnLifecycle.Failure f, String detail) {
        cleanupTunIfGen(gen);
        if (LIFE.markFailed(gen, f, detail)) notifyState(LIFE.snapshot());
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    static String hevConfig(int mtu, int port) {
        return "tunnel:\n"
                + "  mtu: " + mtu + "\n"
                + "  ipv4: 198.18.0.1\n"
                + "  ipv6: 'fc00::1'\n"
                + "  icmp: 'off'\n"
                + "socks5:\n"
                + "  port: " + port + "\n"
                + "  address: 127.0.0.1\n"
                + "  udp: 'udp'\n"
                + "misc:\n"
                + "  log-level: warn\n";
    }

    private File writeHevConfig() throws Exception {
        File dir = new File(getFilesDir(), "proxy");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File cfg = new File(dir, "hev.yml");
        try (FileOutputStream out = new FileOutputStream(cfg)) {
            out.write(hevConfig(MTU, ProxyCore.MIXED_PORT).getBytes(StandardCharsets.UTF_8));
        }
        return cfg;
    }

    private void startForegroundWithNotification(boolean up) {
        String channelId = "global_proxy_vpn";
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "全局代理 VPN", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, channelId)
                .setContentTitle(up ? "全局代理 VPN 运行中" : "全局代理 VPN 启动中")
                .setContentText("全手机流量经内置核心")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1081, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1081, n);
        }
    }

    private void cleanupTun(String why) {
        synchronized (tunLock) { cleanupTunLocked(why); }
    }

    private void cleanupTunIfGen(long gen) {
        synchronized (tunLock) {
            if (tun == null || tunGen == gen) cleanupTunLocked("gen" + gen);
        }
    }

    private void cleanupTunLocked(String why) {
        boolean had = tun != null;
        try { TProxyService.TProxyStopService(); } catch (Throwable ignored) {}
        if (tun != null) {
            try { tun.close(); } catch (Throwable ignored) {}
            tun = null;
        }
        if (had) ProxyCore.diag("vpn tun down why=" + why);
    }

    @Override
    public void onRevoke() {
        // 用户在系统里断开/别的 VPN 抢占：记原因且本进程不再 onResume 强拉
        ProxyCore.diag("vpn revoked by system/user gen=" + LIFE.snapshot().generation);
        VpnLifecycle.Snapshot s = LIFE.markRevoked("system-revoke");
        cleanupTun("revoke");
        notifyState(s);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        cleanupTun("destroy");
        notifyState(LIFE.markDown());
        super.onDestroy();
    }
}
