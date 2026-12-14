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

import hev.htproxy.TProxyService;

/**
 * 全手机 VPN/TUN：VpnService 收包 -> hev-socks5-tunnel -> 核心 mixed 口（mihomo mixed 同时收 SOCKS5/HTTP，SOCKS5 UDP 亦然）。
 * 本应用自身排除在 VPN 外（核心出站不能回环），应用内 WebView 仍走本机 mixed 口。
 * DNS 指向 1.1.1.1，查询包同样进 TUN 经代理出去，不走运营商 DNS。
 */
public class GlobalProxyVpnService extends VpnService {

    public static final String ACTION_STOP = "io.muselauncher.plus.VPN_STOP";
    private static final int MTU = 1500;
    private static volatile boolean running;

    private ParcelFileDescriptor tun;
    private volatile boolean starting;

    public static boolean isRunning() {
        return running;
    }

    public static void start(Context ctx) {
        ctx.startService(new Intent(ctx, GlobalProxyVpnService.class));
    }

    public static void stop(Context ctx) {
        Intent i = new Intent(ctx, GlobalProxyVpnService.class);
        i.setAction(ACTION_STOP);
        ctx.startService(i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            shutdown();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running || starting) return START_STICKY;
        starting = true;
        // 核心冷启动最长 15 秒，绝不在主线程等（ANR/黑屏风险）
        Thread t = new Thread(() -> {
            try {
                startVpn();
            } finally {
                starting = false;
            }
        }, "vpn-start");
        t.setDaemon(true);
        t.start();
        return START_STICKY;
    }

    private void startVpn() {
        ProxyCore.init(this);
        AccountsStore store = new AccountsStore(this);
        String link = store.getGlobalProxy();
        if (link.isEmpty()) {
            stopSelf();
            return;
        }
        String err = ProxyCore.ensure(link);
        if (err != null) {
            ProxyCore.diag("vpn core failed: " + err);
            stopSelf();
            return;
        }
        if (running) return;
        try {
            startForegroundWithNotification();
            Builder b = new Builder()
                    .setSession("Muse Launcher")
                    .setMtu(MTU)
                    .addAddress("198.18.0.1", 32)
                    .addRoute("0.0.0.0", 0)
                    .addAddress("fc00::1", 128)
                    .addRoute("::", 0)
                    .addDnsServer("1.1.1.1")
                    .setBlocking(false);
            // 核心与本应用流量不进 TUN，防止回环
            b.addDisallowedApplication(getPackageName());
            tun = b.establish();
            if (tun == null) throw new IllegalStateException("establish returned null");

            File cfg = writeHevConfig();
            if (!TProxyService.TProxyStartService(cfg.getAbsolutePath(), tun.getFd())) {
                throw new IllegalStateException("hev start returned false");
            }
            // hev 在后台线程解析配置，轮询确认真的跑起来
            boolean up = false;
            for (int i = 0; i < 40; i++) {
                if (TProxyService.TProxyIsRunning()) {
                    up = true;
                    break;
                }
                Thread.sleep(50);
            }
            if (!up) throw new IllegalStateException("hev not running");
            running = true;
            // UDP 能否真走取决于节点（http 节点无 UDP）：记一条，排障时别猜
            ProxyCore.diag("vpn up " + ProxyLink.redacted(link)
                    + " nodeUdp=" + ProxyCore.selectedNodeUdp());
        } catch (Exception e) {
            ProxyCore.diag("vpn failed " + e.getClass().getSimpleName());
            shutdown();
            stopSelf();
            return;
        }
    }

    private File writeHevConfig() throws Exception {
        File dir = new File(getFilesDir(), "proxy");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File cfg = new File(dir, "hev.yml");
        String yml = "tunnel:\n"
                + "  mtu: " + MTU + "\n"
                + "  ipv4: 198.18.0.1\n"
                + "  ipv6: 'fc00::1'\n"
                + "  icmp: 'off'\n"
                + "socks5:\n"
                + "  port: " + ProxyCore.MIXED_PORT + "\n"
                + "  address: 127.0.0.1\n"
                + "  udp: 'udp'\n"
                + "misc:\n"
                + "  log-level: warn\n";
        try (FileOutputStream out = new FileOutputStream(cfg)) {
            out.write(yml.getBytes(StandardCharsets.UTF_8));
        }
        return cfg;
    }

    private void startForegroundWithNotification() {
        String channelId = "global_proxy_vpn";
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null && nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(new NotificationChannel(
                    channelId, "全局代理 VPN", NotificationManager.IMPORTANCE_LOW));
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, channelId)
                .setContentTitle("全局代理 VPN 运行中")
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

    /**
     * 清理可重复调用（ACTION_STOP/onRevoke 后 stopSelf 还会走 onDestroy，
     * 启动失败 catch 也走这里），但「vpn down」只在真的从 up 变 down 时
     * 记一条——旧代码无条件记，日志里双记相隔 10ms、失败路径也假记 down。
     * synchronized 串行化 vpn-start 线程与主线程的并发 shutdown。
     */
    private synchronized void shutdown() {
        boolean wasRunning = running;
        running = false;
        try {
            TProxyService.TProxyStopService();
        } catch (Exception ignored) {
        }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) {}
            tun = null;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        if (wasRunning) ProxyCore.diag("vpn down");
    }

    @Override
    public void onRevoke() {
        shutdown();
        stopSelf();
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }
}
