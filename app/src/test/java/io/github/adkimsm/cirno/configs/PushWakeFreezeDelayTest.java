package io.github.adkimsm.cirno.configs;

import com.google.gson.Gson;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.github.adkimsm.cirno.GlobalVars;
import io.github.adkimsm.cirno.configs.checkers.AppConfigs;
import io.github.adkimsm.cirno.configs.settings.ApplicationSettings;
import io.github.adkimsm.cirno.configs.settings.GlobalSettings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PushWakeFreezeDelayTest {
    private ApplicationSettings previous;

    @Before
    public void setUp() {
        previous = GlobalVars.applicationSettings;
        GlobalVars.applicationSettings = new ApplicationSettings();
    }

    @After
    public void tearDown() {
        GlobalVars.applicationSettings = previous;
    }

    @Test
    public void fallsBackToGlobalWithoutOverride() {
        assertNull(AppConfigs.getPushWakeFreezeDelayOverride("com.example.app", 0));
        assertEquals(30, AppConfigs.getPushWakeFreezeDelay("com.example.app", 0, 30));
    }

    @Test
    public void perAppOverrideWinsAndIsUserScoped() {
        AppConfigs.setPushWakeFreezeDelay("com.tencent.mm", 0, 45);
        assertEquals(45, AppConfigs.getPushWakeFreezeDelay("com.tencent.mm", 0, 30));
        assertEquals(30, AppConfigs.getPushWakeFreezeDelay("com.tencent.mm", 10, 30));
        assertEquals(30, AppConfigs.getPushWakeFreezeDelay("com.example.other", 0, 30));
    }

    @Test
    public void clampsAndClearsWithZero() {
        AppConfigs.setPushWakeFreezeDelay("com.example.app", 0, 999);
        assertEquals(120, AppConfigs.getPushWakeFreezeDelay("com.example.app", 0, 30));

        AppConfigs.setPushWakeFreezeDelay("com.example.app", 0, 0);
        assertNull(AppConfigs.getPushWakeFreezeDelayOverride("com.example.app", 0));
        assertEquals(30, AppConfigs.getPushWakeFreezeDelay("com.example.app", 0, 30));
    }

    @Test
    public void scheduledThawPerAppConfig() {
        assertEquals(false, AppConfigs.isScheduledThawEnabled("com.example.app", 0));
        AppConfigs.setScheduledThaw("com.example.app", 0, true, 90, 45);
        assertEquals(true, AppConfigs.isScheduledThawEnabled("com.example.app", 0));
        assertEquals(90, AppConfigs.getScheduledThawIntervalMinutes("com.example.app", 0));
        assertEquals(45, AppConfigs.getScheduledThawDurationSeconds("com.example.app", 0));
        assertEquals(false, AppConfigs.isScheduledThawEnabled("com.example.app", 10));

        AppConfigs.setScheduledThaw("com.example.app", 0, true, 99999, 99999);
        assertEquals(24 * 60, AppConfigs.getScheduledThawIntervalMinutes("com.example.app", 0));
        assertEquals(300, AppConfigs.getScheduledThawDurationSeconds("com.example.app", 0));

        AppConfigs.setScheduledThaw("com.example.app", 0, false, 90, 45);
        assertEquals(false, AppConfigs.isScheduledThawEnabled("com.example.app", 0));
    }

    @Test
    public void legacyGlobalConfigNameStillLoads() {
        GlobalSettings settings = new Gson().fromJson(
                "{\"wakeFreezeDelay\": 60}", GlobalSettings.class);
        assertEquals(60, settings.pushWakeFreezeDelay);

        String json = new Gson().toJson(settings);
        assertTrue(json.contains("\"pushWakeFreezeDelay\":60"));
    }
}
