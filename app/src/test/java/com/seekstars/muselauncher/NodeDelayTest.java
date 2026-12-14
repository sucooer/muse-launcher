package com.seekstars.muselauncher;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NodeDelayTest {

    // classify: 200 + delay 正常
    @Test
    public void classifyOkWithDelay() {
        NodeDelay.Result r = NodeDelay.classify(200, "{\"delay\":123}", 1000L);
        assertEquals(NodeDelay.Status.OK, r.status);
        assertEquals(123, r.delayMs);
        assertEquals(1000L, r.testedAt);
        assertTrue(r.isOk());
    }

    // classify: delay 0 钳制为 1
    @Test
    public void classifyDelayZeroClamped() {
        NodeDelay.Result r = NodeDelay.classify(200, "{\"delay\":0}", 5L);
        assertEquals(NodeDelay.Status.OK, r.status);
        assertEquals(1, r.delayMs);
    }

    // classify: 200 但 body 异常 -> FAILED
    @Test
    public void classifyBadBodies() {
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(200, "not json", 1L).status);
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(200, "{}", 1L).status);
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(200, "{\"delay\":-5}", 1L).status);
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(200, "{\"delay\":\"abc\"}", 1L).status);
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(200, null, 1L).status);
    }

    // classify: 真实 mihomo 响应体
    @Test
    public void classifyRealMihomoBodies() {
        NodeDelay.Result ok = NodeDelay.classify(200, "{\"delay\":1}", 1L);
        assertEquals(NodeDelay.Status.OK, ok.status);
        assertEquals(1, ok.delayMs);

        assertEquals(NodeDelay.Status.TIMEOUT,
                NodeDelay.classify(504, "{\"message\":\"Timeout\"}", 1L).status);
        assertEquals(NodeDelay.Status.FAILED,
                NodeDelay.classify(503, "{\"message\":\"An error occurred in the delay test\"}", 1L).status);
        assertEquals(NodeDelay.Status.UNSUPPORTED,
                NodeDelay.classify(404, "{\"message\":\"Resource not found\"}", 1L).status);
    }

    // classify: 其它状态码
    @Test
    public void classifyOtherCodes() {
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(500, "", 1L).status);
        assertEquals(NodeDelay.Status.FAILED, NodeDelay.classify(0, "", 1L).status);
    }

    // tier 边界
    @Test
    public void tierBoundaries() {
        assertEquals(NodeDelay.Tier.NONE, NodeDelay.tierOf(null));
        assertEquals(NodeDelay.Tier.GOOD, NodeDelay.tierOf(NodeDelay.Result.ok(300, 1L)));
        assertEquals(NodeDelay.Tier.FAIR, NodeDelay.tierOf(NodeDelay.Result.ok(301, 1L)));
        assertEquals(NodeDelay.Tier.FAIR, NodeDelay.tierOf(NodeDelay.Result.ok(800, 1L)));
        assertEquals(NodeDelay.Tier.SLOW, NodeDelay.tierOf(NodeDelay.Result.ok(801, 1L)));
        assertEquals(NodeDelay.Tier.BAD, NodeDelay.tierOf(NodeDelay.Result.of(NodeDelay.Status.TIMEOUT, 1L)));
        assertEquals(NodeDelay.Tier.BAD, NodeDelay.tierOf(NodeDelay.Result.of(NodeDelay.Status.FAILED, 1L)));
        assertEquals(NodeDelay.Tier.NONE, NodeDelay.tierOf(NodeDelay.Result.of(NodeDelay.Status.UNSUPPORTED, 1L)));
    }

    // label 全部分支
    @Test
    public void labels() {
        assertEquals("", NodeDelay.label(null));
        assertEquals("123 ms", NodeDelay.label(NodeDelay.Result.ok(123, 1L)));
        assertEquals("超时", NodeDelay.label(NodeDelay.Result.of(NodeDelay.Status.TIMEOUT, 1L)));
        assertEquals("失败", NodeDelay.label(NodeDelay.Result.of(NodeDelay.Status.FAILED, 1L)));
        assertEquals("不支持", NodeDelay.label(NodeDelay.Result.of(NodeDelay.Status.UNSUPPORTED, 1L)));
    }

    // encodeSegment: emoji 旗帜 + 管道 + 空格
    @Test
    public void encodeEmojiFlag() {
        String in = "\uD83C\uDDED\uD83C\uDDF0 HK | 01";
        assertEquals("%F0%9F%87%AD%F0%9F%87%B0%20HK%20%7C%2001",
                NodeDelay.encodeSegment(in));
    }

    // encodeSegment: 特殊字符
    @Test
    public void encodeSpecialChars() {
        assertEquals("a%2Fb%3Fc%23d%25e%2Bf", NodeDelay.encodeSegment("a/b?c#d%e+f"));
    }

    // encodeSegment: unreserved 不变
    @Test
    public void encodeUnreserved() {
        assertEquals("AZaz09-._~", NodeDelay.encodeSegment("AZaz09-._~"));
    }

    // encodeSegment: 中文
    @Test
    public void encodeChinese() {
        assertEquals("%E4%B8%AD%E6%96%87", NodeDelay.encodeSegment("中文"));
    }

    // encodeSegment: null
    @Test
    public void encodeNull() {
        assertEquals("", NodeDelay.encodeSegment(null));
    }

    // healthcheckPath 精确字符串
    @Test
    public void healthcheckPathExact() {
        String p = NodeDelay.healthcheckPath("myprov", "HK | 01", 5000,
                "https://www.gstatic.com/generate_204");
        assertEquals("/providers/proxies/myprov/HK%20%7C%2001/healthcheck"
                + "?timeout=5000&url=https%3A%2F%2Fwww.gstatic.com%2Fgenerate_204", p);
    }

    // providerNodeNames: 真实结构，一个空
    @Test
    public void providerNodeNamesReal() {
        String json = "{\"providers\":{"
                + "\"p1\":{\"proxies\":[{\"name\":\"A\"},{\"name\":\"B\"}]},"
                + "\"p2\":{\"proxies\":[]}}}";
        Map<String, List<String>> m = NodeDelay.providerNodeNames(json);
        assertNotNull(m);
        assertEquals(Arrays.asList("A", "B"), m.get("p1"));
        assertNotNull(m.get("p2"));
        assertTrue(m.get("p2").isEmpty());
    }

    // providerNodeNames: 坏 json / null
    @Test
    public void providerNodeNamesBad() {
        assertTrue(NodeDelay.providerNodeNames("not json").isEmpty());
        assertTrue(NodeDelay.providerNodeNames(null).isEmpty());
    }

    // configYaml 基本内容
    @Test
    public void configYamlContent() {
        List<String> providers = Arrays.asList("prov1", "prov2");
        String y = NodeDelay.configYaml("secret", 34567, providers);
        assertTrue(y.contains("external-controller: 127.0.0.1:34567"));
        assertTrue(y.contains("prov1"));
        assertTrue(y.contains("prov2"));
        assertTrue(y.contains("./prov1.data"));
        assertTrue(y.contains("./prov2.data"));
        assertTrue(y.contains("health-check"));
        assertTrue(y.contains("enable: false"));
        assertTrue(y.contains("udp: true"));
        assertTrue(y.contains("MATCH,SELECT"));
        assertFalse(y.contains("mixed-port"));
        assertFalse(y.contains("1081"));
        assertFalse(y.contains("19090"));
    }

    // configYaml: secret 含换行不注入新行
    @Test
    public void configYamlSecretNoInjection() {
        String y = NodeDelay.configYaml("a\nb", 34567, Collections.singletonList("p"));
        String[] lines = y.split("\n", -1);
        for (String line : lines) {
            // 注入成功的话会多出一行以 b" 开头（bind-address 是正常行）
            assertFalse("injected line: " + line, line.startsWith("b\"") || line.equals("b"));
        }
    }

    // runBatch: 并发上限与全部投递
    @Test
    public void runBatchConcurrencyAndDelivery() throws Exception {
        final int n = 64;
        List<Integer> items = new ArrayList<>();
        for (int i = 0; i < n; i++) items.add(i);

        final AtomicInteger concurrent = new AtomicInteger(0);
        final AtomicInteger maxConcurrent = new AtomicInteger(0);
        final AtomicInteger delivered = new AtomicInteger(0);
        final boolean[] seen = new boolean[n];

        Function<Integer, NodeDelay.Result> probe = new Function<Integer, NodeDelay.Result>() {
            @Override
            public NodeDelay.Result apply(Integer t) {
                int c = concurrent.incrementAndGet();
                int prev;
                do {
                    prev = maxConcurrent.get();
                } while (c > prev && !maxConcurrent.compareAndSet(prev, c));
                try {
                    Thread.sleep(5);
                } catch (InterruptedException ignored) {
                }
                concurrent.decrementAndGet();
                return NodeDelay.Result.ok(10, 1L);
            }
        };
        BiConsumer<Integer, NodeDelay.Result> onResult = new BiConsumer<Integer, NodeDelay.Result>() {
            @Override
            public void accept(Integer t, NodeDelay.Result r) {
                synchronized (seen) {
                    if (!seen[t]) {
                        seen[t] = true;
                        delivered.incrementAndGet();
                    }
                }
            }
        };
        BooleanSupplier cancelled = new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        };

        NodeDelay.runBatch(items, 12, probe, cancelled, onResult);

        assertTrue("max concurrent " + maxConcurrent.get(), maxConcurrent.get() <= 12);
        assertEquals(n, delivered.get());
    }

    // runBatch: 一开始就取消 -> 0 回调
    @Test
    public void runBatchCancelledFromStart() {
        List<Integer> items = new ArrayList<>();
        for (int i = 0; i < 10; i++) items.add(i);
        final AtomicInteger delivered = new AtomicInteger(0);
        NodeDelay.runBatch(items, 4,
                new Function<Integer, NodeDelay.Result>() {
                    @Override
                    public NodeDelay.Result apply(Integer t) {
                        return NodeDelay.Result.ok(1, 1L);
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return true;
                    }
                },
                new BiConsumer<Integer, NodeDelay.Result>() {
                    @Override
                    public void accept(Integer t, NodeDelay.Result r) {
                        delivered.incrementAndGet();
                    }
                });
        assertEquals(0, delivered.get());
    }

    // runBatch: 探测中取消 -> 结果丢弃
    @Test
    public void runBatchCancelDuringProbe() {
        List<Integer> items = Collections.singletonList(1);
        final AtomicBoolean cancel = new AtomicBoolean(false);
        final AtomicInteger delivered = new AtomicInteger(0);
        NodeDelay.runBatch(items, 1,
                new Function<Integer, NodeDelay.Result>() {
                    @Override
                    public NodeDelay.Result apply(Integer t) {
                        cancel.set(true);
                        return NodeDelay.Result.ok(5, 1L);
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return cancel.get();
                    }
                },
                new BiConsumer<Integer, NodeDelay.Result>() {
                    @Override
                    public void accept(Integer t, NodeDelay.Result r) {
                        delivered.incrementAndGet();
                    }
                });
        assertEquals(0, delivered.get());
    }

    // runBatch: probe 抛异常 -> FAILED 投递
    @Test
    public void runBatchProbeThrows() {
        List<Integer> items = Collections.singletonList(7);
        final NodeDelay.Result[] got = new NodeDelay.Result[1];
        NodeDelay.runBatch(items, 1,
                new Function<Integer, NodeDelay.Result>() {
                    @Override
                    public NodeDelay.Result apply(Integer t) {
                        throw new RuntimeException("boom");
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return false;
                    }
                },
                new BiConsumer<Integer, NodeDelay.Result>() {
                    @Override
                    public void accept(Integer t, NodeDelay.Result r) {
                        got[0] = r;
                    }
                });
        assertNotNull(got[0]);
        assertEquals(NodeDelay.Status.FAILED, got[0].status);
    }

    // runBatch: 回调抛异常 -> 其它仍投递
    @Test
    public void runBatchCallbackThrows() {
        List<Integer> items = new ArrayList<>();
        for (int i = 0; i < 5; i++) items.add(i);
        final AtomicInteger delivered = new AtomicInteger(0);
        NodeDelay.runBatch(items, 1,
                new Function<Integer, NodeDelay.Result>() {
                    @Override
                    public NodeDelay.Result apply(Integer t) {
                        return NodeDelay.Result.ok(1, 1L);
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return false;
                    }
                },
                new BiConsumer<Integer, NodeDelay.Result>() {
                    @Override
                    public void accept(Integer t, NodeDelay.Result r) {
                        if (t == 0) throw new RuntimeException("cb");
                        delivered.incrementAndGet();
                    }
                });
        assertEquals(4, delivered.get());
    }

    // runBatch: 空/null 列表不崩溃
    @Test
    public void runBatchEmpty() {
        NodeDelay.runBatch(new ArrayList<Integer>(), 4,
                new Function<Integer, NodeDelay.Result>() {
                    @Override
                    public NodeDelay.Result apply(Integer t) {
                        return NodeDelay.Result.ok(1, 1L);
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return false;
                    }
                },
                new BiConsumer<Integer, NodeDelay.Result>() {
                    @Override
                    public void accept(Integer t, NodeDelay.Result r) {
                    }
                });
        NodeDelay.runBatch(null, 4,
                new Function<Integer, NodeDelay.Result>() {
                    @Override
                    public NodeDelay.Result apply(Integer t) {
                        return NodeDelay.Result.ok(1, 1L);
                    }
                },
                new BooleanSupplier() {
                    @Override
                    public boolean getAsBoolean() {
                        return false;
                    }
                },
                new BiConsumer<Integer, NodeDelay.Result>() {
                    @Override
                    public void accept(Integer t, NodeDelay.Result r) {
                    }
                });
    }

    // runBatch: 并发数钳制
    @Test
    public void runBatchConcurrencyClamp() {
        List<Integer> items = new ArrayList<>();
        for (int i = 0; i < 8; i++) items.add(i);
        final AtomicInteger delivered = new AtomicInteger(0);
        Function<Integer, NodeDelay.Result> probe = new Function<Integer, NodeDelay.Result>() {
            @Override
            public NodeDelay.Result apply(Integer t) {
                return NodeDelay.Result.ok(1, 1L);
            }
        };
        BooleanSupplier cancelled = new BooleanSupplier() {
            @Override
            public boolean getAsBoolean() {
                return false;
            }
        };
        BiConsumer<Integer, NodeDelay.Result> cb = new BiConsumer<Integer, NodeDelay.Result>() {
            @Override
            public void accept(Integer t, NodeDelay.Result r) {
                delivered.incrementAndGet();
            }
        };
        NodeDelay.runBatch(items, 0, probe, cancelled, cb);
        assertEquals(8, delivered.get());
        delivered.set(0);
        NodeDelay.runBatch(items, 1000, probe, cancelled, cb);
        assertEquals(8, delivered.get());
    }

    // Result 构造与 equals
    @Test
    public void resultConstruction() {
        NodeDelay.Result r = new NodeDelay.Result(null, 5, 1L);
        assertEquals(NodeDelay.Status.FAILED, r.status);
        assertEquals(0, r.delayMs);

        NodeDelay.Result r2 = new NodeDelay.Result(NodeDelay.Status.OK, 0, 1L);
        assertEquals(1, r2.delayMs);

        NodeDelay.Result a = NodeDelay.Result.ok(10, 100L);
        NodeDelay.Result b = NodeDelay.Result.ok(10, 100L);
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals(NodeDelay.Result.ok(11, 100L)));
    }
}
