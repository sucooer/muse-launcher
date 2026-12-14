package com.seekstars.muselauncher;

import android.content.Context;
import android.os.Build;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 内置代理核心运行时：官方 Xray-core 二进制（jniLibs 里的 libxray.so，
 * 实际是可执行文件）+ 本机 mixed 入口 127.0.0.1:1081。
 *
 * WebView 的 ProxyController 不支持带认证的代理，也不支持 vless/vmess，
 * 所以这些都先桥接到本机无认证 mixed 口，再由核心出站。
 *
 * 1.7.2 真机“无法启动”修复（旧代码查实的问题）：
 * 1. 旧 ensure() 是 class 级 synchronized 且整个启动过程持锁，输出线程写
 *    lastError 也要同一把锁——错误行在 ensure 返回前永远写不进去，用户
 *    只能看到无原因的“核心启动失败”。现在实际工作用独立 LOCK 串行化，
 *    状态走 volatile，日志/输出线程绝不拿 LOCK。
 * 2. UI 路径同步等核心（最长 4 秒阻塞主线程）。现在 ensureAsync() 立即
 *    返回、后台单线程启动；阻塞版 ensure() 只给后台路径用，超时放宽到
 *    15 秒（冷启动 33MB Go 二进制 4 秒不稳），进程提前退出立即报错。
 * 3. 应用被系统杀掉后 Xray 子进程可能残留占 1082/1083：新核心 bind
 *    失败退出，旧 waitPort 却连上残留核心。现在启动前按 /proc 杀自有
 *    残留核心、等端口释放，被其他应用占则明确报端口号；stop 后等进程
 *    真正退出再重启，消除端口竞态。
 * 4. 补 TMPDIR/HOME 环境、关闭子进程 stdin、先起 mixed 再起核心。
 *
 * 1.7.3 真机「已被新的代理请求取代」修复：阻塞 ensure 不登记 pending、
 * 每请求无条件递增代次，autostart 与 apply 同一链接相隔几十毫秒就互相
 * 取代。现在启动仲裁抽到 ProxyStartSingleflight（与核心实现无关）：
 * 同配置并发合并共享结果，只有不同配置/stop 才取代。
 *
 * 纪律：日志走 AppLog（公共 Download 目录，其他应用可能看到），脱敏极严：
 * 只写协议/主机/端口、二进制与配置路径、退出码、端口状态和脱敏截断的
 * 核心输出，绝不写密码/UUID/完整链接/配置内容；配置文件在应用私有
 * 目录并收紧权限。
 */
public final class ProxyCore {

    public static final int MIXED_PORT = 1081;
    public static final int SOCKS_PORT = 1082;
    public static final int HTTP_PORT = 1083;
    public static final String LOCAL_PROXY = "http://127.0.0.1:" + MIXED_PORT;

    private static final long START_TIMEOUT_MS = 15000;
    private static final long PORT_FREE_WAIT_MS = 2000;

