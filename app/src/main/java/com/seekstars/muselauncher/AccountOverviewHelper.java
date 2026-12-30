package com.seekstars.muselauncher;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 账号全局概览与精准提醒去重助手（纯 Java，零 Android 依赖）。
 *
 * 规则：
 * - 严格区分「24小时内重置 / 正常 / 限频或周额耗尽 / 重置时间未知 / 休眠」；
 * - 休眠账号单列计数，绝不参与自动刷新或后台唤醒；
 * - 同一可观察事件按 (accountId, eventType, signature) 严格去重，确保仅开通知时不重复刷屏。
 */
public final class AccountOverviewHelper {

    public static final long SOON_WINDOW_MS = 24L * 60L * 60L * 1000L;

    public enum FilterBucket {
        ALL,
        RESETTING_SOON,
        EXHAUSTED_OR_COOLING,
        NORMAL,
        UNKNOWN_RESET,
        HIBERNATED
    }

    public static final class OverviewItem {
        public final long accountId;
        public final String name;
        public final boolean logged;
        public final boolean hibernated;
        public final int weeklyPercentUsed;
        public final long weeklyResetAtMs;
        public final long cooldownUntilMs;
        public final String topupLabel;
        public final FilterBucket bucket;
        public final long remainingToResetMs;

        public OverviewItem(long accountId, String name, boolean logged, boolean hibernated,
                            int weeklyPercentUsed, long weeklyResetAtMs, long cooldownUntilMs,
                            String topupLabel, FilterBucket bucket, long remainingToResetMs) {
            this.accountId = accountId;
            this.name = name == null ? "" : name;
            this.logged = logged;
            this.hibernated = hibernated;
            this.weeklyPercentUsed = weeklyPercentUsed;
            this.weeklyResetAtMs = weeklyResetAtMs;
            this.cooldownUntilMs = cooldownUntilMs;
            this.topupLabel = topupLabel == null ? "" : topupLabel;
            this.bucket = bucket;
            this.remainingToResetMs = remainingToResetMs;
        }
    }

    public static final class OverviewSummary {
        public final int activeCount;
        public final int loggedCount;
        public final int resettingSoonCount;
        public final int exhaustedOrCoolingCount;
        public final int unknownResetCount;
        public final int hibernatedCount;
        public final List<OverviewItem> items;

        public OverviewSummary(int activeCount, int loggedCount, int resettingSoonCount,
                               int exhaustedOrCoolingCount, int unknownResetCount,
                               int hibernatedCount, List<OverviewItem> items) {
            this.activeCount = activeCount;
            this.loggedCount = loggedCount;
            this.resettingSoonCount = resettingSoonCount;
            this.exhaustedOrCoolingCount = exhaustedOrCoolingCount;
            this.unknownResetCount = unknownResetCount;
            this.hibernatedCount = hibernatedCount;
            this.items = Collections.unmodifiableList(items);
        }
    }

    private AccountOverviewHelper() {
    }

    public static OverviewSummary buildOverview(List<Account> accounts,
                                                Map<Long, Long> cooldownUntilByAccount,
                                                long nowMs) {
        List<OverviewItem> out = new ArrayList<>();
        int active = 0;
        int logged = 0;
        int soon = 0;
        int exhausted = 0;
        int unknown = 0;
        int hibernated = 0;

        if (accounts != null) {
            for (Account a : accounts) {
                if (a == null) continue;
                long coolUntil = 0L;
                if (cooldownUntilByAccount != null) {
                    Long c = cooldownUntilByAccount.get(a.id);
                    if (c != null && c > nowMs) coolUntil = c;
                }
                long resetAt = a.weeklyResetAtMs;
                long rem = (resetAt > nowMs) ? (resetAt - nowMs) : -1L;

                FilterBucket bucket;
                if (a.hibernated) {
                    bucket = FilterBucket.HIBERNATED;
                    hibernated++;
                } else {
                    active++;
                    if (a.logged) logged++;
                    boolean isExhaustedOrCooling = a.weeklyPercentUsed >= 100 || coolUntil > nowMs;
                    if (isExhaustedOrCooling) {
                        bucket = FilterBucket.EXHAUSTED_OR_COOLING;
                        exhausted++;
                        if (rem > 0L && rem <= SOON_WINDOW_MS) {
                            soon++;
                        }
                    } else if (rem > 0L && rem <= SOON_WINDOW_MS) {
                        bucket = FilterBucket.RESETTING_SOON;
                        soon++;
                    } else if (rem > SOON_WINDOW_MS) {
                        bucket = FilterBucket.NORMAL;
                    } else {
                        bucket = FilterBucket.UNKNOWN_RESET;
                        unknown++;
                    }
                }

                out.add(new OverviewItem(
                        a.id,
                        a.name,
                        a.logged,
                        a.hibernated,
                        a.weeklyPercentUsed,
                        resetAt,
                        coolUntil,
                        a.topupLabel,
                        bucket,
                        rem));
            }
        }

        Collections.sort(out, new Comparator<OverviewItem>() {
            @Override
            public int compare(OverviewItem x, OverviewItem y) {
                if (x.hibernated != y.hibernated) return x.hibernated ? 1 : -1;
                boolean xHasReset = x.remainingToResetMs > 0L;
                boolean yHasReset = y.remainingToResetMs > 0L;
                if (xHasReset != yHasReset) return xHasReset ? -1 : 1;
                if (xHasReset) {
                    int cmp = Long.compare(x.remainingToResetMs, y.remainingToResetMs);
                    if (cmp != 0) return cmp;
                }
                if (x.logged != y.logged) return x.logged ? -1 : 1;
                return Long.compare(x.accountId, y.accountId);
            }
        });

        return new OverviewSummary(active, logged, soon, exhausted, unknown, hibernated, out);
    }

