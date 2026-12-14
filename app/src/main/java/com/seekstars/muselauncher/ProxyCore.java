package com.seekstars.muselauncher;

import android.content.Context;
import android.os.Build;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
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
 * 内置代理核心运行时：官方 mihomo 二进制（jniLibs 里的 libmihomo.so，
 * 实际是可执行文件），mixed 口 127.0.0.1:1081 同时收 SOCKS5/HTTP，
 * 控制器 API 127.0.0.1:19090（回环 + 每次随机 secret）只用于就绪判定
 * 与选节点。
 *
 * WebView 的 ProxyController 不支持带认证的代理，也不支持 vless 等协议，
 * 所以这些都先桥接到本机无认证 mixed 口，再由核心出站。
 *
 * 1.8.0 从 Xray 换 mihomo：单链接与订阅统一走 file provider（核心自己
 * 认 Clash YAML / 明文 URI / Base64），应用只生成配置骨架
 * （MihomoConfig）。订阅 YAML 复制缓存进核心工作目录再 PUT 选节点；
 * URI 列表抽该节点单链接（订阅解析层会给无名/重名节点合成名字，整份
 * 缓存喂核心名字对不上）。节点缺失/无缓存/核心不接受节点一律停核心
 * 报错，调用方 fail-closed 到本机口，绝不直连、也不留旧核心顶替。
 * mihomo 端口被占时进程不退出，所以启动前先查端口，就绪必须
 * /version + mixed 口 + provider 节点非空三样齐。
 *
 * 沿用 1.7.2/1.7.3 的运行时纪律：实际工作独立 LOCK 串行化、状态走
 * volatile、日志/输出线程不拿 LOCK；UI 路径 ensureAsync 后台启动，
 * 阻塞 ensure 15 秒超时；启动前杀自有残留核心（旧 Xray 残留一并清）；
 * 启动仲裁在 ProxyStartSingleflight（同配置合并，只有不同配置/stop
 * 才取代）。
 *
 * 纪律：日志走 AppLog（公共 Download 目录，其他应用可能看到），脱敏极严：
 * 只写协议/主机/端口或订阅名/节点名、路径、退出码、端口状态和脱敏截断
 * 的核心输出（mihomo 转换失败会把整条链接打进 warning，redactCoreLine
 * 必须盖住全部核心协议），绝不写密码/UUID/完整链接/订阅 URL/控制器
 * secret；配置与 provider 在应用私有目录并收紧权限。
 */
public final class ProxyCore {

