package io.github.adkimsm.cirno.ui.core.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorAppFilterTest {

    @Test
    fun systemAppWithoutBlacklistIsHidden() {
        assertFalse(MonitorAppFilter.shouldShow(systemApp = true, blackApp = false))
    }

    @Test
    fun systemAppWithBlacklistIsShown() {
        assertTrue(MonitorAppFilter.shouldShow(systemApp = true, blackApp = true))
    }

    @Test
    fun userAppIsShown() {
        assertTrue(MonitorAppFilter.shouldShow(systemApp = false, blackApp = false))
        assertTrue(MonitorAppFilter.shouldShow(systemApp = false, blackApp = true))
    }
}
