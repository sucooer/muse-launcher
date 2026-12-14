package com.seekstars.muselauncher;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 订阅节点延迟/连通性引擎：用一个临时的、完全独立的 mihomo 实例测
 * 一份订阅的全部节点，绝不碰正在用的代理核心。
 *
 * <p><b>隔离</b>（同版本 v1.19.35 真机二进制实测过这条路）：临时配置
 * 不开任何入站口（没有 mixed-port，见 {@link NodeDelay#configYaml}），
 * 只有 127.0.0.1 上一个随机空闲端口的控制器 + 每次随机 secret，
 * 工作目录也是自己的 {@code proxy/delay}（主核心是 {@code proxy/mihomo}）。
 * 所以测速时主核心照常跑它的 1081/19090，测哪份订阅都不会换掉正在用
 * 的节点。节点走控制器 provider 级 healthcheck
 * （{@code /providers/proxies/{provider}/{node}/healthcheck}，provider
 * 节点根本不在 {@code /proxies} 里），200 带 delay、504 超时、503
 * 拨号/认证失败、404 节点不存在，真路径（含 TLS）不是 ping。
 * VPN 模式下本应用被 {@code addDisallowedApplication} 排除，子进程同
 * uid 也直连出站，不会套娃进正在用的节点。
 *
 * <p><b>两种订阅格式</b>：Clash YAML 整份缓存复制成一个 provider
 * （与主核心一字不差，核心不接受的节点类型会让整份 provider 为空，
 * 那时明确报错而不是把全部节点标成不支持）；明文 URI / Base64 列表
 * 一节点一个 provider，内容走 {@link ProxyLink#mihomoProviderContent}
 * 这条主核心单节点的原路——解析层合成/消歧的显示名、ssr 自己的名字、
 * http/socks5 的 YAML 保真、vmess 的 ps 全不用再猜，坏节点也只空它
 * 自己的 provider（实测：不拖垮核心和别的 provider，重名 NODE 也
 * 没事，API 是 provider 作用域的）。
 *
 * <p><b>纪律</b>：全进程同时只跑一次测速（单线程执行器串行，新
 * {@link #start} 先取消旧的，旧清理完新的才动工作目录）；并发
 * {@link NodeDelay#CONCURRENCY}、单节点 {@link NodeDelay#TIMEOUT_MS}；
 * 结果逐个落盘（{@link NodeDelayStore}，取消也保留已测的），回调一律
 * 投主线程，每次 start 恰好一次 onFinished。无论成功/取消/异常，
 * finally 里杀临时进程并删整个工作目录（配置含 secret、provider 含
 * 节点凭据）。核心输出只排空丢弃、绝不打日志（mihomo 的 warning 能把
 * 整条链接打出来）；本类日志只有订阅 id/节点数/计数，没有节点名、
 * 服务器、订阅地址或 secret。
 *
 * <p>一个已知且可接受的交叉：主核心启动前的残留清理是按二进制路径认
 * 进程的，所以测速途中主核心（重）启动会顺手杀掉这个临时核心。真实
 * 代理优先是对的；这里检测到进程没了就中止、保留已测结果并说明，
 * 不会把剩下的节点全记成假失败。反过来本类清残留只认自己工作目录的
 * 路径，永远不会动主核心。
 */
public final class NodeDelayEngine {

    /** 回调都在主线程；每次 {@link #start} 恰好一次 onFinished（含错误/取消）。 */
    public interface Listener {
        void onResult(String nodeName, NodeDelay.Result result, int done, int total);

        void onFinished(Summary summary);
    }

    public static final class Summary {
        public final long subscriptionId;
        public final int total;
        public final int done;
        public final int ok;
        public final int timeout;
        public final int failed;
        public final int unsupported;
        /** 用户主动取消（核心被外力停掉不算取消，那走 error）。 */
        public final boolean cancelled;
        /** null = 正常跑完或被取消；非 null = 可直接给用户看的中文原因。 */
        public final String error;

        Summary(long subscriptionId, int total, int done, int ok, int timeout,
                int failed, int unsupported, boolean cancelled, String error) {
            this.subscriptionId = subscriptionId;
            this.total = total;
            this.done = done;
            this.ok = ok;
            this.timeout = timeout;
            this.failed = failed;
            this.unsupported = unsupported;
            this.cancelled = cancelled;
            this.error = error;
        }
    }

    public static final class Handle {
        private final Run run;

        private Handle(Run run) {
            this.run = run;
        }

        /** 任意线程可调、幂等、不阻塞：断在飞请求 + 杀临时核心，收尾在后台。 */
        public void cancel() {
            run.cancel();
        }

        public boolean isRunning() {
            return !run.finished.get();
        }

        public long subscriptionId() {
            return run.subscriptionId;
        }
    }

    private static final long CONTROLLER_WAIT_MS = 8000;
    private static final long PROVIDER_WAIT_MS = 10000;
    /** 坏 provider 永远是空的：节点总数稳住这么久就别再等了。 */
    private static final long PROVIDER_STABLE_MS = 800;
    private static final long PROVIDER_MIN_WAIT_MS = 1200;

    /** 所有测速串行：固定工作目录同一时刻只有一个主人。 */
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "node-delay-engine");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicReference<Run> CURRENT = new AtomicReference<>();

    private final File filesDir;
    private final File coreBin;
    private final Supplier<SubscriptionStore> subscriptions;
    private final NodeDelayStore delayStore;
    private final Executor callbacks;
    private final String testUrl;
    private final int timeoutMs;

    public NodeDelayEngine(Context ctx) {
        this(ctx.getApplicationContext().getFilesDir(),
                new File(ctx.getApplicationContext().getApplicationInfo().nativeLibraryDir,
                        "libmihomo.so"),
                () -> new SubscriptionStore(ctx.getApplicationContext()),
                new NodeDelayStore(ctx.getApplicationContext()),
                mainThreadExecutor(),
                NodeDelay.TEST_URL, NodeDelay.TIMEOUT_MS);
    }

    /**
     * 测试接缝（包内）：Linux 上用同版本 mihomo + 本地假节点真测整条
     * 引擎时注入目录/二进制/本地 204 地址；生产只走 Context 构造。
     */
    NodeDelayEngine(File filesDir, File coreBin, Supplier<SubscriptionStore> subscriptions,
                    NodeDelayStore delayStore, Executor callbacks, String testUrl, int timeoutMs) {
        this.filesDir = filesDir;
        this.coreBin = coreBin;
        this.subscriptions = subscriptions;
        this.delayStore = delayStore;
        this.callbacks = callbacks;
        this.testUrl = testUrl;
        this.timeoutMs = timeoutMs;
    }

    private static Executor mainThreadExecutor() {
        Handler handler = new Handler(Looper.getMainLooper());
        return handler::post;
    }

    /**
     * 开始测一份订阅的全部节点（立刻返回，不卡 UI）。已有测速在跑时先
     * 取消它（它照样收到自己的 onFinished），新的排在它清理完之后。
     */
    public Handle start(long subscriptionId, Listener listener) {
        Run run = new Run(this, subscriptionId, listener);
        Run old = CURRENT.getAndSet(run);
        if (old != null && !old.finished.get()) old.cancel();
        EXEC.execute(run::execute);
        return new Handle(run);
    }

    public static boolean isAnyRunning() {
        Run r = CURRENT.get();
        return r != null && !r.finished.get();
    }

    // ---------- 一次测速 ----------

    private static final class Target {
        final String display;
        String provider;
        String coreName;
        NodeDelay.Result preset; // 不用问核心就知道的结果（解析不了/核心没收）

        Target(String display) {
            this.display = display;
        }
    }

    private static final class Run {
        final NodeDelayEngine engine;
        final long subscriptionId;
        final Listener listener;
        final File dir;
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicBoolean userCancelled = new AtomicBoolean();
        final AtomicBoolean finished = new AtomicBoolean();
        final Set<HttpURLConnection> connections =
                Collections.newSetFromMap(new ConcurrentHashMap<>());
        volatile Process process;
        volatile String abortError;
        volatile int controllerPort;
        volatile String secret;
        // 只在 runBatch 串行化的回调里改、跑完后读
        int total;
        int done;
        int ok;
        int timeout;
        int failed;
        int unsupported;
        long startedAt;

        Run(NodeDelayEngine engine, long subscriptionId, Listener listener) {
            this.engine = engine;
            this.subscriptionId = subscriptionId;
            this.listener = listener;
            this.dir = new File(engine.filesDir, "proxy/delay");
        }

        void cancel() {
            userCancelled.set(true);
            cancelled.set(true);
            for (HttpURLConnection c : connections) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
            Process p = process;
            if (p != null) p.destroy(); // 不等退出：调用方可能是主线程
        }

        void execute() {
            startedAt = System.currentTimeMillis();
            String error = null;
            try {
                // 排队时就被取消：什么都不做，但 onFinished 照给
                if (!cancelled.get()) error = run();
            } catch (Throwable e) {
                // 异常信息可能带路径/链接，只报类型
                error = "测速失败：" + e.getClass().getSimpleName();
            } finally {
                cleanup();
                if (error == null) error = abortError;
                boolean wasCancelled = userCancelled.get() && error == null;
                AppLog.log("Delay", "finish id=" + subscriptionId
                        + " total=" + total + " done=" + done + " ok=" + ok
                        + " timeout=" + timeout + " failed=" + failed
                        + " unsupported=" + unsupported
                        + " cancelled=" + wasCancelled + " error=" + (error != null)
                        + " ms=" + (System.currentTimeMillis() - startedAt));
                finished.set(true);
                CURRENT.compareAndSet(this, null);
                Summary summary = new Summary(subscriptionId, total, done, ok, timeout,
                        failed, unsupported, wasCancelled, error);
                post(() -> {
                    if (listener != null) listener.onFinished(summary);
                });
            }
        }

        /** 返回给用户看的错误，或 null。 */
        private String run() throws Exception {
            SubscriptionStore store = engine.subscriptions.get();
            SubscriptionStore.Subscription s = store.findById(subscriptionId);
            if (s == null) return "订阅不存在";
            String content = store.readCache(subscriptionId);
            if (content == null || content.trim().isEmpty()) {
                return "订阅缓存不可用，请先更新订阅";
            }
            SubscriptionParser.Result parsed = SubscriptionParser.parse(content);
            if (parsed.nodes.isEmpty()) return "订阅里没有可用节点";

            // 显示顺序以 UI 列表（s.nodeNames）为准；缓存与元数据对不上
            // 的节点标不支持，不让它从结果里悄悄消失
            Map<String, SubscriptionParser.Node> byName = new LinkedHashMap<>();
            for (SubscriptionParser.Node n : parsed.nodes) {
                if (!byName.containsKey(n.name)) byName.put(n.name, n);
            }
            List<String> display = new ArrayList<>();
            if (s.nodeNames != null) {
                for (String n : s.nodeNames) {
                    if (n != null && !n.isEmpty() && !display.contains(n)) display.add(n);
                }
            }
            if (display.isEmpty()) display.addAll(byName.keySet());
            List<Target> targets = new ArrayList<>();
            for (String name : display) {
                Target t = new Target(name);
                if (!byName.containsKey(name)) {
                    t.preset = NodeDelay.Result.of(
                            NodeDelay.Status.UNSUPPORTED, System.currentTimeMillis());
                }
                targets.add(t);
            }
            total = targets.size();
            // 指纹在测之前算：测途中订阅被更新，这批结果下次读就自动失效
            String generation = NodeDelayStore.generation(store, s);
            AppLog.log("Delay", "start id=" + subscriptionId + " nodes=" + total
                    + " format=" + parsed.format);

            killStaleDelayCores(dir);
            deleteTree(dir);
            //noinspection ResultOfMethodCallIgnored
            new File(dir, "tmp").mkdirs();

            List<String> providers = new ArrayList<>();
            boolean yaml = parsed.format == SubscriptionParser.Format.YAML;
            if (yaml) {
                File provider = new File(dir, "sub.data");
                File cache = store.cacheFile(subscriptionId);
                if (cache != null && cache.isFile()) {
                    // 复制原字节（与主核心一样），原缓存不给核心碰
                    Files.copy(cache.toPath(), provider.toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                } else {
                    writeFile(provider, content);
                }
                restrict(provider);
                providers.add("sub");
                for (Target t : targets) {
                    if (t.preset == null) {
                        t.provider = "sub";
                        t.coreName = t.display;
                    }
                }
            } else {
                for (int i = 0; i < targets.size(); i++) {
                    Target t = targets.get(i);
                    if (t.preset != null) continue;
                    SubscriptionParser.Node node = byName.get(t.display);
                    String body = null;
                    if (node != null && node.link != null) {
                        try {
                            body = ProxyLink.mihomoProviderContent(node.link);
                        } catch (IllegalArgumentException e) {
                            body = null; // 不支持的协议/坏链接：只坏这一个
                        }
                    }
                    if (body == null) {
                        t.preset = NodeDelay.Result.of(
                                NodeDelay.Status.UNSUPPORTED, System.currentTimeMillis());
                        continue;
                    }
                    t.provider = "p" + i;
                    File f = new File(dir, t.provider + ".data");
                    writeFile(f, body);
                    restrict(f);
                    providers.add(t.provider);
                }
            }

            if (providers.isEmpty()) {
                // 全部节点解析层就判了死刑，不用起核心
                engine.delayStore.clear(subscriptionId);
                batch(targets, generation);
                return null;
            }
            if (!engine.coreBin.exists()) return "此 ABI 没有内置核心（仅 arm64-v8a / x86_64）";
            if (!engine.coreBin.canExecute()) return "内置核心不可执行";

            if (!startCore(providers)) {
                return cancelled.get() ? null : "测速核心启动失败，请重试";
            }
            Map<String, List<String>> loaded = waitProviders(providers);
            if (loaded == null) {
                return userCancelled.get() ? null
                        : "测速核心被停止（代理核心可能已重启），请重试";
            }
            if (yaml) {
                List<String> names = loaded.get("sub");
                if (names == null || names.isEmpty()) {
                    // 整份没被接受（多半混了不支持的节点类型，主核心也一样）；
                    // 旧结果留着，明确报错，不把全部节点刷成「不支持」
                    return "核心没有接受这份订阅（可能含有不支持的节点类型），请更新订阅后重试";
                }
                Set<String> present = new LinkedHashSet<>(names);
                for (Target t : targets) {
                    if (t.preset == null && !present.contains(t.display)) {
                        t.preset = NodeDelay.Result.of(
                                NodeDelay.Status.UNSUPPORTED, System.currentTimeMillis());
                    }
                }
            } else {
                for (Target t : targets) {
                    if (t.preset != null) continue;
                    List<String> names = loaded.get(t.provider);
                    if (names == null || names.isEmpty()) {
                        t.preset = NodeDelay.Result.of(
                                NodeDelay.Status.UNSUPPORTED, System.currentTimeMillis());
                    } else {
                        // 单链接一般叫 NODE，ssr 是它自己的名字
                        t.coreName = names.contains(ProxyLink.NODE_NAME)
                                ? ProxyLink.NODE_NAME : names.get(0);
                    }
                }
            }

            // 核心确认能跑了才清旧结果：启动失败时列表里还有上次的数字
            engine.delayStore.clear(subscriptionId);
            batch(targets, generation);
            return null;
        }

        private void batch(List<Target> targets, String generation) {
            NodeDelay.runBatch(targets, NodeDelay.CONCURRENCY,
                    this::probe, cancelled::get,
                    (t, r) -> {
                        engine.delayStore.put(subscriptionId, generation, t.display, r);
                        done++;
                        switch (r.status) {
                            case OK: ok++; break;
                            case TIMEOUT: timeout++; break;
                            case FAILED: failed++; break;
                            case UNSUPPORTED: unsupported++; break;
                        }
                        int doneNow = done;
                        int totalNow = total;
                        post(() -> {
                            if (listener != null) {
                                listener.onResult(t.display, r, doneNow, totalNow);
                            }
                        });
                    });
        }

        private NodeDelay.Result probe(Target t) {
            if (t.preset != null) return t.preset;
            try {
                Response r = get(NodeDelay.healthcheckPath(
                                t.provider, t.coreName, engine.timeoutMs, engine.testUrl),
                        1000, engine.timeoutMs + 3000, 16 * 1024);
                return NodeDelay.classify(r.code, r.body, System.currentTimeMillis());
            } catch (SocketTimeoutException e) {
                // 控制器本该在 timeout 内回 504；连它都等不到也算超时
                return NodeDelay.Result.of(
                        NodeDelay.Status.TIMEOUT, System.currentTimeMillis());
            } catch (IOException e) {
                Process p = process;
                if ((p == null || !p.isAlive()) && !userCancelled.get()) {
                    // 临时核心没了（多半主核心重启时按二进制路径清残留顺手
                    // 杀的）：中止整批，已测的保留，剩下的不记假失败
                    abortError = "测速核心被停止（代理核心可能已重启），已保留已测结果";
                    cancelled.set(true);
                }
                return NodeDelay.Result.of(
                        NodeDelay.Status.FAILED, System.currentTimeMillis());
            }
        }

        /** 起核心并等控制器应答；空闲端口有竞态，换端口重试一次。 */
        private boolean startCore(List<String> providers) throws Exception {
            for (int attempt = 0; attempt < 2 && !cancelled.get(); attempt++) {
                controllerPort = freePort();
                secret = randomSecret();
                File cfg = new File(dir, "config.yaml");
                writeFile(cfg, NodeDelay.configYaml(secret, controllerPort, providers));
                restrict(cfg);
                ProcessBuilder pb = new ProcessBuilder(engine.coreBin.getAbsolutePath(),
                        "-d", dir.getAbsolutePath(), "-f", cfg.getAbsolutePath());
                pb.directory(dir);
                pb.environment().put("TMPDIR", new File(dir, "tmp").getAbsolutePath());
                pb.environment().put("HOME", engine.filesDir.getAbsolutePath());
                pb.redirectErrorStream(true);
                Process p = pb.start();
                process = p;
                try {
                    p.getOutputStream().close();
                } catch (IOException ignored) {
                }
                drainAndDiscard(p);
                long start = System.currentTimeMillis();
                while (System.currentTimeMillis() - start < CONTROLLER_WAIT_MS) {
                    if (cancelled.get() || !p.isAlive()) break;
                    try {
                        if (get("/version", 500, 1000, 16 * 1024).code == 200) return true;
                    } catch (IOException ignored) {
                        // 还没起来
                    }
                    sleepQuietly(100);
                }
                stopProcess();
            }
            return false;
        }

        /**
         * 等 file provider 加载完：控制器比 provider 先起来，坏 provider
         * 永远是空的——全部有节点就走，或者节点总数稳住一会儿也走。
         * 进程没了/被取消返回 null。
         */
        private Map<String, List<String>> waitProviders(List<String> providers) {
            long start = System.currentTimeMillis();
            long stableSince = start;
            int lastTotal = -1;
            Map<String, List<String>> loaded = new LinkedHashMap<>();
            while (System.currentTimeMillis() - start < PROVIDER_WAIT_MS) {
                Process p = process;
                if (cancelled.get() || p == null || !p.isAlive()) return null;
                try {
                    Response r = get("/providers/proxies", 1000, 3000, 16 * 1024 * 1024);
                    if (r.code == 200) loaded = NodeDelay.providerNodeNames(r.body);
                } catch (IOException ignored) {
                }
                int count = 0;
                boolean all = true;
                for (String name : providers) {
                    List<String> names = loaded.get(name);
                    if (names == null || names.isEmpty()) all = false;
                    else count += names.size();
                }
                if (all) return loaded;
                long now = System.currentTimeMillis();
                if (count != lastTotal) {
                    lastTotal = count;
                    stableSince = now;
                } else if (now - start >= PROVIDER_MIN_WAIT_MS
                        && now - stableSince >= PROVIDER_STABLE_MS) {
                    return loaded;
                }
                sleepQuietly(120);
            }
            return loaded;
        }

        private void cleanup() {
            stopProcess();
            for (HttpURLConnection c : connections) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
            connections.clear();
            deleteTree(dir);
        }

        private void stopProcess() {
            Process p = process;
            process = null;
            if (p == null) return;
            p.destroy();
            try {
                if (!p.waitFor(800, TimeUnit.MILLISECONDS)) {
                    p.destroyForcibly();
                    p.waitFor(800, TimeUnit.MILLISECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void post(Runnable r) {
            try {
                engine.callbacks.execute(() -> {
                    try {
                        r.run();
                    } catch (Throwable ignored) {
                        // UI 回调异常不能弄死引擎
                    }
                });
            } catch (Throwable ignored) {
            }
        }

        private static final class Response {
            final int code;
            final String body;

            Response(int code, String body) {
                this.code = code;
                this.body = body;
            }
        }

        /** 控制器一次 GET（回环、Bearer secret、明确不走代理）；secret 不打日志。 */
        private Response get(String path, int connectMs, int readMs, int capBytes)
                throws IOException {
            HttpURLConnection c = (HttpURLConnection) new URL(
                    "http://127.0.0.1:" + controllerPort + path)
                    .openConnection(Proxy.NO_PROXY);
            connections.add(c);
            try {
                c.setRequestMethod("GET");
                c.setConnectTimeout(connectMs);
                c.setReadTimeout(readMs);
                c.setRequestProperty("Authorization", "Bearer " + secret);
                int code = c.getResponseCode();
                InputStream in = code >= 200 && code < 300
                        ? c.getInputStream() : c.getErrorStream();
                String body = "";
                if (in != null) {
                    try (InputStream stream = in) {
                        java.io.ByteArrayOutputStream buf =
                                new java.io.ByteArrayOutputStream();
                        byte[] chunk = new byte[8192];
                        int n;
                        while (buf.size() < capBytes && (n = stream.read(chunk)) >= 0) {
                            buf.write(chunk, 0, Math.min(n, capBytes - buf.size()));
                        }
                        body = new String(buf.toByteArray(), StandardCharsets.UTF_8);
                    }
                }
                return new Response(code, body);
            } finally {
                connections.remove(c);
                c.disconnect();
            }
        }
    }

    // ---------- 小工具（与 ProxyCore 同纪律，各自一份，不互相伸手） ----------

    private static int freePort() throws IOException {
        for (int i = 0; i < 20; i++) {
            try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                int port = s.getLocalPort();
                if (port != ProxyCore.MIXED_PORT && port != ProxyCore.CONTROLLER_PORT) {
                    return port;
                }
            }
        }
        throw new IOException("no free port");
    }

    private static String randomSecret() {
        byte[] bytes = new byte[24];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    private static void writeFile(File f, String content) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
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

    /** 核心输出只排空：warning 里可能有整条节点链接，留都不留。 */
    private static void drainAndDiscard(Process p) {
        Thread t = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] chunk = new byte[8192];
                //noinspection StatementWithEmptyBody
                while (in.read(chunk) >= 0) {
                }
            } catch (IOException ignored) {
            }
        }, "node-delay-core-out");
        t.setDaemon(true);
        t.start();
    }

    /**
     * 应用被杀后残留的临时测速核心：只认 cmdline 里自己的工作目录，
     * 绝不按二进制路径认——那会把正在用的主核心一起杀掉。
     */
    private static void killStaleDelayCores(File dir) {
        try {
            String marker = dir.getAbsolutePath();
            File[] entries = new File("/proc").listFiles();
            if (entries == null) return;
            List<Integer> pids = new ArrayList<>();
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
                    if (cmd.contains(marker)) pids.add(pid);
                } catch (Exception ignored) {
                }
            }
            for (int pid : pids) {
                try {
                    android.os.Process.sendSignal(pid, 15); // SIGTERM
                } catch (Throwable ignored) {
                }
            }
            if (!pids.isEmpty()) sleepQuietly(300);
            for (int pid : pids) {
                if (new File("/proc/" + pid).exists()) {
                    try {
                        android.os.Process.killProcess(pid);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
            // 清残留失败不挡测速：端口是随机的，旧目录马上会被重建
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