    public static final int MIXED_PORT = 1081;
    /** mihomo 控制器 API（仅回环，随机 secret，不对外提供）。 */
    public static final int CONTROLLER_PORT = 19090;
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
    private static volatile Context appCtx;
    private static volatile Process process;
    private static volatile String runningLink;
    private static volatile String lastError;
    /** 当前选中节点的 udp 字段（控制器 API 报告；未知为 null）。 */
    private static volatile Boolean selectedUdp;
    private static final java.util.concurrent.atomic.AtomicBoolean SELF_CHECKING =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile String lastSelfCheckLink;
    private static volatile long lastSelfCheckAtMs;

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
        return p != null && p.isAlive();
    }

    /**
     * 真就绪：进程活着且 runningLink 已是这条链接（runningLink 在控制器
     * 选节点验证后才赋值）。isRunning() 只看进程，spawn 后、就绪前的
     * 半就绪窗口也为 true——启动重载判定绝不能用它（1.8.2 根因）。
     */
    public static boolean isReady(String link) {
        return isReady(link, runningLink, isRunning());
    }

    static boolean isReady(String link, String running, boolean alive) {
        return alive && link != null && !link.trim().isEmpty()
                && link.trim().equals(running);
    }

    public static String lastError() {
        return lastError;
    }

    /** 当前节点是否支持 UDP（VPN 日志/提示用；http 节点为 false，未知 null）。 */
    public static Boolean selectedNodeUdp() {
        return selectedUdp;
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
            selfCheckAfterFreshReady(flight.target);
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

    /** 一次启动的计划：provider 内容（或要复制的订阅缓存）+ 要选的节点。 */
    private static final class Plan {
        final String desc;
        final byte[] provider;    // 与 copyFrom 二选一
        final File copyFrom;
        final String wantedNode;  // null = 单链接，选唯一/NODE 节点

        Plan(String desc, byte[] provider, File copyFrom, String wantedNode) {
            this.desc = desc;
            this.provider = provider;
            this.copyFrom = copyFrom;
            this.wantedNode = wantedNode;
        }
    }

    /**
     * target -> 启动计划。单链接规范化成 provider 内容；订阅引用先
     * checkRef 给可读原因，YAML 复制缓存文件（节点定义在里面，核心
     * 自己读）、URI 列表抽该节点单链接（解析层给无名/重名节点合成的
     * 名字与核心不一致，整份缓存喂核心会选不到）。
     *
     * @throws IllegalArgumentException 可直接给用户看的失败原因（脱敏）
     */
    private static Plan prepare(String target) {
        if (!SubscriptionRef.isSubscriptionRef(target)) {
            ProxyLink.Parsed parsed = ProxyLink.parse(target);
            return new Plan(parsed.describe(),
                    ProxyLink.mihomoProviderContent(target)
                            .getBytes(StandardCharsets.UTF_8), null, null);
        }
        SubscriptionStore store = new SubscriptionStore(appCtx);
        String err = subscriptionError(store.checkRef(target));
        if (err != null) throw new IllegalArgumentException(err);
        SubscriptionStore.Resolved r = store.resolve(target);
        if (r == null) {
            // 缓存文件被删/损坏，与元数据不一致
            throw new IllegalArgumentException("订阅缓存不可用，请更新订阅后重新选择节点");
        }
        String desc = store.describeRef(target);
        if (r.format == SubscriptionParser.Format.YAML) {
            if (!r.cacheFile.isFile()) {
                throw new IllegalArgumentException("订阅缓存不可用，请更新订阅后重新选择节点");
            }
            return new Plan(desc, null, r.cacheFile, r.nodeName);
        }
        if (r.link == null) {
            throw new IllegalArgumentException("订阅缓存不可用，请更新订阅后重新选择节点");
        }
        try {
            return new Plan(desc, ProxyLink.mihomoProviderContent(r.link)
                    .getBytes(StandardCharsets.UTF_8), null, null);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("订阅节点不可用：" + e.getMessage());
        }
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
        // 先停旧核心再校验新配置：新配置坏掉时本机口必须没人应答
        // （fail-closed），不能让旧节点继续顶替出流量
        stopLocked();
        Plan plan;
        try {
            plan = prepare(target);
        } catch (IllegalArgumentException e) {
            lastError = e.getMessage();
            diag("core prepare failed: " + lastError);
            return lastError;
        }

        String nativeDir = appCtx.getApplicationInfo().nativeLibraryDir;
        File bin = new File(nativeDir, "libmihomo.so");
        File proxyDir = new File(appCtx.getFilesDir(), "proxy");
        File dir = new File(proxyDir, "mihomo");
        File cfg = new File(dir, "config.yaml");
        diag("core start " + plan.desc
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

        // 应用被杀后残留的自有核心会占 1081/19090（覆盖安装后旧 Xray
        // 残留同理），先清掉再等端口释放；mihomo 端口被占不退出，
        // 不查这步会假就绪/白等超时
        killStaleCores(bin.getAbsolutePath(),
                new File(nativeDir, "libxray.so").getAbsolutePath());
        List<Integer> busy = waitPortsFree(PORT_FREE_WAIT_MS);
        if (!busy.isEmpty()) {
            lastError = failureSummary(null, false, busy);
            diag("core start failed: ports busy " + busy + " " + plan.desc);
            return lastError;
        }

        try {
            // 工作目录每次重建：核心的 cache.db/旧 provider 不跨配置残留；
            // Xray 时代的配置含凭据，一并删掉
            deleteTree(dir);
            //noinspection ResultOfMethodCallIgnored
            new File(proxyDir, "xray.json").delete();
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            File tmp = new File(dir, "tmp");
            //noinspection ResultOfMethodCallIgnored
            tmp.mkdirs();

            // provider 路径固定在工作目录内（配置里写 ./provider.data），
            // 订阅缓存是复制进来而不是引用原路径：核心对工作目录外的
            // provider 路径有安全检查，且原缓存不该被核心改动
            File provider = new File(dir, MihomoConfig.PROVIDER_FILE);
            if (!provider.getCanonicalPath()
                    .startsWith(dir.getCanonicalPath() + File.separator)) {
                throw new IOException("provider path escapes work dir");
            }
            if (plan.copyFrom != null) {
                Files.copy(plan.copyFrom.toPath(), provider.toPath(),
                        StandardCopyOption.REPLACE_EXISTING);
            } else {
                try (FileOutputStream out = new FileOutputStream(provider)) {
                    out.write(plan.provider);
                }
            }
            String secret = randomSecret();
            try (FileOutputStream out = new FileOutputStream(cfg)) {
                out.write(MihomoConfig.configYaml(secret, MIXED_PORT, CONTROLLER_PORT)
                        .getBytes(StandardCharsets.UTF_8));
            }
            // 配置含控制器 secret、provider 含节点凭据：私有目录外再收紧
            restrict(cfg);
            restrict(provider);

            if (!SINGLEFLIGHT.isCurrent(flight)) {
                diag("core start superseded " + plan.desc);
                return SUPERSEDED_ERROR;
            }
            ProcessBuilder pb = new ProcessBuilder(bin.getAbsolutePath(),
                    "-d", dir.getAbsolutePath(), "-f", cfg.getAbsolutePath());
            pb.directory(dir);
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
            String providerJson = null;
            List<String> nodes = new ArrayList<>();
            long controllerUpAt = 0;
            String fatal = null;
            while (System.currentTimeMillis() - start < START_TIMEOUT_MS) {
                if (!SINGLEFLIGHT.isCurrent(flight) || !p.isAlive()) break;
                String version = api(secret, "GET", "/version", null);
                if (version != null) {
                    if (controllerUpAt == 0) controllerUpAt = System.currentTimeMillis();
                    String json = api(secret, "GET",
                            "/providers/proxies/" + MihomoConfig.PROVIDER, null);
                    List<String> found = MihomoConfig.nodeNames(json);
                    if (!found.isEmpty() && portOpen(MIXED_PORT)) {
                        providerJson = json;
                        nodes = found;
                        break;
                    }
                    // file provider 启动时同步加载：控制器起来几秒还没
                    // 节点 = 核心不接受这份节点（协议/参数问题），别等满
                    if (found.isEmpty()
                            && System.currentTimeMillis() - controllerUpAt > 3000) {
                        fatal = "核心没有接受任何节点（链接协议或参数不被支持）";
                        break;
                    }
                }
                sleepQuietly(100);
            }
            long ms = System.currentTimeMillis() - start;

            if (!SINGLEFLIGHT.isCurrent(flight)) {
                if (process == p) stopLocked();
                diag("core start superseded " + plan.desc);
                return SUPERSEDED_ERROR; // 不设 lastError：取代不是失败
            }
            if (fatal == null && !nodes.isEmpty() && p.isAlive()) {
                String selected = plan.wantedNode != null ? plan.wantedNode
                        : nodes.contains(ProxyLink.NODE_NAME)
                                ? ProxyLink.NODE_NAME : nodes.get(0);
                if (!nodes.contains(selected)) {
                    // 订阅 YAML 里解析层看得到、核心却没收下这个节点
                    fatal = "订阅节点未被核心接受，请更新订阅后重新选择节点";
                } else {
                    String put = api(secret, "PUT",
                            "/proxies/" + MihomoConfig.GROUP,
                            MihomoConfig.selectBody(selected));
                    String now = null;
                    String group = api(secret, "GET",
                            "/proxies/" + MihomoConfig.GROUP, null);
                    if (group != null) {
                        try {
                            now = new JSONObject(group).optString("now", null);
                        } catch (Exception ignored) {
                        }
                    }
                    if (put == null || !selected.equals(now)) {
                        fatal = "核心选节点失败，请重试";
                    } else if (!SINGLEFLIGHT.isCurrent(flight)) {
                        if (process == p) stopLocked();
                        diag("core start superseded " + plan.desc);
                        return SUPERSEDED_ERROR;
                    } else {
                        selectedUdp = MihomoConfig.nodeUdp(providerJson, selected);
                        runningLink = target;
                        lastError = null;
                        flight.freshStart = true;
                        diag("core up " + plan.desc + " ms=" + ms
                                + " nodes=" + nodes.size() + " udp=" + selectedUdp
                                + " ports " + portHealth());
                        return null;
                    }
                }
            }

            Integer exit = p.isAlive() ? null : p.exitValue();
            if (exit != null) sleepQuietly(300); // 等输出线程把尾部收完
            diag("core start failed " + plan.desc + " ms=" + ms
                    + " exit=" + (exit == null ? "alive" : exit)
                    + " nodes=" + nodes.size() + " ports " + portHealth());
            for (String line : tail.snapshot()) {
                diag("core out: " + line);
            }
            if (fatal != null) {
                lastError = fatal;
            } else {
                String summary = failureSummary(exit, p.isAlive(), new ArrayList<>());
                String tailText = tail.failure(600);
                lastError = summary + (tailText.isEmpty() ? "" : "：" + tailText);
            }
            stopLocked();
            return lastError;
        } catch (Exception e) {
            stopLocked();
            lastError = "核心启动异常：" + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " " + redactCoreLine(e.getMessage()));
            diag("start exception " + plan.desc + " " + lastError);
            return lastError;
        }
    }

    /**
     * 控制器 API 一次请求（回环、Bearer secret、短超时、明确不走代理）。
     * 成功（2xx）返回响应体（204 为空串），其余/异常返回 null；
     * secret 与请求体绝不打日志。
     */
    private static String api(String secret, String method, String path, String body) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(
                    "http://127.0.0.1:" + CONTROLLER_PORT + path)
                    .openConnection(Proxy.NO_PROXY);
            c.setRequestMethod(method);
            c.setConnectTimeout(800);
            c.setReadTimeout(1500);
            c.setRequestProperty("Authorization", "Bearer " + secret);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream in = c.getInputStream()) {
                // InputStream.readAllBytes 是 API 33，本应用 minSdk 29
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) >= 0) buf.write(chunk, 0, n);
                return new String(buf.toByteArray(), StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static String randomSecret() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    private static void restrict(File f) {
        //noinspection ResultOfMethodCallIgnored
        f.setReadable(false, false);
        //noinspection ResultOfMethodCallIgnored
        f.setReadable(true, true);
        //noinspection ResultOfMethodCallIgnored
        f.setWritable(false, false);
        //noinspection ResultOfMethodCallIgnored
        f.setWritable(true, true);
    }

    /** 删核心工作目录（只删自己建的固定目录，符号链接不跟随深入）。 */
    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory() && !Files.isSymbolicLink(f.toPath())) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File child : children) deleteTree(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    /** target 是否是这个订阅的节点引用（畸形引用/单链接都不是）。 */
    static boolean isSubscriptionTarget(String target, long subscriptionId) {
        SubscriptionRef ref = SubscriptionRef.parse(target);
        return ref != null && ref.subscriptionId == subscriptionId;
    }

    /**
     * 订阅更新成功后调用（后台线程）：核心正跑、或正在启动这个订阅的
     * 节点时必须真重启——引用字符串没变，ensure 的「已在运行/同配置
     * 合并」快捷会让核心继续吃旧缓存。先 stop（取代 in-flight、等旧
     * 进程退出）再 ensureAsync 同一引用重读新缓存；节点已消失时
     * prepare 报错且核心保持停止（fail-closed，不拿旧节点顶替）。
     * 正在启动的是别的配置时不插手，它本来就会换掉旧核心。
     */
    public static void restartIfSubscriptionRefreshed(long subscriptionId) {
        String inFlight = SINGLEFLIGHT.currentTarget();
        String target = inFlight != null ? inFlight
                : isRunning() ? runningLink : null;
        if (!isSubscriptionTarget(target, subscriptionId)) return;
        diag("core restart after subscription refresh id=" + subscriptionId);
        stop();
        ensureAsync(target);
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
        Process p = process;
        process = null;
        runningLink = null;
        selectedUdp = null;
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
     * 杀残留的自有核心进程：应用进程被系统杀掉时核心子进程可能活着
     * 继续占 1081/19090，覆盖安装后旧 Xray 残留也一样。Android 上
     * /proc 同 uid 可见，按 cmdline 里的二进制完整路径认，只动自己的。
     */
    private static void killStaleCores(String... binPaths) {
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
                    for (String binPath : binPaths) {
                        if (cmd.contains(binPath)) {
                            pids.add(pid);
                            break;
                        }
                    }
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

    /** 等 mixed/控制器端口都可 bind，返回超时后仍被占的（空 = 全空闲）。
     *  mihomo 端口被占不退出、只打日志，所以这步不能省。 */
    private static List<Integer> waitPortsFree(long timeoutMs) {
        int[] ports = {MIXED_PORT, CONTROLLER_PORT};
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
                + " " + CONTROLLER_PORT + "=" + (portOpen(CONTROLLER_PORT) ? "ok" : "fail");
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
        }, "mihomo-out");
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
                    + "|uuid|token|secret|auth|spiderX|obfs-password|private-key"
                    + "|public-key|short-id|psk|pre-shared-key";
    private static final Pattern P_LINK =
            Pattern.compile("(?i)(vless|vmess|ss|ssr|trojan|hysteria2?|hy2|tuic|anytls)://\\S+");
    private static final Pattern P_BEARER = Pattern.compile("(?i)bearer\\s+\\S+");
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
     * 核心输出一行脱敏：mihomo 转换失败会把整条链接打进 warning，错误
     * 也可能回显配置字段，所以 UUID、userinfo、全部核心协议链接整段、
     * Bearer、query、敏感键值、长 base64/hex 串全去掉；
     * 时间戳、127.0.0.1:1081、address already in use 这类排查信息保留。
     * 日志在公共目录，宁可多删。
     */
    static String redactCoreLine(String line) {
        if (line == null) return "";
        String s = line;
        s = P_LINK.matcher(s).replaceAll("$1://***");
        s = P_BEARER.matcher(s).replaceAll("Bearer ***");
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

    /** 订阅引用不可用时的可读原因；OK/非订阅返回 null。 */
    static String subscriptionError(SubscriptionStore.RefStatus status) {
        if (status == null) return "订阅引用无效，请重新选择节点";
        switch (status) {
            case OK:
            case NOT_SUBSCRIPTION:
                return null;
            case MALFORMED:
                return "订阅引用无效，请重新选择节点";
            case SUBSCRIPTION_MISSING:
                return "订阅已删除，请重新选择节点";
            case NO_CACHE:
                return "订阅还没有缓存，请先更新订阅";
            case NODE_MISSING:
                return "订阅节点已不存在，请更新订阅后重新选择节点";
            default:
                return "订阅不可用，请重新选择节点";
        }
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
        Probe r = probe204(desc, "test", 8000);
        if (r.code < 0) return "失败：" + r.error + "（" + r.ms + " ms）";
        return r.code == 204 || (r.code >= 200 && r.code < 400)
                ? "连接成功（" + r.ms + " ms）· " + desc
                : "代理已连通但目标返回 " + r.code + "（" + r.ms + " ms）";
    }

    private static final class Probe {
        final int code; final long ms; final String error;
        Probe(int code, long ms, String error) { this.code = code; this.ms = ms; this.error = error; }
    }

    /** 经本机 mixed 口一次 generate_204（不 ensure）；test 与就绪自检共用。 */
    private static Probe probe204(String desc, String tag, int timeoutMs) {
        long start = System.currentTimeMillis();
        try {
            Proxy proxy = new Proxy(Proxy.Type.HTTP,
                    new InetSocketAddress("127.0.0.1", MIXED_PORT));
            HttpURLConnection c = (HttpURLConnection)
                    new URL("https://www.gstatic.com/generate_204").openConnection(proxy);
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(false);
            int code = c.getResponseCode();
            long ms = System.currentTimeMillis() - start;
            c.disconnect();
            diag(tag + " " + desc + " http=" + code + " ms=" + ms + " ports " + portHealth());
            return new Probe(code, ms, null);
        } catch (Exception e) {
            long ms = System.currentTimeMillis() - start;
            diag(tag + " " + desc + " failed " + e.getClass().getSimpleName()
                    + " ms=" + ms + " ports " + portHealth());
            return new Probe(-1, ms, e.getClass().getSimpleName());
        }
    }

    /**
     * 新核心真就绪后后台自检一次 204，只记日志不门控任何 UI（节点慢/
     * 目标不可达不能挡页面）。同链接 30 秒内与进行中不重复刷。
     */
    private static void selfCheckAfterFreshReady(String link) {
        long now = System.currentTimeMillis();
        if (link == null || (link.equals(lastSelfCheckLink) && now - lastSelfCheckAtMs < 30000)) return;
        if (!SELF_CHECKING.compareAndSet(false, true)) return;
        lastSelfCheckLink = link;
        lastSelfCheckAtMs = now;
        Thread t = new Thread(() -> {
            try {
                if (isReady(link)) probe204(ProxyLink.redacted(link), "core-selfcheck", 5000);
            } finally {
                SELF_CHECKING.set(false);
            }
        }, "core-selfcheck");
        t.setDaemon(true);
        t.start();
    }

    /** 代理诊断统一走 AppLog（后台异步写、内部再脱敏一遍），不阻塞调用方。 */
    public static void diag(String line) {
        AppLog.log("Proxy", line);
    }
}
