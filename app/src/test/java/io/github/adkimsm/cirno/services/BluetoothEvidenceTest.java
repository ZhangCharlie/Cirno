package io.github.adkimsm.cirno.services;

import org.junit.Test;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BluetoothEvidenceTest {
    @Test
    public void noteWindowExemptsForFiveMinutes() {
        long note = 1_000_000L;
        assertTrue(BluetoothEvidence.isExemptAt(0, note, note));
        assertTrue(BluetoothEvidence.isExemptAt(0, note, note + 299_999L));
        assertFalse(BluetoothEvidence.isExemptAt(0, note, note + 300_000L));
        assertFalse(BluetoothEvidence.isExemptAt(0, 0L, note));
        assertEquals(300_000L, BluetoothEvidence.remainingAt(0, note, note));
        assertEquals(1L, BluetoothEvidence.remainingAt(0, note, note + 400_000L));
    }

    @Test
    public void activeOperationExemptsRegardlessOfNoteAge() {
        assertTrue(BluetoothEvidence.isExemptAt(1, 0L, 9_999_999L));
        assertEquals(300_000L, BluetoothEvidence.remainingAt(2, 0L, 9_999_999L));
    }

    @Test
    public void bluetoothSwitchDefaultsOffAndIsPerApp() {
        GlobalVars.applicationSettings = new ApplicationSettings();
        assertFalse(AppConfigs.isBluetoothUseAllowed("com.example.app", 0));
        AppConfigs.setBluetoothUseAllowed("com.example.app", 0, true);
        assertTrue(AppConfigs.isBluetoothUseAllowed("com.example.app", 0));
        assertFalse(AppConfigs.isBluetoothUseAllowed("com.example.app", 10));
        assertFalse(AppConfigs.isBluetoothUseAllowed("com.example.other", 0));
        AppConfigs.setBluetoothUseAllowed("com.example.app", 0, false);
        assertFalse(AppConfigs.isBluetoothUseAllowed("com.example.app", 0));
    }

    @Test
    public void ignoreBinderSwitchDefaultsOffAndIsPerApp() {
        GlobalVars.applicationSettings = new ApplicationSettings();
        assertFalse(AppConfigs.isIgnoreBinder("com.example.app", 0));
        AppConfigs.setIgnoreBinder("com.example.app", 0, true);
        assertTrue(AppConfigs.isIgnoreBinder("com.example.app", 0));
        assertFalse(AppConfigs.isIgnoreBinder("com.example.app", 10));
        AppConfigs.setIgnoreBinder("com.example.app", 0, false);
        assertFalse(AppConfigs.isIgnoreBinder("com.example.app", 0));
    }

    @Test
    public void amsBinderIgnoredIsGlobalXorPerAppOverride() {
        GlobalVars.applicationSettings = new ApplicationSettings();
        GlobalVars.globalSettings = new GlobalSettings();
        String pkg = "com.example.app";
        // 全局关 + 无例外 = 响应（不忽略）
        GlobalVars.globalSettings.ignoreAmsBinder = false;
        AppConfigs.setAmsBinderOverride(pkg, 0, false);
        assertFalse(AppConfigs.isAmsBinderIgnored(pkg, 0));
        // 全局关 + 例外 = 忽略
        AppConfigs.setAmsBinderOverride(pkg, 0, true);
        assertTrue(AppConfigs.isAmsBinderIgnored(pkg, 0));
        // 全局开 + 例外 = 响应
        GlobalVars.globalSettings.ignoreAmsBinder = true;
        assertFalse(AppConfigs.isAmsBinderIgnored(pkg, 0));
        // 全局开 + 无例外 = 忽略
        AppConfigs.setAmsBinderOverride(pkg, 0, false);
        assertTrue(AppConfigs.isAmsBinderIgnored(pkg, 0));
        // 例外按应用/用户隔离
        AppConfigs.setAmsBinderOverride(pkg, 0, true);
        assertTrue(AppConfigs.isAmsBinderIgnored("com.example.other", 0));
        assertTrue(AppConfigs.isAmsBinderIgnored(pkg, 10));
        // 全局未加载时按关处理
        GlobalVars.globalSettings = null;
        assertTrue(AppConfigs.isAmsBinderIgnored(pkg, 0));
        assertFalse(AppConfigs.isAmsBinderIgnored("com.example.other", 0));
    }

    @Test
    public void callModesAreVoipAndInCallOnly() {
        // 微信/QQ/Telegram VoIP 通话设 MODE_IN_COMMUNICATION(3)
        assertTrue(CallEvidence.isCallMode(3));
        assertTrue(CallEvidence.isCallMode(2));
        assertTrue(CallEvidence.isCallMode(1));
        assertFalse(CallEvidence.isCallMode(0));
        assertFalse(CallEvidence.isCallMode(4));
    }

    @Test
    public void stableActiveAudioSnapshotDoesNotExpireByAge() {
        // 持续播放无新事件刷新快照时，稳定事件源的 ACTIVE 快照仍豁免
        assertTrue(AudioPlaybackEvidencePolicy.stableActiveRetainsExemption(true, true, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.stableActiveRetainsExemption(false, true, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.stableActiveRetainsExemption(true, false, false, false));
        assertFalse(AudioPlaybackEvidencePolicy.stableActiveRetainsExemption(true, true, true, false));
        assertFalse(AudioPlaybackEvidencePolicy.stableActiveRetainsExemption(true, true, false, true));
    }
}