    /** 只串行化 ensure/stop 的实际工作；日志、状态查询、输出线程都不拿它。 */
    private static final Object LOCK = new Object();
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "proxy-core");
        t.setDaemon(true);
        return t;
    });
    /** 启动仲裁（同配置合并/不同配置取代/stop），见 ProxyStartSingleflight。 */
    private static final ProxyStartSingleflight SINGLEFLIGHT = new ProxyStartSingleflight();

    /** 被不同配置或 stop 取代时的固定文案；UI 请用 {@link #isSuperseded} 判定，别当失败。 */
    public static final String SUPERSEDED_ERROR = ProxyStartSingleflight.SUPERSEDED_ERROR;

    public static boolean isSuperseded(String err) {
        return ProxyStartSingleflight.isSuperseded(err);
    }

    /** 核心新启动成功后的回调（最多一个）；不持 LOCK 调用，异常吞掉。 */
    private static final AtomicReference<Runnable> READY_LISTENER = new AtomicReference<>();

    public static void setReadyListener(Runnable r) {
        READY_LISTENER.set(r);
    }

    /** 仅当当前 listener 就是 r 时清，避免旧页面注销时清掉新页面的回调。 */
    public static void clearReadyListener(Runnable r) {
        READY_LISTENER.compareAndSet(r, null);
    }
    private static final MixedProxyServer mixed =
            new MixedProxyServer(MIXED_PORT, SOCKS_PORT, HTTP_PORT);

    private static volatile Context appCtx;
    private static volatile Process process;
    private static volatile String runningLink;
    private static volatile String lastError;

    private ProxyCore() {
    }

    public static void init(Context ctx) {
        if (ctx != null) {
            appCtx = ctx.getApplicationContext();
            AppLog.init(ctx);
        }
    }

    public static boolean isRunning() {
        Process p = process;
        return p != null && p.isAlive() && mixed.isRunning();
    }

    public static String lastError() {
        return lastError;
    }

    static boolean isMainThread() {
        return Looper.myLooper() != null && Looper.myLooper() == Looper.getMainLooper();
    }

    /**
     * 异步确保核心按这条链接运行：立即返回，后台单线程启动（15 秒超时）。
     * UI 路径一律用这个；同配置已在运行或正在启动则合并到同一次启动
     * （不取代、不重启）。失败原因进 lastError() 与 AppLog，调用方
     * fail-closed 到本机口即可。
     */
    public static void ensureAsync(String link) {
        String target = link == null ? "" : link.trim();
        if (target.isEmpty()) {
            stop();
            return;
        }
        ProxyStartSingleflight.Claim claim = SINGLEFLIGHT.claim(target,
                () -> target.equals(runningLink) && isRunning());
        if (claim.kind != ProxyStartSingleflight.Claim.Kind.OWNER) return;
        ProxyStartSingleflight.Flight flight = claim.flight;
        try {
            EXEC.execute(() -> runOwner(flight));
        } catch (RuntimeException e) {
            // 调度失败也要给合并进来的等待者结果，不能留永久 in-flight
            lastError = "核心启动调度失败：" + e.getClass().getSimpleName();
            SINGLEFLIGHT.complete(flight, lastError);
        }
    }

    /**
     * 阻塞版：确保核心按这条链接运行，最长等 15 秒。只给后台路径
     * （test/保存并启动/VPN/原生下载）用，UI 路径请用 ensureAsync()。
     * 同配置正在启动时合并等待同一次启动的真实结果（不持 LOCK 等，
     * 不会和持锁启动的 owner 死锁）；只有不同配置/stop 才可能返回
     * {@link #SUPERSEDED_ERROR}。
     *
     * @return null 表示成功，否则是可直接给用户看的失败原因（脱敏）
     */
    public static String ensure(String link) {
        String target = link == null ? "" : link.trim();
        if (target.isEmpty()) {
            stop();
            return null;
        }
        ProxyStartSingleflight.Claim claim = SINGLEFLIGHT.claim(target,
                () -> target.equals(runningLink) && isRunning());
        if (claim.kind == ProxyStartSingleflight.Claim.Kind.ALREADY_RUNNING) return null;
        if (claim.kind == ProxyStartSingleflight.Claim.Kind.JOINED) {
            return claim.flight.awaitResult();
        }
        return runOwner(claim.flight);
    }

    /**
     * Owner 路径：持 LOCK 真启动，无论正常/异常都在释放 LOCK 前 complete
     * flight（幂等），合并的等待者一定拿到结果、失败后 in-flight 已清可
     * 重试。新启动成功且期间无更新请求/stop 时，释放 LOCK 后通知 ready；
     * 「已在运行」快捷不重复触发。
     */
    private static String runOwner(ProxyStartSingleflight.Flight flight) {
        String result = null;
        synchronized (LOCK) {
            try {
                result = ensureLocked(flight);
            } catch (RuntimeException e) {
                String msg = redactCoreLine(e.getMessage());
                result = "核心启动异常：" + e.getClass().getSimpleName()
                        + (msg.isEmpty() ? "" : " " + msg);
                lastError = result;
                diag("core start exception " + result);
            } catch (Error e) {
                // 致命错误不吞，但先给等待者结果再抛
                result = "核心启动异常：" + e.getClass().getSimpleName();
                lastError = result;
                throw e;
            } finally {
                SINGLEFLIGHT.complete(flight, result);
            }
        }
        if (result == null && flight.freshStart
                && SINGLEFLIGHT.isLatestGeneration(flight.generation)) {
            Runnable r = READY_LISTENER.get();
            if (r != null) {
                try {
                    r.run();
                } catch (Throwable ignored) {
                    // 回调异常不能把已成功的核心变成失败
                }
            }
        }
        return result;
    }

    /** 持 LOCK 调用。flight 决定 target 与是否已被取代；成功新启动时标记 freshStart。 */
    private static String ensureLocked(ProxyStartSingleflight.Flight flight) {
        String target = flight.target;
        if (!SINGLEFLIGHT.isCurrent(flight)) {
            // 排队等 LOCK 时已被不同配置/stop 取代，拿到锁也不白启动
            return SUPERSEDED_ERROR;
        }
        if (appCtx == null) {
            lastError = "核心未初始化";
            diag("core ensure failed: not initialized");
            return lastError;
        }
        if (target.equals(runningLink) && isRunning()) return null;
        ProxyLink.Parsed parsed;
        try {
            parsed = ProxyLink.parse(target);
        } catch (IllegalArgumentException e) {
            lastError = e.getMessage();
            diag("parse failed: " + lastError);
            return lastError;
        }
        stopLocked();

        File bin = new File(appCtx.getApplicationInfo().nativeLibraryDir, "libxray.so");
        File dir = new File(appCtx.getFilesDir(), "proxy");
        File cfg = new File(dir, "xray.json");
        diag("core start " + parsed.describe()
                + " abi=" + (Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "?")
                + " bin=" + bin.getAbsolutePath()
                + " exists=" + bin.exists() + " canExecute=" + bin.canExecute()
                + " length=" + bin.length()
                + " config=" + cfg.getAbsolutePath());
        if (!bin.exists()) {
            lastError = "此 ABI 没有内置核心（仅 arm64-v8a / x86_64）";
            diag("core missing: " + bin.getAbsolutePath());
            return lastError;
        }
        if (!bin.canExecute()) {
            lastError = "内置核心不可执行（nativeLibraryDir 提取异常）";
            diag("core not executable: " + bin.getAbsolutePath());
            return lastError;
        }

        // 应用被杀后残留的自有核心会占 1082/1083，先清掉再等端口释放
        killStaleCores(bin.getAbsolutePath());
        List<Integer> busy = waitPortsFree(PORT_FREE_WAIT_MS);
        if (!busy.isEmpty()) {
            lastError = failureSummary(null, false, busy);
            diag("core start failed: ports busy " + busy + " " + parsed.describe());
            return lastError;
        }

        try {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File tmp = new File(dir, "tmp");
            //noinspection ResultOfMethodCallIgnored
            tmp.mkdirs();
            String json = ProxyLink.xrayConfig(parsed, SOCKS_PORT, HTTP_PORT).toString();
            try (FileOutputStream out = new FileOutputStream(cfg)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            // 配置含凭据：私有目录之外再收紧文件权限
            //noinspection ResultOfMethodCallIgnored
            cfg.setReadable(false, false);
            //noinspection ResultOfMethodCallIgnored
            cfg.setReadable(true, true);
            //noinspection ResultOfMethodCallIgnored
            cfg.setWritable(false, false);
            //noinspection ResultOfMethodCallIgnored
            cfg.setWritable(true, true);

            // 先起 mixed：1081 被占在这里明确报错，不会留下一个没入口的核心
            try {
                mixed.start();
            } catch (IOException e) {
                lastError = "本机入口端口 " + MIXED_PORT + " 启动失败（"
                        + e.getClass().getSimpleName() + "，可能被其他应用占用）";
                diag("mixed start failed port=" + MIXED_PORT + " "
                        + e.getClass().getSimpleName() + " " + redactCoreLine(e.getMessage()));
                return lastError;
            }

            if (!SINGLEFLIGHT.isCurrent(flight)) {
                // 清残留/等端口期间被取代：别再 spawn，mixed 一并清掉
                stopLocked();
                diag("core start superseded " + parsed.describe());
                return SUPERSEDED_ERROR;
            }
            ProcessBuilder pb = new ProcessBuilder(
                    bin.getAbsolutePath(), "run", "-c", cfg.getAbsolutePath());
            pb.directory(dir);
            pb.environment().put("XRAY_LOCATION_ASSET", dir.getAbsolutePath());
            // Android 应用进程环境没有 TMPDIR/HOME，Go 运行时需要可写目录
            pb.environment().put("TMPDIR", tmp.getAbsolutePath());
            pb.environment().put("HOME", appCtx.getFilesDir().getAbsolutePath());
            pb.redirectErrorStream(true);
            Process p = pb.start();
            process = p;
            try {
                p.getOutputStream().close(); // 核心不读 stdin，关掉免得它等输入
            } catch (IOException ignored) {
            }
            OutputTail tail = new OutputTail(40);
            drainOutput(p, tail);

            long start = System.currentTimeMillis();
            boolean ready = waitUntil(START_TIMEOUT_MS, 100,
                    () -> portOpen(SOCKS_PORT) && portOpen(HTTP_PORT),
                    () -> !SINGLEFLIGHT.isCurrent(flight) || !p.isAlive());
            long ms = System.currentTimeMillis() - start;

            if (!SINGLEFLIGHT.isCurrent(flight)) {
                if (process == p) stopLocked();
                diag("core start superseded " + parsed.describe());
                return SUPERSEDED_ERROR; // 不设 lastError：取代不是失败
            }
            if (ready && p.isAlive()) {
                runningLink = target;
                lastError = null;
                flight.freshStart = true;
                diag("core up " + parsed.describe() + " ms=" + ms
                        + " ports " + portHealth());
                return null;
            }

            Integer exit = p.isAlive() ? null : p.exitValue();
            boolean timedOut = p.isAlive();
            if (exit != null) sleepQuietly(300); // 等输出线程把尾部收完
            String summary = failureSummary(exit, timedOut, new ArrayList<>());
            diag("core start failed " + parsed.describe() + " ms=" + ms
                    + " exit=" + (exit == null ? "alive" : exit)
                    + " timedOut=" + timedOut + " ports " + portHealth());
            for (String line : tail.snapshot()) {
                diag("core out: " + line);
            }
            // 优先最后一行真正的 Failed 原因，别被版本横幅占掉预算
            String tailText = tail.failure(600);
            lastError = summary + (tailText.isEmpty() ? "" : "：" + tailText);
            stopLocked();
            return lastError;
        } catch (Exception e) {
            stopLocked();
            lastError = "核心启动异常：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " " + redactCoreLine(e.getMessage()));
            diag("start exception " + parsed.describe() + " " + lastError);
            return lastError;
        }
    }

    public static void stop() {
        long gen = SINGLEFLIGHT.requestStop();
        if (isMainThread()) {
            // 等进程退出最长 1.6 秒，绝不在主线程等
            EXEC.execute(() -> stopIfCurrent(gen));
        } else {
            stopIfCurrent(gen);
        }
    }

    private static void stopIfCurrent(long gen) {
        synchronized (LOCK) {
            if (!SINGLEFLIGHT.isStopCurrent(gen)) {
                // stop 之后已有新启动/新 stop：跳过，不能杀新核心
                return;
            }
            try {
                stopLocked();
            } finally {
                // pending stop 保留到停完：期间同链接请求会排队重启动，
                // 不会走「已在运行」快捷拿到马上被停的核心
                SINGLEFLIGHT.finishStop(gen);
            }
        }
    }

    /** 持 LOCK 调用；不碰单飞状态（ensure 内部重启也走这里）。 */
    private static void stopLocked() {
        mixed.stop();
        Process p = process;
        process = null;
        runningLink = null;
        if (p != null) {
            p.destroy();
            try {
                if (!p.waitFor(800, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                    // 旧代码强杀后不等就重启，端口还没释放就 bind 失败
                    p.waitFor(800, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * 杀残留的自有核心进程：应用进程被系统杀掉时 Xray 子进程可能活着
     * 继续占 1082/1083。Android 上 /proc 同 uid 可见，按 cmdline 里的
     * 二进制完整路径认，只动自己的核心。
     */
    private static void killStaleCores(String binPath) {
        List<Integer> pids = new ArrayList<>();
        try {
            File[] entries = new File("/proc").listFiles();
            if (entries == null) return;
            for (File e : entries) {
                int pid;
                try {
                    pid = Integer.parseInt(e.getName());
                } catch (NumberFormatException ex) {
                    continue;
                }
                if (pid == android.os.Process.myPid()) continue;
                try {
                    String cmd = new String(Files.readAllBytes(
                            new File(e, "cmdline").toPath()), StandardCharsets.UTF_8);
                    if (cmd.contains(binPath)) pids.add(pid);
                } catch (Exception ignored) {
                    // 别的进程读不到/刚退出，跳过
                }
            }
        } catch (Exception ignored) {
            return;
        }
        if (pids.isEmpty()) return;
        diag("killing stale core processes count=" + pids.size());
        for (int pid : pids) {
            try {
                android.os.Process.sendSignal(pid, 15); // SIGTERM
            } catch (Exception ignored) {
            }
        }
        sleepQuietly(300);
        for (int pid : pids) {
            if (new File("/proc/" + pid).exists()) {
                try {
                    android.os.Process.killProcess(pid);
                } catch (Exception ignored) {
                }
            }
        }
        sleepQuietly(200);
    }

    /** 等三端口都可 bind，返回超时后仍被占的端口（空 = 全空闲）。 */
    private static List<Integer> waitPortsFree(long timeoutMs) {
        int[] ports = {MIXED_PORT, SOCKS_PORT, HTTP_PORT};
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            List<Integer> busy = new ArrayList<>();
            for (int port : ports) {
                if (!portFree(port)) busy.add(port);
            }
            if (busy.isEmpty() || System.currentTimeMillis() >= deadline) return busy;
            sleepQuietly(100);
        }
    }

    private static boolean portFree(int port) {
        try (ServerSocket s = new ServerSocket()) {
            s.setReuseAddress(true);
            s.bind(new InetSocketAddress("127.0.0.1", port), 1);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean portOpen(int port) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), 300);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String portHealth() {
        return MIXED_PORT + "=" + (portOpen(MIXED_PORT) ? "ok" : "fail")
                + " " + SOCKS_PORT + "=" + (portOpen(SOCKS_PORT) ? "ok" : "fail")
                + " " + HTTP_PORT + "=" + (portOpen(HTTP_PORT) ? "ok" : "fail");
    }

    /** 核心输出脱敏后进尾部缓冲；不拿 LOCK，ensure 等待期间也能写。 */
    private static void drainOutput(Process p, OutputTail tail) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (!line.trim().isEmpty()) tail.add(redactCoreLine(line));
                }
            } catch (Exception ignored) {
            }
        }, "xray-out");
        t.setDaemon(true);
        t.start();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------- 纯逻辑（可 JVM 单元测试，不依赖 Android） ----------

    private static final String SECRET_KEYS =
            "id|pass|password|user|username|publicKey|privateKey|shortId|pbk|sid"
                    + "|uuid|token|secret|auth|spiderX";
    private static final Pattern P_LINK =
            Pattern.compile("(?i)(vless|vmess)://\\S+");
    private static final Pattern P_QUERY = Pattern.compile("\\?\\S+");
    private static final Pattern P_USERINFO =
            Pattern.compile("(?i)([a-z][a-z0-9+.-]*://)[^\\s/@]+@");
    private static final Pattern P_UUID = Pattern.compile(
            "(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern P_JSON_SECRET = Pattern.compile(
            "(?i)(\"(?:" + SECRET_KEYS + ")\"\\s*:\\s*\")[^\"]*(\")");
    private static final Pattern P_KV_SECRET = Pattern.compile(
            "(?i)\\b(" + SECRET_KEYS + ")\\s*[=:]\\s*[^\\s,;\\]}\"]+");
    private static final Pattern P_LONG_TOKEN =
            Pattern.compile("[A-Za-z0-9+/=_-]{24,}");

    /**
     * 核心输出一行脱敏：Xray 错误可能回显配置字段，所以 UUID、userinfo、
     * vless/vmess 整段、query、敏感键值、长 base64/hex 串全去掉；
     * 时间戳、127.0.0.1:1082、address already in use 这类排查信息保留。
     * 日志在公共目录，宁可多删。
     */
    static String redactCoreLine(String line) {
        if (line == null) return "";
        String s = line;
        s = P_LINK.matcher(s).replaceAll("$1://***");
        s = P_QUERY.matcher(s).replaceAll("?***");
        s = P_USERINFO.matcher(s).replaceAll("$1***@");
        s = P_UUID.matcher(s).replaceAll("***");
        s = P_JSON_SECRET.matcher(s).replaceAll("$1***$2");
        s = P_KV_SECRET.matcher(s).replaceAll("$1=***");
        Matcher m = P_LONG_TOKEN.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String tok = m.group();
            boolean hasDigit = false;
            boolean hasLetter = false;
            for (int i = 0; i < tok.length(); i++) {
                char c = tok.charAt(i);
                if (Character.isDigit(c)) hasDigit = true;
                if (Character.isLetter(c)) hasLetter = true;
            }
            m.appendReplacement(sb, hasDigit && hasLetter ? "***" : Matcher.quoteReplacement(tok));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** 最近 N 行输出（每行截断 1000 字符，保留头 200 + 尾 797），失败时给单行关键原因而不是多行横幅。 */
    static final class OutputTail {
        private final int maxLines;
        private final Deque<String> lines = new ArrayDeque<>();

        OutputTail(int maxLines) {
            this.maxLines = Math.max(1, maxLines);
        }

        synchronized void add(String line) {
            if (line == null) return;
            String s = line;
            if (line.length() > 1000) {
                // 错误原因通常在行尾，保留前 200 + 省略号 + 最后 797，总长 1000
                s = line.substring(0, 200) + " … " + line.substring(line.length() - 797);
            }
            lines.addLast(s);
            while (lines.size() > maxLines) lines.removeFirst();
        }

        synchronized List<String> snapshot() {
            return new ArrayList<>(lines);
        }

        /** 拼成一行给 UI，超长保留尾部（错误通常在最后）。 */
        synchronized String joined(int maxChars) {
            String s = String.join(" | ", lines);
            if (s.length() <= maxChars) return s;
            return s.substring(s.length() - maxChars);
        }

        /** 给 UI 的失败原因：优先取含 "Failed to start" 或 "[Error]" 的最新行，其次含 failed/error 的行，最后回退 joined。 */
        synchronized String failure(int maxChars) {
            List<String> list = new ArrayList<>(lines);
            String hit = null;
            // 第一优先级：明确的启动失败或错误标记
            for (int i = list.size() - 1; i >= 0; i--) {
                String s = list.get(i);
                if (s.contains("Failed to start") || s.contains("[Error]")) {
                    hit = s;
                    break;
                }
            }
            // 第二优先级：忽略大小写含 failed 或 error
            if (hit == null) {
                for (int i = list.size() - 1; i >= 0; i--) {
                    String s = list.get(i);
                    String lower = s.toLowerCase(Locale.ROOT);
                    if (lower.contains("failed") || lower.contains("error")) {
                        hit = s;
                        break;
                    }
                }
            }
            if (hit == null) return joined(maxChars);
            if (hit.length() <= maxChars) return hit;
            // 原因在行尾，保留尾部
            return hit.substring(hit.length() - maxChars);
        }
    }

    /** 轮询等待：ready 为真返回 true；aborted 为真或超时返回 false。 */
    static boolean waitUntil(long timeoutMs, long pollMs,
                             BooleanSupplier ready, BooleanSupplier aborted) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (true) {
            if (ready.getAsBoolean()) return true;
            if (aborted.getAsBoolean()) return false;
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) return false;
            try {
                Thread.sleep(Math.min(pollMs, left));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    /** 可读失败原因：端口被占优先，其次退出码，其次超时。 */
    static String failureSummary(Integer exitCode, boolean timedOut, List<Integer> busyPorts) {
        if (busyPorts != null && !busyPorts.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < busyPorts.size(); i++) {
                if (i > 0) sb.append('/');
                sb.append(busyPorts.get(i));
            }
            return "端口 " + sb + " 被其他应用占用（先关掉占用它的代理应用再试）";
        }
        if (exitCode != null) return "核心进程退出（exit=" + exitCode + "）";
        if (timedOut) {
            return String.format(Locale.ROOT, "核心启动超时（%d 秒内端口未就绪）",
                    START_TIMEOUT_MS / 1000);
        }
        return "核心启动失败";
    }

    /**
     * 通过本机 mixed 口真测一次外网请求，结果写 AppLog（脱敏）。
     * 必须在后台线程调用。返回给 UI 的一句话结果。
     */
    public static String test(String link) {
        String err = ensure(link);
        String desc = ProxyLink.redacted(link);
        if (err != null) {
            diag("test " + desc + " ensure-failed: " + err);
            return "失败：" + err;
        }
        long start = System.currentTimeMillis();
        try {
            Proxy proxy = new Proxy(Proxy.Type.HTTP,
                    new InetSocketAddress("127.0.0.1", MIXED_PORT));
            HttpURLConnection c = (HttpURLConnection)
                    new URL("https://www.gstatic.com/generate_204").openConnection(proxy);
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setInstanceFollowRedirects(false);
            int code = c.getResponseCode();
            long ms = System.currentTimeMillis() - start;
            c.disconnect();
            diag("test " + desc + " http=" + code + " ms=" + ms + " ports " + portHealth());
            return code == 204 || (code >= 200 && code < 400)
                    ? "连接成功（" + ms + " ms）· " + desc
                    : "代理已连通但目标返回 " + code + "（" + ms + " ms）";
        } catch (Exception e) {
            long ms = System.currentTimeMillis() - start;
            diag("test " + desc + " failed " + e.getClass().getSimpleName()
                    + " ms=" + ms + " ports " + portHealth());
            return "失败：" + e.getClass().getSimpleName() + "（" + ms + " ms）";
        }
    }

    /** 代理诊断统一走 AppLog（后台异步写、内部再脱敏一遍），不阻塞调用方。 */
    public static void diag(String line) {
        AppLog.log("Proxy", line);
    }
}
