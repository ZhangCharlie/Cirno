package io.github.adkimsm.cirno.services;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class NetworkCutPolicyTest {
    @Test
    public void cutWhenEnabledAndNotNetworkMessageApp() {
        assertTrue(NetworkManagementService.shouldCut(true, false, 10420));
    }

    @Test
    public void noCutWhenSwitchOff() {
        assertFalse(NetworkManagementService.shouldCut(false, false, 10420));
    }

    @Test
    public void noCutForNetworkMessageApp() {
        assertFalse(NetworkManagementService.shouldCut(true, true, 10420));
    }

    @Test
    public void noCutForUnknownUid() {
        assertFalse(NetworkManagementService.shouldCut(true, false, 0));
        assertFalse(NetworkManagementService.shouldCut(true, false, -1));
    }
}
