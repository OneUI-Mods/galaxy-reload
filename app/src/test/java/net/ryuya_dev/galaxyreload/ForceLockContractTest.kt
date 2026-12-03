package net.ryuya_dev.galaxyreload

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForceLockContractTest {
    private class Monitor(private val state: Boolean?) {
        fun isForcedLock(): Boolean = checkNotNull(state)
    }

    private val binding = ReloadContract.Binding(
        mapOf("isForcedLock" to Monitor::class.java.getDeclaredMethod("isForcedLock").apply {
            isAccessible = true
        }),
        emptyMap(),
    )

    @Test
    fun onlyVerifiedClearForceLockPasses() {
        assertTrue(binding.forceLockClear(Monitor(false)))
        assertFalse(binding.forceLockClear(Monitor(true)))
        assertFalse(binding.forceLockClear(Monitor(null)))
        assertFalse(binding.forceLockClear(Any()))
    }
}
