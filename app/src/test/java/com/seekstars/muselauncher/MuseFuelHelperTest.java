package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MuseFuelHelperTest {

    @Test
    public void generatedScriptsContainExpectedContracts() {
        String fuel = MuseFuelHelper.buildFuelBridgeScript();
        assertTrue(fuel.contains("window.__museFuelBridge"));
        assertTrue(fuel.contains("sendPrompt"));
        assertTrue(fuel.contains("startNewChat"));
        assertTrue(fuel.contains("diagnose"));
        assertTrue(fuel.contains("MuseFuelNative"));

        String shim = MuseFuelHelper.buildPluginHostShimScript("{\"pluginId\":\"night-watch\"}");
        assertTrue(shim.contains("window.MusePluginHost"));
        assertTrue(shim.contains("window.__MuseHostReceive"));
        assertTrue(shim.contains("sendTurn"));
        assertTrue(shim.contains("textChannel"));
        assertTrue(shim.contains("sendTurnToAccount"));
        assertTrue(shim.contains("listTextChannelAccountsJson"));
        assertTrue(shim.contains("warmUpTextChannel"));
        assertTrue(shim.contains("peekAccountChat"));
        assertTrue(shim.contains("ttsSpeak"));
        assertTrue(shim.contains("sttStart"));

        String sendCall = MuseFuelHelper.buildFuelSendCall("req_1", "你好\"门外\"是谁？\n请回答", ">>>", true);
        assertTrue(sendCall.contains("req_1"));
        assertTrue(sendCall.contains("sendPrompt"));
        assertTrue(sendCall.contains(">>>"));
        assertTrue(sendCall.contains(",true)"));
        assertTrue(fuel.contains("stopMarker"));
        assertTrue(fuel.contains("museActionsReady"));
        assertTrue(fuel.contains("startNewSideChat"));
        assertTrue(fuel.contains("NOT_IN_SIDE_CHAT"));
        assertTrue(fuel.contains("https://muse.ai/thread/new"));
        assertTrue(MuseFuelHelper.buildFuelNewSideChatCall().contains("startNewSideChat"));
    }

    @Test
    public void buildTextChannelAccountsJson_filtersHibernatedAndExposesOnlySafeMetadata() {
        Account a1 = new Account(1L, "测试1");
        a1.logged = true;
        a1.proxy = "http://secret:pass@1.2.3.4:8080";
        a1.shortcutToken = "secret-token";
        Account a2 = new Account(2L, "测试2");
        a2.logged = true;
        Account a3 = new Account(3L, "已休眠");
        a3.hibernated = true;

        String json = MuseFuelHelper.buildTextChannelAccountsJson(
                java.util.Arrays.asList(a1, a2, a3), 1L, 1L);
        assertTrue(json.contains("\"id\":1"));
        assertTrue(json.contains("\"id\":2"));
        assertTrue(json.contains("\"isCurrent\":true"));
        assertTrue(json.contains("\"isDefaultFuel\":true"));
        assertTrue(!json.contains("\"id\":3"));
        assertTrue(!json.contains("secret"));
        assertTrue(!json.contains("proxy"));
    }

    @Test
    public void stripStateMarker_removesTrailingMachineTag() {
        String raw = "外面暴雨太大了，求你快开下门！\n<<<NW{\"stress\":12,\"emotion\":\"pleading\",\"hit\":false,\"clue\":\"\"}>>>";
        assertEquals("外面暴雨太大了，求你快开下门！", MuseFuelHelper.stripStateMarker(raw));
        assertEquals("普通回复无标签", MuseFuelHelper.stripStateMarker("普通回复无标签"));
        assertEquals("", MuseFuelHelper.stripStateMarker(null));
    }
}
