package com.seekstars.muselauncher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AutoApproveHelperTest {

    @Test
    public void policyDistinguishesKeepAliveFromApprovalPermission() {
        var off = AutoApproveHelper.Policy.OFF;
        var peers = AutoApproveHelper.Policy.PEERS_ONLY;
        var current = AutoApproveHelper.Policy.CURRENT;
        var all = AutoApproveHelper.Policy.ALL_LOADED;
        for (boolean visible : new boolean[]{false, true}) {
            for (boolean selected : new boolean[]{false, true}) {
                for (boolean network : new boolean[]{false, true}) {
                    var restricted = network ? peers : off;
                    assertEquals(restricted, AutoApproveHelper.policyFor(0, visible, selected, network));
                    assertEquals(visible && selected ? current : restricted,
                            AutoApproveHelper.policyFor(1, visible, selected, network));
                    assertEquals(visible ? all : restricted,
                            AutoApproveHelper.policyFor(2, visible, selected, network));
                    assertEquals(visible ? all : AutoApproveHelper.Policy.BACKGROUND,
                            AutoApproveHelper.policyFor(3, visible, selected, network));
                }
            }
        }
        assertTrue(AutoApproveHelper.buildPolicyScript(peers).endsWith(".start(true, true);"));
        assertEquals(AutoApproveHelper.buildStopScript(), AutoApproveHelper.buildPolicyScript(off));
    }

    @Test
    public void nativePulseCanOnlyTickAnAlreadyStartedBackgroundPolicy() {
        String start = AutoApproveHelper.buildPolicyScript(AutoApproveHelper.Policy.BACKGROUND);
        assertTrue(start.endsWith(".start(true, false, true);"));
        String pulse = AutoApproveHelper.buildBackgroundPulseScript();
        assertTrue(pulse.contains("a.pulse()"));
        assertFalse(pulse.contains("start("));
        assertFalse(pulse.contains("egress.approval.decide"));
    }

    @Test
    public void l3AdoptsClaimsBeforeStartingAndDoesNotReuseL2PermissionScope() {
        String restore = "window.__museAutoApprove.restoreClaims('target',['held']);";
        String foreground = AutoApproveHelper.buildL3PolicyScript(AutoApproveHelper.Policy.ALL_LOADED, restore);
        String background = AutoApproveHelper.buildL3PolicyScript(AutoApproveHelper.Policy.BACKGROUND, restore);
        assertTrue(foreground.endsWith(restore + "window.__museAutoApprove.start(true, false, false, true);"));
        assertTrue(background.endsWith(restore + "window.__museAutoApprove.start(true, false, true);"));
        assertEquals(AutoApproveHelper.buildStopScript(),
                AutoApproveHelper.buildL3PolicyScript(AutoApproveHelper.Policy.OFF, restore));
        assertTrue(AutoApproveHelper.buildPolicyScript(AutoApproveHelper.Policy.ALL_LOADED, restore)
                .endsWith(restore + "window.__museAutoApprove.start(true);"));
    }

    @Test
    public void buildSyncScript_levelsAreSafeAndIdempotent() {
        String stop = AutoApproveHelper.buildSyncScript(AutoApproveHelper.LEVEL_OFF);
        String fg = AutoApproveHelper.buildSyncScript(AutoApproveHelper.LEVEL_FOREGROUND);
        String multi = AutoApproveHelper.buildSyncScript(AutoApproveHelper.LEVEL_MULTI_ACCOUNT);
        String bg = AutoApproveHelper.buildSyncScript(AutoApproveHelper.LEVEL_FULL_BACKGROUND);

        assertTrue(stop.contains("window.__museAutoApprove.stop()"));
        assertFalse(stop.contains("window.__museAutoApprove.start("));

        assertTrue(fg.contains("window.__museAutoApprove.start(false);"));
        assertTrue(multi.contains("window.__museAutoApprove.start(true);"));
        assertEquals(AutoApproveHelper.buildL3PolicyScript(AutoApproveHelper.Policy.ALL_LOADED, ""), bg);
        assertTrue(fg.contains("document.visibilityState === 'hidden'"));
        assertTrue(fg.contains("stateOf(surface)"));
        assertTrue(fg.contains("fallbackFirstSeen.get(surface)"));
        assertTrue(fg.contains("scanStyleCache"));
        assertTrue(fg.contains("onMutations"));
        assertTrue(fg.contains("RE_APPROVAL_ARIA"));
        assertTrue(fg.contains("RE_RECORD_ARIA"));
        assertTrue(fg.contains(AutoApproveHelper.SCRIPT_VERSION));
        assertTrue(fg.contains("RPC_TRANSPORT_WAKE_MS"));
        assertTrue(fg.contains("ensureLiveConnection"));
        assertTrue(fg.contains("egress.approvals"));
        assertTrue(fg.contains("egress.approval.decide"));
        assertTrue(fg.contains("pending_approvals"));
        assertTrue(fg.contains("allow_always"));
        assertTrue(fg.contains("allow_once"));
        assertTrue(fg.contains("receive\\s+files?\\s+(?:from|sent\\s+by)\\s+a\\s+contact"));
        assertTrue(fg.contains("outgoing_media"));
        assertTrue(fg.contains("'接受'"));
        assertTrue(fg.contains("'接收'"));
        assertFalse(fg.contains("new Worker"));
        assertFalse(fg.contains("innerText"));

        assertEquals(AutoApproveHelper.LEVEL_OFF, AutoApproveHelper.clampLevel(-3));
        assertEquals(AutoApproveHelper.LEVEL_FULL_BACKGROUND, AutoApproveHelper.clampLevel(99));
    }
}
