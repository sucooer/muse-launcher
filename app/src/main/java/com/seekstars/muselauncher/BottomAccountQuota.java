package com.seekstars.muselauncher;

import java.util.List;

/**
 * 底部账号栏的免费额度（周额）剩余百分比计算。
 *
 * 数据来源：MergedPoolStore.PoolMemberStats.weeklyPercentUsed（池桥接探测
 * Muse subscription.usage 后写入，-1 = 尚未探测）。非池账号没有现成的
 * 额度探测/持久化字段，返回 -1 显示「剩 --」，不编造数据。
 *
 * 合并池口径：各成员剩余百分比的平均值（只算已探测成员）。调度本身是
 * 周额优先、逐个成员轮转，平均剩余最能反映池整体还剩多少免费额度；
 * 全部成员未探测时返回 -1。
 */
final class BottomAccountQuota {

    private BottomAccountQuota() {
    }

    /** 单个池成员的剩余百分比；未探测返回 -1。重置时间已过视为已恢复 100%。 */
    static int memberRemainingPercent(MergedPoolStore.PoolMemberStats st, long nowMs) {
        if (st == null || st.weeklyPercentUsed < 0) return -1;
        int used = MergedPoolStore.effectiveWeeklyPercent(st, nowMs);
        return clampPercent(100 - used);
    }

    /** 合并池汇总剩余：已探测成员剩余百分比的平均（四舍五入）；无数据返回 -1。 */
    static int poolRemainingPercent(MergedPoolStore.MergedAccountPool pool, long nowMs) {
        if (pool == null || pool.memberAccountIds == null) return -1;
        long sum = 0;
        int count = 0;
        for (Long id : pool.memberAccountIds) {
            if (id == null) continue;
            MergedPoolStore.PoolMemberStats st =
                    pool.memberStats == null ? null : pool.memberStats.get(String.valueOf(id));
            int rem = memberRemainingPercent(st, nowMs);
            if (rem >= 0) {
                sum += rem;
                count++;
            }
        }
        if (count == 0) return -1;
        return clampPercent((int) Math.round(sum / (double) count));
    }

    /** 账号剩余：账号在某个池里时用其成员统计；不在池里无数据返回 -1。 */
    static int accountRemainingPercent(List<MergedPoolStore.MergedAccountPool> pools,
                                       long accountId, long nowMs) {
        if (pools == null) return -1;
        for (MergedPoolStore.MergedAccountPool pool : pools) {
            if (pool == null || pool.memberAccountIds == null) continue;
            if (!pool.memberAccountIds.contains(accountId)) continue;
            MergedPoolStore.PoolMemberStats st =
                    pool.memberStats == null ? null : pool.memberStats.get(String.valueOf(accountId));
            return memberRemainingPercent(st, nowMs);
        }
        return -1;
    }

    static int clampPercent(int v) {
        return Math.max(0, Math.min(100, v));
    }
}
