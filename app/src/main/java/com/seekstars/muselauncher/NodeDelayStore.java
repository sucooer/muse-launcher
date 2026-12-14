package com.seekstars.muselauncher;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;

/**
 * 节点延迟结果的持久化。按订阅 id 分 key 存储，并用 generation 指纹自动失效旧结果。
 * 本类不做任何日志输出：节点名与结果属于敏感信息。
 */
public final class NodeDelayStore {

    private static final String PREFS_NAME = "node_delays";

    private final KeyValueStore kv;

    public NodeDelayStore(Context ctx) {
        this(new SharedPreferencesStore(ctx, PREFS_NAME));
    }

    public NodeDelayStore(KeyValueStore kv) {
        this.kv = kv;
    }

    private static String key(long subscriptionId) {
        return "sub_" + subscriptionId;
    }

    /**
     * 计算订阅缓存指纹：updatedAt + 缓存文件长度 + 修改时间 + 节点名列表哈希前 16 位。
     * 订阅刷新会改变 updatedAt 或缓存文件，旧结果自然失效，无需 SubscriptionStore 感知延迟数据；
     * 哈希覆盖“同一毫秒内刷新但节点不同”的边界情况。返回值不含节点名本身。
     */
    public static String generation(SubscriptionStore store, SubscriptionStore.Subscription s) {
        if (s == null) return "";
        long updatedAt = s.updatedAt;
        long len = 0;
        long mtime = 0;
        if (store != null) {
            try {
                File f = store.cacheFile(s.id);
                if (f != null && f.exists()) {
                    len = f.length();
                    mtime = f.lastModified();
                }
            } catch (Exception ignored) {
            }
        }
        String hash = "";
        try {
            List<String> names = s.nodeNames;
            if (names != null) {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                for (String n : names) {
                    if (n == null) n = "";
                    md.update(n.getBytes("UTF-8"));
                    md.update((byte) 0);
                }
                byte[] d = md.digest();
                StringBuilder sb = new StringBuilder(16);
                for (int i = 0; i < 8; i++) {
                    int v = d[i] & 0xFF;
                    sb.append(Character.forDigit((v >> 4) & 0xF, 16));
                    sb.append(Character.forDigit(v & 0xF, 16));
                }
                hash = sb.toString();
            }
        } catch (Exception ignored) {
        }
        return updatedAt + ":" + len + ":" + mtime + ":" + hash;
    }

    public synchronized Map<String, NodeDelay.Result> load(long subscriptionId, String generation,
                                                           Collection<String> currentNodes) {
        Map<String, NodeDelay.Result> out = new LinkedHashMap<>();
        String raw = kv.getString(key(subscriptionId), "");
        if (raw == null || raw.isEmpty()) return out;
        JSONObject root;
        try {
            root = new JSONObject(raw);
        } catch (Exception e) {
            return out;
        }
        String gen = root.optString("gen", "");
        if (generation == null) generation = "";
        if (!generation.equals(gen)) {
            // 指纹不匹配：清空该订阅的旧结果。
            kv.putString(key(subscriptionId), "");
            return out;
        }
        JSONObject results = root.optJSONObject("results");
        if (results == null) return out;

        Set<String> current = currentNodes == null ? null : new HashSet<>(currentNodes);
        boolean pruned = false;
        Iterator<String> it = results.keys();
        while (it.hasNext()) {
            String node = it.next();
            if (current != null && !current.contains(node)) {
                pruned = true;
                continue;
            }
            JSONObject o = results.optJSONObject(node);
            if (o == null) continue;
            String st = o.optString("s", "");
            NodeDelay.Status status;
            try {
                status = NodeDelay.Status.valueOf(st);
            } catch (Exception e) {
                continue; // 未知状态：跳过
            }
            int ms = o.optInt("ms", 0);
            long at = o.optLong("at", 0L);
            out.put(node, new NodeDelay.Result(status, ms, at));
        }
        if (pruned) {
            persist(subscriptionId, generation, out);
        }
        return out;
    }

    public synchronized Map<String, NodeDelay.Result> load(SubscriptionStore store,
                                                           SubscriptionStore.Subscription s) {
        if (s == null) return new LinkedHashMap<>();
        return load(s.id, generation(store, s), s.nodeNames);
    }

    public synchronized void put(long subscriptionId, String generation, String nodeName,
                                 NodeDelay.Result result) {
        if (nodeName == null || result == null) return;
        if (generation == null) generation = "";
        Map<String, NodeDelay.Result> cur = new LinkedHashMap<>();
        String raw = kv.getString(key(subscriptionId), "");
        if (raw != null && !raw.isEmpty()) {
            try {
                JSONObject root = new JSONObject(raw);
                if (generation.equals(root.optString("gen", ""))) {
                    JSONObject results = root.optJSONObject("results");
                    if (results != null) {
                        Iterator<String> it = results.keys();
                        while (it.hasNext()) {
                            String node = it.next();
                            JSONObject o = results.optJSONObject(node);
                            if (o == null) continue;
                            try {
                                NodeDelay.Status st = NodeDelay.Status.valueOf(o.optString("s", ""));
                                cur.put(node, new NodeDelay.Result(st, o.optInt("ms", 0),
                                        o.optLong("at", 0L)));
                            } catch (Exception ignored) {
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        cur.put(nodeName, result);
        persist(subscriptionId, generation, cur);
    }

    public synchronized void clear(long subscriptionId) {
        // KeyValueStore 无 remove，用空串覆盖即视为清除。
        kv.putString(key(subscriptionId), "");
    }

    private void persist(long subscriptionId, String generation,
                         Map<String, NodeDelay.Result> results) {
        try {
            JSONObject root = new JSONObject();
            root.put("gen", generation == null ? "" : generation);
            JSONObject rs = new JSONObject();
            for (Map.Entry<String, NodeDelay.Result> e : results.entrySet()) {
                NodeDelay.Result r = e.getValue();
                if (r == null) continue;
                JSONObject o = new JSONObject();
                o.put("s", r.status.name());
                o.put("ms", r.delayMs);
                o.put("at", r.testedAt);
                rs.put(e.getKey(), o);
            }
            root.put("results", rs);
            kv.putString(key(subscriptionId), root.toString());
        } catch (Exception ignored) {
        }
    }
}
