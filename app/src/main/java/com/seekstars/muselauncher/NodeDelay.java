package com.seekstars.muselauncher;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

/**
 * 节点延迟测试的纯逻辑层：不依赖 Android，方便单元测试。
 * 通过临时 mihomo 核心的 controller API 对订阅 provider 内的节点做 healthcheck。
 */
public final class NodeDelay {

    // 与 ProxyCore.test 使用同一探测端点：204 无响应体，gstatic 在大陆与海外出口一般都可达，
    // HTTPS 能真实反映 TLS 握手路径的可用性。
    public static final String TEST_URL = "https://www.gstatic.com/generate_204";
    public static final int TIMEOUT_MS = 5000;
    public static final int CONCURRENCY = 12;

    private NodeDelay() {
    }

    public enum Status { OK, TIMEOUT, FAILED, UNSUPPORTED }

    public enum Tier { GOOD, FAIR, SLOW, BAD, NONE }

    public static final class Result {
        public final Status status;
        public final int delayMs;
        public final long testedAt;

        public Result(Status status, int delayMs, long testedAt) {
            // 防御性：null 状态按失败处理；非 OK 时延迟无意义，统一存 0。
            this.status = status == null ? Status.FAILED : status;
            if (this.status == Status.OK) {
                this.delayMs = Math.max(1, delayMs);
            } else {
                this.delayMs = 0;
            }
            this.testedAt = testedAt;
        }

        public static Result ok(int delayMs, long nowMs) {
            return new Result(Status.OK, delayMs, nowMs);
        }

        public static Result of(Status status, long nowMs) {
            return new Result(status, 0, nowMs);
        }

