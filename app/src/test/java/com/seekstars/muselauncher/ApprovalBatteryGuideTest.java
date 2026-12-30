package com.seekstars.muselauncher;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ApprovalBatteryGuideTest {
    @Test public void xiaomiFamilyIsRecognizedByManufacturerOrBrand() {
        for (String name : new String[]{"Xiaomi", "REDMI", "poco"}) {
            assertEquals(R.string.approval_battery_xiaomi, MainActivity.approvalBatteryHintRes(name, "other"));
            assertEquals(R.string.approval_battery_xiaomi, MainActivity.approvalBatteryHintRes("other", name));
        }
    }

    @Test public void otherDevicesUseAndroidBatteryInstructions() {
        assertEquals(R.string.approval_battery_android, MainActivity.approvalBatteryHintRes("Google", "google"));
        assertEquals(R.string.approval_battery_android, MainActivity.approvalBatteryHintRes(null, "unknown"));
    }
}
