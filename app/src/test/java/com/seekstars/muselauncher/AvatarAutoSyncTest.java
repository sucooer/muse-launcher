package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

public class AvatarAutoSyncTest {
    @Test
    public void autoAvatarFlag_roundTripsOnlyWithImage() {
        Account a = new Account(7, "test");
        a.hasImage = true;
        a.autoAvatar = true;
        List<Account> back = AccountJsonCodec.fromJsonOrNull(
                AccountJsonCodec.toJson(Collections.singletonList(a)));
        assertTrue(back.get(0).hasImage);
        assertTrue(back.get(0).autoAvatar);

        a.hasImage = false;
        back = AccountJsonCodec.fromJsonOrNull(
                AccountJsonCodec.toJson(Collections.singletonList(a)));
        assertFalse(back.get(0).autoAvatar);
    }

    @Test
    public void usageProbeScript_learnsAndReplaysAction() {
        String js = MergedPoolBridgeHelper.buildUsageProbeScript(42L);
        assertTrue(js.contains("__museUsageProbe"));
        assertTrue(js.contains("__museUsageAction"));
        assertTrue(js.contains("__museRefreshUsage"));
        assertTrue(js.contains("percentUsed"));
        assertTrue(js.contains("accountId:42"));
        assertTrue(js.contains("600000"));
        assertTrue(MergedPoolBridgeHelper.buildRefreshUsageScript(true)
                .contains("__museRefreshUsage(true)"));
    }
}
