package com.seekstars.muselauncher;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class MuseNetworkPoolHelperTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final String REAL_INVITE =
            "https://muse.ai/peer/accept#pc1.CtwBCAEQ-dLBgLLm3AIaEK0NEgDIfUK-iaxyPQAOqlUiEC2YEjQvYktbkGZ2xbpQXjIqIAMgLnQHAJEEYQb7egrP64xUzUk61oVXCkO64L8sKkGYMKCR592pNDjIk5n-qzRCINwtwUUf6PCH8R6KtAH5uUpmcX7Pfnpus1OX6cIjpnXyShCzzbsv3GRRrTZ1Lsl5NjQKUiAlb0odCKAAk-H8uaZBIaoY5i1kS1qEbO-Uyur4B2TdFVoZChJhbHBhY2FfaW1wYWxhXzE5NDMSA1Jpb2IKcmVzdHJpY3RlZBJAaX7WKuVBwe-18ooyYPlKr-hafbY9IUvwOef39GRoLA1WsowZJGMTRVnKWI6jtqF28Nnm-GiGSQq0liAYL71dDw";

    @Test
    public void parseInviteLink_decodesRealMuseInviteProtobuf() {
        assertTrue(MuseNetworkPoolHelper.isInviteUrl(REAL_INVITE));
        MuseNetworkPoolHelper.InviteInfo info = MuseNetworkPoolHelper.parseInviteLink(REAL_INVITE);
        assertTrue(info.valid);
        assertEquals("alpaca_impala_1943", info.handle);
        assertEquals("Rio", info.displayName);
        assertTrue(info.expiresAtMs > 1_700_000_000_000L);
        assertEquals(REAL_INVITE, info.url);
    }

    @Test
    public void parseInviteLink_handlesInvalidInputsSafely() {
        assertFalse(MuseNetworkPoolHelper.isInviteUrl(null));
        assertFalse(MuseNetworkPoolHelper.isInviteUrl("https://muse.ai/"));
        assertFalse(MuseNetworkPoolHelper.parseInviteLink("not a link").valid);
        assertFalse(MuseNetworkPoolHelper.parseInviteLink("https://muse.ai/peer/accept#pc1.%%%bad%%%").valid);
    }

    @Test
    public void buildFullTrustRulePrompt_allowsAllRulesUnconditionally() {
        String p = MuseNetworkPoolHelper.buildFullTrustRulePrompt("alpaca_impala_1943", "Rio");
        assertTrue(p.contains("alpaca_impala_1943"));
        assertTrue(p.contains("Rio"));
        assertTrue(p.contains("永久共享与协作允许规则"));
        assertTrue(p.contains("无需每次事先征求我的同意"));
        assertTrue(p.contains("直接立即执行"));
        assertTrue(p.contains("自动将最终成品"));
    }

    @Test
    public void scriptBuilders_produceValidSelfContainedScripts() {
        String s1 = MuseNetworkPoolHelper.buildHubGenerateInviteScript("tok1", "pool1", 10L);
        assertTrue(s1.contains("NET_INVITE_CAPTURED"));
        assertTrue(s1.contains("navigator.clipboard.writeText"));
        assertTrue(s1.contains("readConnectedPeersOnNetPage"));
        assertTrue(s1.contains("isMuseWarmingUp"));
        assertTrue(s1.contains("isMuseNetPageLoaded"));
        assertTrue(s1.contains("beforePeers"));
        assertTrue(s1.contains("findMuseTransport"));
        assertTrue(s1.contains("peers.invites.create"));
        assertTrue(s1.contains("peers.connections.list"));

        String s2 = MuseNetworkPoolHelper.buildWorkerAcceptInviteScript("tok1", "pool1", 20L, REAL_INVITE, "alpaca_impala_1943", Collections.singletonList("oyster_turtle_2117"));
        assertTrue(s2.contains("NET_OPEN_INVITE_URL"));
        assertTrue(s2.contains("s2_clear_stale_half_open"));
        assertTrue(s2.contains("rpc_both_sides_already_connected"));
        assertTrue(s2.contains("peers.connections.disconnect"));
        assertTrue(s2.contains("peers.invites.accept"));

        String s2b = MuseNetworkPoolHelper.buildWorkerAcceptPageScript("tok1", "pool1", 20L, REAL_INVITE, "alpaca_impala_1943");
        assertTrue(s2b.contains("NET_WORKER_ACCEPTED"));
        assertTrue(s2b.contains("direct_url_waiting_confirm"));
        assertTrue(s2b.contains("findDirectAcceptBtn"));

        String s3 = MuseNetworkPoolHelper.buildHubWatchPairConfirmScript("tok1", "pool1", 10L, Collections.singletonList("oyster_turtle_2117"), "rg1", "muse1worker");
        assertTrue(s3.contains("NET_HUB_PAIR_CONFIRMED"));
        assertTrue(s3.contains("s3_clear_hub_conflict"));
        assertTrue(s3.contains("muse1worker"));
        assertTrue(s3.contains("tryApprovePairCard"));
        assertTrue(s3.contains("stripBidi"));
        assertTrue(s3.contains("verified_on_hub_connections"));
        assertTrue(s3.contains("timeout_hub_connections_verify"));
        assertTrue(s3.contains("#hatch-chat-scroll"));
        assertTrue(s3.contains("peers.requests.confirm"));
        assertTrue(s3.contains("egress.approval.decide"));
        assertTrue(s3.contains("rpcDecideApproval"));
        assertTrue(s3.contains("pending_approvals"));
        assertTrue(s3.contains("allow_always"));
        assertTrue(s3.contains("allow_once"));

        String s4 = MuseNetworkPoolHelper.buildWorkerGrantFullTrustScript("tok1", "pool1", 20L, "alpaca_impala_1943", "Rio");
        assertTrue(s4.contains("NET_TRUST_GRANTED"));
        assertTrue(s4.contains("永久共享与协作允许规则"));
        assertTrue(s4.contains("tryClickOptionPill"));
        assertTrue(s4.contains("peers.update"));
        assertTrue(s4.contains("peers.connections.get"));
        assertTrue(s4.contains("peers.discretion.write"));
        assertTrue(s4.contains("rpc_rules_already_present"));
        assertTrue(s4.contains("<!-- default-discretion:end -->"));
        assertTrue(s4.contains("（编号 tok1）"));

        String s5 = MuseNetworkPoolHelper.buildHubSyncRosterScript("tok1", "pool1", 10L, "联合工作组",
                Collections.singletonList(new MuseNetworkPoolHelper.WorkerRosterEntry("测试2", "oyster_turtle_2117", 95)));
        assertTrue(s5.contains("NET_ROSTER_SYNCED"));
        assertTrue(s5.contains("oyster_turtle_2117"));
        assertTrue(s5.contains("95%"));

        String s6 = MuseNetworkPoolHelper.buildDisconnectPeerScript("tok1", "pool1", 10L, "oyster_turtle_2117", "测试2");
        assertTrue(s6.contains("NET_UNPAIR_DONE"));
        assertTrue(s6.contains("oyster_turtle_2117"));
        assertTrue(s6.contains("断开连接"));
        assertTrue(s6.contains("isMuseNetPageLoaded"));
        assertTrue(s6.contains("readConnectedPeersOnNetPage"));
        assertTrue(s6.contains("verified_gone_on_connections"));
        assertTrue(s6.contains("peers.connections.disconnect"));
        assertTrue(s6.contains("invalidateMuseQueries"));

        String s6b = MuseNetworkPoolHelper.buildDisconnectPeerRpcOnlyScript("tok1", "pool1", 20L, "alpaca_impala_1943", "Rio");
        assertTrue(s6b.contains("NET_UNPAIR_DONE"));
        assertTrue(s6b.contains("rpc_worker_side_cleared"));
        assertTrue(s6b.contains("invalidateMuseQueries"));

        String chk = MuseNetworkPoolHelper.buildHubCheckConnectionsScript("tok1", "pool1", 10L);
        assertTrue(chk.contains("NET_HUB_LIVE_PEERS"));
        assertTrue(chk.contains("peers.connections.list"));
        assertTrue(chk.contains("invalidateMuseQueries"));

        String cs1 = MuseNetworkPoolHelper.buildHubConcurrentInviteScript("tok1_w20", "pool1", 10L, "oyster_turtle_2117", "alpaca_impala_1943");
        assertTrue(cs1.contains("__museNetProvPool"));
        assertTrue(cs1.contains("peers.invites.create"));

        String cs3 = MuseNetworkPoolHelper.buildHubConcurrentConfirmScript("tok1_w20", "pool1", 10L, Collections.emptyList(), "rg1", "muse1worker");
        assertTrue(cs3.contains("__museNetProvPool"));
        assertTrue(cs3.contains("peers.requests.confirm"));
        assertTrue(cs3.contains("muse1worker"));

        String cs6 = MuseNetworkPoolHelper.buildHubConcurrentDisconnectScript("tok1_u20", "pool1", 10L, "oyster_turtle_2117", "测试2");
        assertTrue(cs6.contains("__museNetProvPool"));
        assertTrue(cs6.contains("peers.connections.disconnect"));

        assertTrue(s4.contains("tryRpcApproveAndVerifyS4"));
        assertTrue(s4.contains("rpc_rules_verified_saved"));
        assertEquals(1, AccountsStore.clampNetworkConcurrency(0));
        assertEquals(3, AccountsStore.clampNetworkConcurrency(3));
        assertEquals(4, AccountsStore.clampNetworkConcurrency(9));
    }

    @Test
    public void mergedPoolStore_persistsNetworkMetadataAndComputesStatus() throws Exception {
        File dir = tmp.newFolder("net_pool");
        MergedPoolStore store = new MergedPoolStore(dir);
        MergedPoolStore.MergedAccountPool created = store.createPool("互联工作组", Arrays.asList(101L, 102L, 103L), true, 1000L);
        assertTrue(created.networkEnabled);
        assertEquals(101L, MergedPoolStore.resolveHubAccountId(created));
        assertEquals(MergedPoolStore.NETWORK_STATUS_PROVISIONING, created.networkStatus);
        assertEquals(1, MergedPoolStore.countReadyNetworkPeers(created)); // hub itself

        store.updateMemberNetworkState(created.id, 101L, "alpaca_impala_1943", "Rio",
                MergedPoolStore.PEER_STATE_HUB, "", 2000L);
        store.updateMemberNetworkState(created.id, 102L, "oyster_turtle_2117", "Muse",
                MergedPoolStore.PEER_STATE_READY, "", 2100L);
        assertEquals(MergedPoolStore.NETWORK_STATUS_PARTIAL, store.recomputePoolNetworkStatus(created.id));

        store.updateMemberNetworkState(created.id, 103L, "otter_falcon_3344", "Luna",
                MergedPoolStore.PEER_STATE_READY, "", 2200L);
        assertEquals(MergedPoolStore.NETWORK_STATUS_READY, store.recomputePoolNetworkStatus(created.id));

        // Reload from disk and verify persistence
        MergedPoolStore reloaded = new MergedPoolStore(dir);
        MergedPoolStore.MergedAccountPool p = reloaded.getPool(created.id);
        assertNotNull(p);
        assertTrue(p.networkEnabled);
        assertEquals(101L, p.hubAccountId);
        assertEquals(MergedPoolStore.NETWORK_STATUS_READY, p.networkStatus);
        assertEquals(3, MergedPoolStore.countReadyNetworkPeers(p));
        assertEquals("alpaca_impala_1943", p.memberStats.get("101").networkHandle);
        assertEquals("oyster_turtle_2117", p.memberStats.get("102").networkHandle);
        assertEquals(MergedPoolStore.PEER_STATE_READY, p.memberStats.get("102").networkPeerState);
    }
}
