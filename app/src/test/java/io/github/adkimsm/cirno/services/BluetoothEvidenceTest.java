package io.github.adkimsm.cirno.services;

import org.junit.Test;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;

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
}
