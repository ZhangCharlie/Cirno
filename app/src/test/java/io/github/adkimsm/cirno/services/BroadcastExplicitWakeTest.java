package io.github.adkimsm.cirno.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import io.github.adkimsm.cirno.hooks.android.broadcast.BroadcastSkipHook;

public class BroadcastExplicitWakeTest {
    @Test public void explicitComponentToTargetWakes() {
        assertTrue(BroadcastSkipHook.isExplicitWake("com.tencent.mm", null, "com.tencent.mm", "com.android.systemui"));
    }
    @Test public void explicitComponentToOtherDoesNotWake() {
        assertFalse(BroadcastSkipHook.isExplicitWake("com.other", null, "com.tencent.mm", "com.android.systemui"));
    }
    @Test public void implicitWidgetUpdateDoesNotWake() {
        assertFalse(BroadcastSkipHook.isExplicitWake(null, "com.xingin.xhs", "com.xingin.xhs", "com.xingin.xhs"));
    }
    @Test public void selfAlarmExplicitDoesNotWake() {
        assertFalse(BroadcastSkipHook.isExplicitWake("com.tencent.mm", null, "com.tencent.mm", "com.tencent.mm"));
    }
    @Test public void otherAppExplicitDoesNotWake() {
        assertFalse(BroadcastSkipHook.isExplicitWake("com.tencent.mm", null, "com.tencent.mm", "com.other"));
    }
    @Test public void systemUiPackageTargetedWakes() {
        assertTrue(BroadcastSkipHook.isExplicitWake(null, "com.tencent.mm", "com.tencent.mm", "com.android.systemui"));
    }
}
