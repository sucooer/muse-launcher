package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class QuotaDiscoveryTest {
    private static final String SEED = "0123456789abcdef0123456789abcdef01234567";

    @Test
    public void validSubActionId_formatOnly() {
        assertTrue(MergedPoolBridgeHelper.isValidSubActionId(SEED));
        assertTrue(MergedPoolBridgeHelper.isValidSubActionId(
                MergedPoolBridgeHelper.DEFAULT_SUBSCRIPTION_ACTION_ID));
        assertFalse(MergedPoolBridgeHelper.isValidSubActionId(null));
        assertFalse(MergedPoolBridgeHelper.isValidSubActionId(""));
        assertFalse(MergedPoolBridgeHelper.isValidSubActionId("xyz"));
        assertFalse(MergedPoolBridgeHelper.isValidSubActionId(SEED.toUpperCase()));
        assertFalse(MergedPoolBridgeHelper.isValidSubActionId(SEED + "g"));
    }

    @Test
    public void usableSeed_freshNonDefaultOnly() {
        long now = 1_700_000_000_000L;
        assertTrue(MergedPoolBridgeHelper.isUsableSeed(SEED, now - 1000L, now));
        assertFalse(MergedPoolBridgeHelper.isUsableSeed(
                MergedPoolBridgeHelper.DEFAULT_SUBSCRIPTION_ACTION_ID, now - 1000L, now));
        assertFalse(MergedPoolBridgeHelper.isUsableSeed(
                SEED, now - 25L * 60L * 60L * 1000L, now));
        assertFalse(MergedPoolBridgeHelper.isUsableSeed(SEED, 0L, now));
        assertFalse(MergedPoolBridgeHelper.isUsableSeed(SEED, now + 1000L, now));
        assertFalse(MergedPoolBridgeHelper.isUsableSeed(null, now, now));
    }

    @Test
    public void standaloneScript_subpageFirstSingleFlightScan() {
        String js = MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                3L, null, true, false);
        assertTrue(js.contains("'/subscriptions'"));
        assertTrue(js.contains("sa subpage q "));
        assertTrue(js.contains("AbortController"));
        assertTrue(js.contains("sa prog "));
        assertTrue(js.contains("sa scan timeout "));
        assertTrue(js.contains("sa skip 0"));
        assertTrue(js.contains("sa skip host"));
        assertTrue(js.contains("QUOTA_ACTION_FOUND"));
        assertTrue(js.contains("QUOTA_ACTION_MISS"));
        assertTrue(js.contains("QUOTA_ACTION_STALE"));
        assertTrue(js.contains("window.__museSaAllow=ALLOW_SCAN"));
        assertTrue(js.contains("var ALLOW_SCAN=true"));
        // 订阅页 chunk 优先于当前页 chunk 进队列
        assertTrue(js.indexOf("priority.forEach(addUrl)")
                < js.indexOf("initial.forEach(addUrl)"));
    }

    @Test
    public void standaloneScript_seedInjectedAndScanDenied() {
        String js = MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                4L, SEED, false, true);
        assertTrue(js.contains(SEED));
        assertTrue(js.contains("var ALLOW_SCAN=false"));
        assertTrue(js.contains("sa wait seed"));
        // 失效/非法种子不注入
        String bad = MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                4L, "not-an-id", false, true);
        assertFalse(bad.contains("not-an-id"));
        String def = MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                4L, MergedPoolBridgeHelper.DEFAULT_SUBSCRIPTION_ACTION_ID, false, true);
        assertFalse(def.contains("SEED_ACT=\""
                + MergedPoolBridgeHelper.DEFAULT_SUBSCRIPTION_ACTION_ID));
    }

    @Test
    public void poolBridgeScript_sharesDiscoveryLogicAndSeed() {
        String js = MergedPoolBridgeHelper.buildStartBridgeScript(
                "pool1", "P", 5L, SEED, false);
        assertTrue(js.contains(SEED));
        assertTrue(js.contains("var ALLOW_SCAN=false"));
        assertTrue(js.contains("'/subscriptions'"));
        assertTrue(js.contains("sa subpage q "));
        assertTrue(js.contains("AbortController"));
        assertTrue(js.contains("async function discoverSubActionId()"));
        assertTrue(js.contains("QUOTA_ACTION_FOUND"));
    }

    @Test
    public void discoveryScript_turbopackActionCandidates() {
        // Turbopack: (0,t.createServerReference)("<42hex>",...,"
        // fetchSubscriptionAction")，候选逐个 POST 验证
        assertTrue(MergedPoolBridgeHelper.isValidSubActionId(SEED + "ab"));
        String js = MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                3L, null, true, false);
        assertTrue(js.contains("saExtractIds"));
        assertTrue(js.contains("fetchSubscriptionAction"));
        assertTrue(js.contains("sa name len "));
        assertTrue(js.contains("csr "));
        assertTrue(js.contains("exact "));
        assertTrue(js.contains("sa cand "));
        assertTrue(js.contains("sa try "));
        String pool = MergedPoolBridgeHelper.buildStartBridgeScript(
                "pool1", "P", 5L, null, true);
        assertTrue(pool.contains("saExtractIds"));
        assertTrue(pool.contains("fetchSubscriptionAction"));
    }

    @Test
    public void seedAndClearScripts() {
        String seed = MergedPoolBridgeHelper.buildSeedQuotaActionScript(SEED);
        assertTrue(seed.contains(SEED));
        assertTrue(seed.contains("__museSubActionId"));
        String clear = MergedPoolBridgeHelper.buildClearQuotaActionScript(SEED);
        assertTrue(clear.contains("__museSaStaleId"));
        assertTrue(clear.contains("removeItem('__museSubActionId')"));
    }

    @Test
    public void usageProbe_learnedActionReportedForSeedReuse() {
        String js = MergedPoolBridgeHelper.buildUsageProbeScript(12L);
        assertTrue(js.contains("reportAction(action)"));
        assertTrue(js.contains("reportAction(xhr.__museAct)"));
        assertTrue(js.contains("QUOTA_ACTION_FOUND"));
        assertTrue(js.contains("__museReportedAction"));
    }

    @Test
    public void standaloneScript_seedSuccessReportsFound() {
        String js = MergedPoolBridgeHelper.buildStandaloneQuotaProbeScript(
                3L, SEED, false, true);
        assertTrue(js.contains(
                "reportEvt('QUOTA_ACTION_FOUND',{actionId:seed})"));
    }

    @Test
    public void parsePoolEvent_actionFoundCarriesId() {
        String json = "{\"__musePool\":true,\"poolId\":\"\",\"accountId\":3,"
                + "\"type\":\"QUOTA_ACTION_FOUND\",\"actionId\":\"" + SEED + "\"}";
        MergedPoolBridgeHelper.ParsedPoolEvent ev =
                MergedPoolBridgeHelper.parsePoolEvent(json);
        assertEquals("QUOTA_ACTION_FOUND", ev.type);
        assertEquals(SEED, ev.actionId);
        assertEquals(3L, ev.accountId);
    }
}
