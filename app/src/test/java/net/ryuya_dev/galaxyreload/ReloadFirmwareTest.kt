package net.ryuya_dev.galaxyreload

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReloadFirmwareTest {
    @Test
    fun samsungSystemsCanBeCheckedByTheSystemUiContract() {
        assertTrue(ReloadFirmware.isCandidate(37, "Samsung"))
        assertTrue(ReloadFirmware.isCandidate(38, "Samsung"))
        assertTrue(ReloadFirmware.isCandidate(36, "Samsung"))
        assertFalse(ReloadFirmware.isCandidate(35, "Samsung"))
        assertFalse(ReloadFirmware.isCandidate(36, "other"))
        assertFalse(ReloadFirmware.isCandidate(37, "other"))
        assertFalse(ReloadFirmware.isCandidate(37, null))
    }
}
