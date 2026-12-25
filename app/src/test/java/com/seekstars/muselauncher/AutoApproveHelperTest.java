package com.seekstars.muselauncher;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AutoApproveHelperTest {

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
        assertTrue(bg.contains("window.__museAutoApprove.start(true);"));
        assertTrue(fg.contains("document.visibilityState === 'hidden'"));
        assertTrue(fg.contains("stateOf(surface)"));
        assertTrue(fg.contains("fallbackFirstSeen.get(surface)"));
        assertTrue(fg.contains("scanStyleCache"));
        assertTrue(fg.contains("onMutations"));
        assertTrue(fg.contains("RE_APPROVAL_ARIA"));
        assertTrue(fg.contains("RE_RECORD_ARIA"));
        assertTrue(fg.contains("2.7-launcher"));
        assertTrue(fg.contains("RPC_TRANSPORT_WAKE_MS"));
        assertTrue(fg.contains("ensureLiveConnection"));
        assertTrue(fg.contains("pollRpcPeerApprovals"));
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
