package net.ryuya_dev.galaxyreload

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ReloadFirmware がメーカー名に依存せず SDK 条件のみで判定することを検証するテスト。 */
class ReloadFirmwareTest {
    @Test
    fun sdkConditionDoesNotDependOnManufacturer() {
        assertTrue(ReloadFirmware.isCandidate(36))
        assertTrue(ReloadFirmware.isCandidate(37))
        assertTrue(ReloadFirmware.isCandidate(38))
        assertFalse(ReloadFirmware.isCandidate(35))

        // 互換オーバーロードもメーカー名に縛られない
        assertTrue(ReloadFirmware.isCandidate(36, "Samsung"))
        assertTrue(ReloadFirmware.isCandidate(36, "Google"))
        assertTrue(ReloadFirmware.isCandidate(37, "other"))
        assertTrue(ReloadFirmware.isCandidate(37, null))
        assertFalse(ReloadFirmware.isCandidate(35, "Samsung"))
        assertFalse(ReloadFirmware.isCandidate(35, "other"))
    }
}
