package dev.ryuya.galaxyreload

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReloadFirmwareTest {
    @Test
    fun supportedHardwareIsEligibleForRuntimeVerificationWithoutAFirmwareName() {
        assertTrue(ReloadFirmware.isCandidate(37, "Samsung", "SM-S948Q", "m3q"))
        assertTrue(ReloadFirmware.isCandidate(38, "Samsung", "SM-S948Q", "m3q"))
        assertFalse(ReloadFirmware.isCandidate(36, "Samsung", "SM-S948Q", "m3q"))
        assertFalse(ReloadFirmware.isCandidate(37, "Samsung", "SM-S948Q", "other"))
        assertFalse(ReloadFirmware.isCandidate(37, "Samsung", "SM-S999Q", "m3q"))
        assertFalse(ReloadFirmware.isCandidate(37, "other", "SM-S948Q", "m3q"))
    }
}
