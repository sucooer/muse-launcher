package com.seekstars.muselauncher;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 按账号 id 保存重资源的注册表（WebView 等），带 LRU 容量上限：
 * touchAndEvict 把指定 id 标记为最近使用，超过容量时从最旧开始驱逐。
 * 纯 Java 实现，可单元测试；驱逐决策与资源销毁（Android 侧）解耦。
 */
public class LruAccountRegistry<T> {

    private int maxAlive;
    /** accessOrder=true：get/put 都会刷新访问顺序， eldest 是最久未用 */
    private final LinkedHashMap<Long, T> map = new LinkedHashMap<>(16, 0.75f, true);

    public LruAccountRegistry(int maxAlive) {
        this.maxAlive = Math.max(1, maxAlive);
    }

    public T get(long id) {
        return map.get(id);
    }

    public void put(long id, T value) {
        map.put(id, value);
    }

    public T remove(long id) {
        return map.remove(id);
    }

    public boolean contains(long id) {
        return map.containsKey(id);
    }

    public int size() {
        return map.size();
    }

    public int capacity() {
        return maxAlive;
    }

    /** 账号增减后动态调整上限；只改上限不立即驱逐，驱逐仍由 touchAndEvict 决策。 */
    public void setMaxAlive(int maxAlive) {
        this.maxAlive = Math.max(1, maxAlive);
    }

    /** 副本，供遍历时安全使用（例如在 Android 侧做可见性切换 / 崩溃匹配） */
    public Map<Long, T> snapshot() {
        return new HashMap<>(map);
    }

    /**
     * 放入（或刷新）id 对应的资源并标记为最近使用；若总量超出 maxAlive，
     * 从最久未用的开始返回应驱逐的 id。返回列表永远不包含 id 本身。
     */
    public List<Long> touchAndEvict(long id, T value) {
        return touchAndEvict(id, value, null);
    }

    /**
     * 放入（或刷新）id 对应的资源并标记为最近使用；若总量超出 maxAlive，
     * 从最久未用的非受保护项开始返回应驱逐的 id。受保护项（如当前激活工作组成员）和 id 本身绝不会被驱逐。
     */
    public List<Long> touchAndEvict(long id, T value, Set<Long> protectedIds) {
        return new ArrayList<>(touchAndEvictEntries(id, value, protectedIds).keySet());
    }

    /** 按驱逐顺序交还已移除的资源，供调用方销毁；无需再次 remove。 */
    public Map<Long, T> touchAndEvictEntries(long id, T value, Set<Long> protectedIds) {
        map.put(id, value); // accessOrder=true：put 同时刷新为最新
        Map<Long, T> evicted = evictionCandidates(id, protectedIds);
        for (long key : evicted.keySet()) map.remove(key);
        return evicted;
    }

    /** 异步交接时只选候选页，确认后才移除，避免失败的交接刷新访问顺序。 */
    Map<Long, T> evictionCandidates(long id, Set<Long> protectedIds) {
        Map<Long, T> evicted = new LinkedHashMap<>();
        for (Map.Entry<Long, T> entry : map.entrySet()) {
            if (map.size() - evicted.size() <= maxAlive) break;
            Long key = entry.getKey();
            if (key == null || key == id) continue;
            if (protectedIds != null && protectedIds.contains(key)) continue;
            evicted.put(key, entry.getValue());
        }
        return evicted;
    }
}
