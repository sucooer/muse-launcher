package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Collections;

public class BottomAccountQuotaTest {

    private static MergedPoolStore.PoolMemberStats stats(int used, long resetAt) {
        MergedPoolStore.PoolMemberStats st = new MergedPoolStore.PoolMemberStats();
        st.weeklyPercentUsed = used;
        st.weeklyResetAtMs = resetAt;
        return st;
    }

    @Test
    public void memberRemaining() {
        assertEquals(15, BottomAccountQuota.memberRemainingPercent(stats(85, 0), 1000));
        assertEquals(100, BottomAccountQuota.memberRemainingPercent(stats(0, 0), 1000));
        assertEquals(0, BottomAccountQuota.memberRemainingPercent(stats(130, 0), 1000));
        assertEquals(-1, BottomAccountQuota.memberRemainingPercent(stats(-1, 0), 1000));
        assertEquals(-1, BottomAccountQuota.memberRemainingPercent(null, 1000));
        // 重置时间已过 -> 已恢复
        assertEquals(100, BottomAccountQuota.memberRemainingPercent(stats(90, 500), 1000));
    }

    @Test
    public void poolAverageOfKnownMembers() {
        MergedPoolStore.MergedAccountPool pool = new MergedPoolStore.MergedAccountPool();
        pool.memberAccountIds.add(1L);
        pool.memberAccountIds.add(2L);
        pool.memberAccountIds.add(3L);
        pool.memberStats.put("1", stats(85, 0));   // 剩 15
        pool.memberStats.put("2", stats(54, 0));   // 剩 46
        pool.memberStats.put("3", stats(-1, 0));   // 未探测，不计入
        assertEquals(31, BottomAccountQuota.poolRemainingPercent(pool, 1000)); // (15+46)/2=30.5->31
    }

    @Test
    public void poolUnknownWhenNoData() {
        MergedPoolStore.MergedAccountPool pool = new MergedPoolStore.MergedAccountPool();
        pool.memberAccountIds.add(1L);
        assertEquals(-1, BottomAccountQuota.poolRemainingPercent(pool, 1000));
        assertEquals(-1, BottomAccountQuota.poolRemainingPercent(null, 1000));
    }

    @Test
    public void accountOutsidePoolUnknown() {
        assertEquals(-1, BottomAccountQuota.accountRemainingPercent(
                Collections.emptyList(), 42L, 1000));
        MergedPoolStore.MergedAccountPool pool = new MergedPoolStore.MergedAccountPool();
        pool.memberAccountIds.add(7L);
        pool.memberStats.put("7", stats(85, 0));
        assertEquals(15, BottomAccountQuota.accountRemainingPercent(
                Collections.singletonList(pool), 7L, 1000));
        assertEquals(-1, BottomAccountQuota.accountRemainingPercent(
                Collections.singletonList(pool), 8L, 1000));
    }
}