        public boolean isOk() {
            return status == Status.OK;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Result)) return false;
            Result r = (Result) o;
            return status == r.status && delayMs == r.delayMs && testedAt == r.testedAt;
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, delayMs, testedAt);
        }

        @Override
        public String toString() {
            // 只输出状态与毫秒，避免意外泄露节点名等敏感信息。
            return "Result{" + status + "," + delayMs + "ms}";
        }
    }

    /**
     * 根据 healthcheck 的 HTTP 状态码与响应体判定结果。
     * 200 + {"delay":N} -> OK；504 -> 超时；404 -> 节点不在该 provider；其余 -> 失败。
     */
    public static Result classify(int httpCode, String body, long nowMs) {
        if (httpCode == 200) {
            if (body == null) return Result.of(Status.FAILED, nowMs);
            try {
                JSONObject o = new JSONObject(body);
                if (!o.has("delay")) return Result.of(Status.FAILED, nowMs);
                Object d = o.get("delay");
                if (!(d instanceof Number)) return Result.of(Status.FAILED, nowMs);
                double dv = ((Number) d).doubleValue();
                if (dv < 0 || Double.isNaN(dv) || Double.isInfinite(dv)) {
                    return Result.of(Status.FAILED, nowMs);
                }
                return Result.ok((int) Math.round(dv), nowMs);
            } catch (Exception e) {
                return Result.of(Status.FAILED, nowMs);
            }
        }
        if (httpCode == 504) return Result.of(Status.TIMEOUT, nowMs);
        if (httpCode == 404) return Result.of(Status.UNSUPPORTED, nowMs);
        return Result.of(Status.FAILED, nowMs);
    }

    public static Tier tierOf(Result r) {
        if (r == null) return Tier.NONE;
        switch (r.status) {
            case OK:
                if (r.delayMs <= 300) return Tier.GOOD;
                if (r.delayMs <= 800) return Tier.FAIR;
                return Tier.SLOW;
            case TIMEOUT:
            case FAILED:
                return Tier.BAD;
            case UNSUPPORTED:
            default:
                return Tier.NONE;
        }
    }

    public static String label(Result r) {
        if (r == null) return "";
        switch (r.status) {
            case OK: return r.delayMs + " ms";
            case TIMEOUT: return "超时";
            case FAILED: return "失败";
            case UNSUPPORTED: return "不支持";
            default: return "";
        }
    }

    /**
     * RFC3986 百分号编码：仅保留 unreserved 字符，其余按 UTF-8 字节编码为大写十六进制。
     * 空格必须编码为 %20（不能是 +），否则 mihomo 路径解析会出错。
     */
    public static String encodeSegment(String s) {
        if (s == null) return "";
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (byte b : bytes) {
            int c = b & 0xFF;
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9')
                    || c == '-' || c == '.' || c == '_' || c == '~') {
                sb.append((char) c);
            } else {
                sb.append('%');
                sb.append(Character.toUpperCase(Character.forDigit((c >> 4) & 0xF, 16)));
                sb.append(Character.toUpperCase(Character.forDigit(c & 0xF, 16)));
            }
        }
        return sb.toString();
    }

    public static String healthcheckPath(String provider, String nodeName, int timeoutMs, String url) {
        return "/providers/proxies/" + encodeSegment(provider)
                + "/" + encodeSegment(nodeName)
                + "/healthcheck?timeout=" + timeoutMs
                + "&url=" + encodeSegment(url);
    }

    /**
     * 解析 GET /providers/proxies 的响应，得到 provider -> 节点名列表。
     * 结构：{"providers":{"p0":{"proxies":[{"name":"NODE",...}]},...}}
     */
    public static Map<String, List<String>> providerNodeNames(String providersJson) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (providersJson == null || providersJson.isEmpty()) return out;
        try {
            JSONObject root = new JSONObject(providersJson);
            JSONObject providers = root.optJSONObject("providers");
            if (providers == null) return out;
            java.util.Iterator<String> it = providers.keys();
            while (it.hasNext()) {
                String pname = it.next();
                JSONObject p = providers.optJSONObject(pname);
                if (p == null) continue;
                org.json.JSONArray arr = p.optJSONArray("proxies");
                List<String> names = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject node = arr.optJSONObject(i);
                        if (node == null) continue;
                        String n = node.optString("name", "");
                        if (n.isEmpty()) continue;
                        names.add(n);
                    }
                }
                out.put(pname, names);
            }
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
        return out;
    }

    /**
     * 生成临时核心配置：只开 controller，不开任何入站端口。
     * 原因：延迟测试只需要 controller API，若开 mixed-port 会与真实核心的 1081/19090 冲突，
     * 且会额外暴露一个代理端口，没有必要。
     */
    public static String configYaml(String secret, int controllerPort, List<String> providerNames) {
        StringBuilder sb = new StringBuilder();
        sb.append("allow-lan: false\n");
        sb.append("bind-address: 127.0.0.1\n");
        sb.append("mode: rule\n");
        sb.append("log-level: warning\n");
        sb.append("ipv6: false\n");
        sb.append("external-controller: 127.0.0.1:").append(controllerPort).append('\n');
        sb.append("secret: ").append(MihomoConfig.yamlQuote(secret)).append('\n');
        sb.append("profile:\n");
        sb.append("  store-selected: false\n");
        sb.append("  store-fake-ip: false\n");
        // 关闭内置 DNS，走系统解析，与主核心行为一致。
        sb.append("dns:\n");
        sb.append("  enable: false\n");

        List<String> names = providerNames == null ? Collections.<String>emptyList() : providerNames;
        sb.append("proxy-providers:\n");
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            // provider 名由应用生成，仅 [a-z0-9]，无需引号。
            sb.append("  ").append(name).append(":\n");
            sb.append("    type: file\n");
            sb.append("    path: ./").append(name).append(".data\n");
            sb.append("    health-check:\n");
            sb.append("      enable: false\n");
            sb.append("    override:\n");
            sb.append("      udp: true\n");
        }

        sb.append("proxy-groups:\n");
        sb.append("  - name: SELECT\n");
        sb.append("    type: select\n");
        sb.append("    use: [");
        boolean first = true;
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            if (!first) sb.append(", ");
            sb.append(name);
            first = false;
        }
        sb.append("]\n");
        sb.append("    empty-fallback: REJECT\n");

        // rules 必须加引号，与主核心 MihomoConfig 一致
        sb.append("rules: [\"MATCH,SELECT\"]\n");
        return sb.toString();
    }

    /**
     * 通用批量执行器：固定线程池并发探测，回调串行化。
     * 取消语义：开始前已取消则静默跳过；探测过程中被取消则丢弃结果（核心可能已被杀，结果不可信）。
     */
    public static <T> void runBatch(List<T> items,
                                    int concurrency,
                                    Function<T, Result> probe,
                                    BooleanSupplier cancelled,
                                    BiConsumer<T, Result> onResult) {
        if (items == null || items.isEmpty()) return;
        final BooleanSupplier cancel = cancelled != null ? cancelled : () -> false;
        final BiConsumer<T, Result> cb = onResult != null ? onResult : (t, r) -> { };
        final Function<T, Result> fn = probe != null ? probe : t -> null;

        int n = items.size();
        int c = Math.max(1, Math.min(32, concurrency));
        c = Math.min(c, n);

        final Object lock = new Object();
        final AtomicInteger idx = new AtomicInteger(0);
        final List<T> list = items;

        ThreadFactory tf = r -> {
            Thread t = new Thread(r, "node-delay");
            t.setDaemon(true);
            return t;
        };
        ExecutorService pool = Executors.newFixedThreadPool(c, tf);
        try {
            for (int i = 0; i < c; i++) {
                pool.execute(() -> {
                    while (true) {
                        int i2 = idx.getAndIncrement();
                        if (i2 >= n) return;
                        if (cancel.getAsBoolean()) return; // 开始前取消：静默跳过
                        T item = list.get(i2);
                        Result r;
                        try {
                            r = fn.apply(item);
                        } catch (Throwable t) {
                            r = null;
                        }
                        if (r == null) r = Result.of(Status.FAILED, System.currentTimeMillis());
                        if (cancel.getAsBoolean()) continue; // 探测中被取消：丢弃结果
                        synchronized (lock) {
                            try {
                                cb.accept(item, r);
                            } catch (Throwable ignored) {
                                // 回调异常不能弄死工作线程，剩下的节点还要测
                            }
                        }
                    }
                });
            }
            pool.shutdown();
            try {
                while (!pool.awaitTermination(1, TimeUnit.DAYS)) {
                    // 继续等待
                }
            } catch (InterruptedException ie) {
                pool.shutdownNow();
                Thread.currentThread().interrupt();
                return;
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