    public static List<OverviewItem> filter(List<OverviewItem> items,
                                            FilterBucket bucketFilter,
                                            String query,
                                            boolean includeHibernated) {
        List<OverviewItem> result = new ArrayList<>();
        if (items == null) return result;
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        FilterBucket f = bucketFilter == null ? FilterBucket.ALL : bucketFilter;

        for (OverviewItem it : items) {
            if (it == null) continue;
            if (f == FilterBucket.HIBERNATED) {
                if (!it.hibernated) continue;
            } else {
                if (it.hibernated && !includeHibernated) continue;
                if (f == FilterBucket.RESETTING_SOON) {
                    if (!(it.remainingToResetMs > 0L && it.remainingToResetMs <= SOON_WINDOW_MS)) continue;
                } else if (f != FilterBucket.ALL && it.bucket != f) {
                    continue;
                }
            }
            if (!q.isEmpty() && !it.name.toLowerCase(Locale.ROOT).contains(q)) {
                continue;
            }
            result.add(it);
        }
        return result;
    }

    /** 返回允许在概览或提醒中被观察/刷新的非休眠账号 ID 集合（绝不包含休眠账号）。 */
    public static List<Long> activeObservableAccountIds(List<Account> accounts) {
        List<Long> ids = new ArrayList<>();
        if (accounts == null) return ids;
        for (Account a : accounts) {
            if (a != null && !a.hibernated && a.id > 0L) {
                ids.add(a.id);
            }
        }
        return ids;
    }

    public static String formatRemainingShort(long remainingMs, boolean isZh) {
        if (remainingMs <= 0L) return isZh ? "未知" : "Unknown";
        long mins = Math.max(1L, remainingMs / 60_000L);
        long hours = mins / 60L;
        long days = hours / 24L;
        if (days > 0L) {
            long remH = hours % 24L;
            return isZh ? (days + "天" + remH + "小时") : (days + "d " + remH + "h");
        }
        if (hours > 0L) {
            long remM = mins % 60L;
            return isZh ? (hours + "小时" + remM + "分") : (hours + "h " + remM + "m");
        }
        return isZh ? (mins + "分钟") : (mins + "m");
    }

    /**
     * 同一可观察事件严格去重器（带上限 LRU），避免同一任务完成/审批/失败事件重复弹出系统通知。
     */
    public static final class NotificationEventDeduper {
        private final int maxEntries;
        private final LinkedHashMap<String, Long> seen;

        public NotificationEventDeduper() {
            this(512);
        }

        public NotificationEventDeduper(int maxEntries) {
            this.maxEntries = Math.max(16, maxEntries);
            this.seen = new LinkedHashMap<String, Long>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                    return size() > NotificationEventDeduper.this.maxEntries;
                }
            };
        }

        public synchronized boolean shouldNotifyOnce(long accountId, String eventType, String eventKey, long nowMs) {
            if (accountId <= 0L) return false;
            String normType = eventType == null ? "" : eventType.trim().toLowerCase(Locale.ROOT);
            String normKey = eventKey == null ? "" : eventKey.trim().replaceAll("\\s+", " ");
            if (normType.isEmpty() || normKey.isEmpty()) return false;
            String composite = accountId + "|" + normType + "|" + normKey;
            if (seen.containsKey(composite)) {
                return false;
            }
            seen.put(composite, nowMs);
            return true;
        }

        public synchronized void reset(long accountId, String type, String key) {
            seen.remove(accountId + "|" + type + "|" + key);
        }

        public synchronized void clear() {
            seen.clear();
        }

        public synchronized int size() {
            return seen.size();
        }
    }
}
