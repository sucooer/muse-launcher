package com.seekstars.muselauncher;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NodeDelayStoreTest {

    // 构造 Subscription（同包可访问 package-private 构造）
    private static SubscriptionStore.Subscription sub(long id, String name, long updatedAt, List<String> nodes) {
        SubscriptionStore.Subscription s = new SubscriptionStore.Subscription(id, name);
        s.updatedAt = updatedAt;
        s.nodeNames = nodes;
        return s;
    }

    // put + load 往返，含 emoji/管道/空格
    @Test
    public void putLoadRoundTrip() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        String gen = "g1";
        String n1 = "\uD83C\uDDED\uD83C\uDDEF HK | 01";
        String n2 = "plain";
        store.put(1L, gen, n1, NodeDelay.Result.ok(42, 100L));
        store.put(1L, gen, n2, NodeDelay.Result.of(NodeDelay.Status.TIMEOUT, 200L));

        Map<String, NodeDelay.Result> m = store.load(1L, gen, Arrays.asList(n1, n2));
        assertEquals(2, m.size());
        assertEquals(NodeDelay.Status.OK, m.get(n1).status);
        assertEquals(42, m.get(n1).delayMs);
        assertEquals(NodeDelay.Status.TIMEOUT, m.get(n2).status);
    }

    // 所有状态往返
    @Test
    public void allStatusesRoundTrip() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        String gen = "g";
        NodeDelay.Status[] all = NodeDelay.Status.values();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < all.length; i++) {
            String name = "n" + i;
            names.add(name);
            store.put(2L, gen, name, NodeDelay.Result.of(all[i], 10L));
        }
        Map<String, NodeDelay.Result> m = store.load(2L, gen, names);
        assertEquals(all.length, m.size());
        for (int i = 0; i < all.length; i++) {
            assertEquals(all[i], m.get("n" + i).status);
        }
    }

    // 新实例共享 kv 仍可读
    @Test
    public void survivesNewInstance() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore s1 = new NodeDelayStore(kv);
        s1.put(3L, "g", "node", NodeDelay.Result.ok(7, 1L));
        NodeDelayStore s2 = new NodeDelayStore(kv);
        Map<String, NodeDelay.Result> m = s2.load(3L, "g", Collections.singletonList("node"));
        assertEquals(1, m.size());
        assertEquals(7, m.get("node").delayMs);
    }

    // generation 不匹配 -> 空并清除
    @Test
    public void generationMismatchClears() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        store.put(4L, "old", "node", NodeDelay.Result.ok(5, 1L));
        Map<String, NodeDelay.Result> m = store.load(4L, "new", Collections.singletonList("node"));
        assertTrue(m.isEmpty());
        // 旧 gen 再读也为空
        Map<String, NodeDelay.Result> m2 = store.load(4L, "old", Collections.singletonList("node"));
        assertTrue(m2.isEmpty());
    }

    // 消失节点被剪枝并持久化
    @Test
    public void pruneDisappearedNodes() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        store.put(5L, "g", "a", NodeDelay.Result.ok(1, 1L));
        store.put(5L, "g", "b", NodeDelay.Result.ok(2, 1L));
        Map<String, NodeDelay.Result> m = store.load(5L, "g", Collections.singletonList("a"));
        assertEquals(1, m.size());
        assertTrue(m.containsKey("a"));
        // 再次 load 传 null，仍只剩 a
        Map<String, NodeDelay.Result> m2 = store.load(5L, "g", null);
        assertEquals(1, m2.size());
        assertTrue(m2.containsKey("a"));
    }

    // 新 generation 从头开始
    @Test
    public void newGenerationStartsFresh() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        store.put(6L, "g1", "a", NodeDelay.Result.ok(1, 1L));
        store.put(6L, "g2", "b", NodeDelay.Result.ok(2, 1L));
        Map<String, NodeDelay.Result> m = store.load(6L, "g2", Arrays.asList("a", "b"));
        assertEquals(1, m.size());
        assertTrue(m.containsKey("b"));
    }

    // clear
    @Test
    public void clearRemovesAll() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        store.put(7L, "g", "a", NodeDelay.Result.ok(1, 1L));
        store.clear(7L);
        Map<String, NodeDelay.Result> m = store.load(7L, "g", Collections.singletonList("a"));
        assertTrue(m.isEmpty());
    }

    // 损坏 JSON -> 空，不崩溃
    @Test
    public void corruptJson() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        kv.putString("sub_7", "not json");
        NodeDelayStore store = new NodeDelayStore(kv);
        Map<String, NodeDelay.Result> m = store.load(7L, "g", Collections.singletonList("a"));
        assertTrue(m.isEmpty());
    }

    // 未知状态条目被跳过
    @Test
    public void unknownStatusSkipped() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        String json = "{\"gen\":\"g\",\"results\":{"
                + "\"a\":{\"s\":\"OK\",\"ms\":5,\"at\":1},"
                + "\"b\":{\"s\":\"WEIRD\",\"ms\":5,\"at\":1}}}";
        kv.putString("sub_8", json);
        NodeDelayStore store = new NodeDelayStore(kv);
        Map<String, NodeDelay.Result> m = store.load(8L, "g", Arrays.asList("a", "b"));
        assertEquals(1, m.size());
        assertTrue(m.containsKey("a"));
    }

    // generation: updatedAt 变化
    @Test
    public void generationChangesWithUpdatedAt() {
        SubscriptionStore.Subscription s1 = sub(1L, "n", 100L, Collections.singletonList("a"));
        SubscriptionStore.Subscription s2 = sub(1L, "n", 200L, Collections.singletonList("a"));
        String g1 = NodeDelayStore.generation(null, s1);
        String g2 = NodeDelayStore.generation(null, s2);
        assertFalse(g1.equals(g2));
    }

    // generation: nodeNames 变化
    @Test
    public void generationChangesWithNodes() {
        SubscriptionStore.Subscription s1 = sub(1L, "n", 100L, Collections.singletonList("a"));
        SubscriptionStore.Subscription s2 = sub(1L, "n", 100L, Arrays.asList("a", "b"));
        String g1 = NodeDelayStore.generation(null, s1);
        String g2 = NodeDelayStore.generation(null, s2);
        assertFalse(g1.equals(g2));
    }

    // generation: 相同输入相同输出
    @Test
    public void generationStable() {
        SubscriptionStore.Subscription s1 = sub(1L, "n", 100L, Arrays.asList("a", "b"));
        SubscriptionStore.Subscription s2 = sub(1L, "n", 100L, Arrays.asList("a", "b"));
        assertEquals(NodeDelayStore.generation(null, s1), NodeDelayStore.generation(null, s2));
    }

    // generation: 不含节点名
    @Test
    public void generationNoNodeName() {
        SubscriptionStore.Subscription s = sub(1L, "n", 100L, Collections.singletonList("SECRETNODE"));
        String g = NodeDelayStore.generation(null, s);
        assertFalse(g.contains("SECRETNODE"));
    }

    // generation: null 订阅 -> ""
    @Test
    public void generationNull() {
        assertEquals("", NodeDelayStore.generation(null, null));
    }

    // 不同订阅互不影响
    @Test
    public void separateSubscriptions() {
        AccountsStoreTest.FakeKv kv = new AccountsStoreTest.FakeKv();
        NodeDelayStore store = new NodeDelayStore(kv);
        store.put(10L, "g", "a", NodeDelay.Result.ok(1, 1L));
        store.put(11L, "g", "a", NodeDelay.Result.ok(2, 1L));
        Map<String, NodeDelay.Result> m10 = store.load(10L, "g", Collections.singletonList("a"));
        Map<String, NodeDelay.Result> m11 = store.load(11L, "g", Collections.singletonList("a"));
        assertEquals(1, m10.get("a").delayMs);
        assertEquals(2, m11.get("a").delayMs);
        store.clear(10L);
        Map<String, NodeDelay.Result> m10b = store.load(10L, "g", Collections.singletonList("a"));
        assertTrue(m10b.isEmpty());
        Map<String, NodeDelay.Result> m11b = store.load(11L, "g", Collections.singletonList("a"));
        assertEquals(1, m11b.size());
    }
}
