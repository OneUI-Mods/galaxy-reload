package net.ryuya_dev.galaxyreload

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** SystemUiCrashGuard が意図的な SIGTERM 再起動を誤カウントせず、異常クラッシュのみ保護発動することを検証するテスト。 */
class SystemUiCrashGuardTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun crash(pid: Int, timestampMs: Long) = SystemUiCrashGuard.ExitRecord(
        pid, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, timestampMs,
    )

    @Test
    fun thirdCrashUsesExitTimeBeforePruningAtNextStartup() {
        for (thirdExitMs in listOf(129_000L, 130_000L, 130_001L)) {
            val guard = SystemUiCrashGuard(tempFolder.newFolder())
            guard.evaluateBeforeInstall(29, 3600L, "fp", emptyList(), 101, 1_000L)
            guard.evaluateBeforeInstall(29, 3600L, "fp", listOf(crash(101, 10_000L)), 102, 11_000L)
            guard.evaluateBeforeInstall(29, 3600L, "fp", listOf(crash(102, 70_000L)), 103, 71_000L)
            val decision = guard.evaluateBeforeInstall(
                29, 3600L, "fp", listOf(crash(103, thirdExitMs)), 104, nowMs = 131_000L,
            )
            val shouldBlock = thirdExitMs <= 130_000L
            assertEquals(shouldBlock, decision.blocked)
            assertEquals(!shouldBlock, decision.allowed)
            val saved = guard.readState()
            assertEquals(shouldBlock, saved.blocked)
            assertEquals(!shouldBlock, saved.sessionActive)
            assertEquals(if (shouldBlock) 0 else 104, saved.sessionPid)
            val history = if (shouldBlock) listOf(10_000L, 70_000L, thirdExitMs) else listOf(70_000L, thirdExitMs)
            assertEquals(history, saved.crashTimestamps)
        }
    }

    @Test
    fun evaluationPersistsPreviousCrashAndNewSessionTogether() {
        val dir = tempFolder.newFolder()
        val guard = SystemUiCrashGuard(dir)
        guard.evaluateBeforeInstall(29, 3600L, "fp", emptyList(), 101, 1_000L)
        val exit = crash(101, 10_000L)
        val decision = guard.evaluateBeforeInstall(29, 3600L, "fp", listOf(exit, exit), 102, 11_000L)
        assertTrue(decision.allowed)
        assertEquals(1, decision.crashCount)
        guard.markSessionStopped(101)
        val saved = SystemUiCrashGuard(dir).readState()
        assertEquals(listOf(10_000L), saved.crashTimestamps)
        assertEquals(101, saved.lastProcessedExitPid)
        assertTrue(saved.sessionActive)
        assertEquals(102, saved.sessionPid)
        assertEquals(11_000L, saved.sessionStartMs)
        val delayed = guard.evaluateBeforeInstall(29, 3600L, "fp", listOf(crash(102, 12_000L)), 103, 150_000L)
        assertEquals(0, delayed.crashCount)
        assertFalse(delayed.blocked)
    }

    @Test
    fun manualResetKeepsOnlyTheCurrentVersionSessionAndCountsSubsequentExits() {
        val guard = SystemUiCrashGuard(tempFolder.newFolder())
        guard.evaluateBeforeInstall(29, 3600L, "fp", emptyList(), 101, 1_000L)
        guard.evaluateBeforeInstall(29, 3600L, "fp", listOf(crash(101, 2_000L)), 102, 3_000L)
        assertEquals(8L, guard.manualReset(29, 3600L, "fp", minEpoch = 8L, nowMs = 5_000L))
        val reset = guard.readState()
        assertTrue(reset.sessionActive)
        assertEquals(102, reset.sessionPid)
        assertEquals(5_000L, reset.sessionStartMs)
        assertTrue(reset.crashTimestamps.isEmpty())
        assertFalse(reset.blocked)
        val exits = listOf(crash(102, 4_999L), crash(102, 5_001L))
        assertEquals(1, guard.evaluateBeforeInstall(29, 3600L, "fp", exits, 103, 6_000L).crashCount)
        assertEquals(listOf(5_001L), guard.readState().crashTimestamps)
        guard.manualReset(29, 3600L, "new-fp", nowMs = 7_000L)
        assertFalse(guard.readState().sessionActive)
        assertEquals(0, guard.readState().sessionPid)
    }

    @Test
    fun intentionalSignaledReloadsAndNonQualifyingExitsNeverIncrementCrashCount() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        val guard = SystemUiCrashGuard(dir)
        val exits = mutableListOf<SystemUiCrashGuard.ExitRecord>()

        // 意図的な SIGTERM 再起動を 10 秒間に 5 回連続で行ってもブロックされない
        for (i in 1..5) {
            val startMs = i * 2_000L
            val pid = 1000 + i
            val decision = guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = pid, nowMs = startMs)
            assertTrue("attempt $i should be allowed", decision.allowed)
            assertFalse("attempt $i should not be blocked", decision.blocked)
            assertEquals(0, decision.crashCount)

            exits.add(
                SystemUiCrashGuard.ExitRecord(
                    pid = pid,
                    processName = SystemUiCrashGuard.SYSTEM_UI,
                    reason = SystemUiCrashGuard.REASON_SIGNALED,
                    importance = SystemUiCrashGuard.IMPORTANCE_FOREGROUND,
                    timestampMs = startMs + 500L,
                ),
            )
        }

        // バックグラウンド ANR・補助プロセスクラッシュ・通常終了も無視される
        guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 2000, nowMs = 20_000L)
        exits.add(
            SystemUiCrashGuard.ExitRecord(
                pid = 2000,
                processName = SystemUiCrashGuard.SYSTEM_UI,
                reason = SystemUiCrashGuard.REASON_ANR,
                importance = 200, // IMPORTANCE_VISIBLE (非フォアグラウンド)
                timestampMs = 21_000L,
            ),
        )
        exits.add(
            SystemUiCrashGuard.ExitRecord(
                pid = 2000,
                processName = "com.android.systemui:screenshot",
                reason = SystemUiCrashGuard.REASON_CRASH,
                importance = SystemUiCrashGuard.IMPORTANCE_FOREGROUND,
                timestampMs = 21_500L,
            ),
        )
        val afterNoise = guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 2001, nowMs = 22_000L)
        assertTrue(afterNoise.allowed)
        assertEquals(0, afterNoise.crashCount)
    }

    @Test
    fun blocksAfterThreeQualifyingCrashesWithin120SecondsAfterSessionStart() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        triggerThreeCrashes(dir)

        // 別インスタンスからの読み込みでもブロック維持
        val status = SystemUiCrashGuard(dir).readEffectiveStatus(21, 3600L, "fp-1")
        assertTrue(status.blocked)
        assertEquals(3, status.crashCount)
    }

    private fun triggerThreeCrashes(dir: File) {
        val guard = SystemUiCrashGuard(dir)
        val exits = mutableListOf<SystemUiCrashGuard.ExitRecord>()

        // 1 回目: REASON_CRASH
        assertTrue(guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 101, nowMs = 1_000L).allowed)
        exits.add(
            SystemUiCrashGuard.ExitRecord(
                pid = 101,
                processName = SystemUiCrashGuard.SYSTEM_UI,
                reason = SystemUiCrashGuard.REASON_CRASH,
                importance = SystemUiCrashGuard.IMPORTANCE_FOREGROUND,
                timestampMs = 10_000L,
            ),
        )

        // 2 回目: REASON_CRASH_NATIVE
        val d2 = guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 102, nowMs = 11_000L)
        assertTrue(d2.allowed)
        assertEquals(1, d2.crashCount)
        exits.add(
            SystemUiCrashGuard.ExitRecord(
                pid = 102,
                processName = SystemUiCrashGuard.SYSTEM_UI,
                reason = SystemUiCrashGuard.REASON_CRASH_NATIVE,
                importance = SystemUiCrashGuard.IMPORTANCE_FOREGROUND,
                timestampMs = 40_000L,
            ),
        )

        // 3 回目: フォアグラウンド REASON_ANR
        val d3 = guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 103, nowMs = 41_000L)
        assertTrue(d3.allowed)
        assertEquals(2, d3.crashCount)
        exits.add(
            SystemUiCrashGuard.ExitRecord(
                pid = 103,
                processName = SystemUiCrashGuard.SYSTEM_UI,
                reason = SystemUiCrashGuard.REASON_ANR,
                importance = SystemUiCrashGuard.IMPORTANCE_FOREGROUND,
                timestampMs = 70_000L,
            ),
        )

        // 120 秒以内に 3 回目のクラッシュを検知 -> blocked=true
        val d4 = guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 104, nowMs = 71_000L)
        assertFalse(d4.allowed)
        assertTrue(d4.blocked)
        assertEquals(3, d4.crashCount)
    }

    @Test
    fun readingBlockedStateDoesNotRecreateMissingLock() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        triggerThreeCrashes(dir)
        val guard = SystemUiCrashGuard(dir)
        val lockFile = File(dir, SystemUiCrashGuard.LOCK_FILE_NAME)
        assertTrue(File(dir, SystemUiCrashGuard.GUARD_FILE_NAME).isFile)
        assertTrue(lockFile.delete())
        val expected = SystemUiCrashGuard.EffectiveStatus(SystemUiCrashGuard.Status.BLOCKED, 3, 0L, 71_000L)
        for (ownerUid in listOf(null, 1000)) {
            assertEquals(expected, guard.readEffectiveStatus(21, 3600L, "fp-1", ownerUid = ownerUid))
            assertFalse(lockFile.exists())
            assertTrue(guard.readState(ownerUid).blocked)
            assertFalse(lockFile.exists())
        }
    }

    @Test
    fun readingBlockedStateWithHostUidUsesExistingLock() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        triggerThreeCrashes(dir)
        val lockFile = File(dir, SystemUiCrashGuard.LOCK_FILE_NAME)
        assertTrue(lockFile.isFile)
        val status = SystemUiCrashGuard(dir).readEffectiveStatus(21, 3600L, "fp-1", ownerUid = 1000)
        assertEquals(SystemUiCrashGuard.EffectiveStatus(SystemUiCrashGuard.Status.BLOCKED, 3, 0L, 71_000L), status)
        assertTrue(lockFile.isFile)
    }

    @Test
    fun readingUninitializedStateDoesNotCreateGuardDirectory() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        val guard = SystemUiCrashGuard(dir)
        assertEquals(SystemUiCrashGuard.GuardState(), guard.readState())
        assertFalse(guard.readEffectiveStatus(21, 3600L, "fp-1", ownerUid = 1000).blocked)
        assertFalse(dir.exists())
    }

    @Test
    fun prunesCrashesOlderThan120Seconds() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        val guard = SystemUiCrashGuard(dir)
        val exits = mutableListOf<SystemUiCrashGuard.ExitRecord>()

        // クラッシュ 1 (t=10_000)
        guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 201, nowMs = 1_000L)
        exits.add(SystemUiCrashGuard.ExitRecord(201, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, 10_000L))

        // クラッシュ 2 (t=80_000)
        assertEquals(1, guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 202, nowMs = 11_000L).crashCount)
        exits.add(SystemUiCrashGuard.ExitRecord(202, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, 80_000L))

        // クラッシュ 3 (t=150_000): 1 回目 (10_000) は 120 秒超前なので窓から外れ、2 件のみでブロックしない
        assertEquals(2, guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 203, nowMs = 81_000L).crashCount)
        exits.add(SystemUiCrashGuard.ExitRecord(203, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, 150_000L))

        val decision = guard.evaluateBeforeInstall(21, 3600L, "fp-1", exits, sessionPid = 204, nowMs = 151_000L)
        assertTrue(decision.allowed)
        assertFalse(decision.blocked)
        assertEquals(2, decision.crashCount)
    }

    @Test
    fun ignoresCrashesBeforeSessionStartedOrFromDifferentPid() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        val guard = SystemUiCrashGuard(dir)

        // 初回導入前から残っていたクラッシュ履歴は無視される
        val historical = listOf(
            SystemUiCrashGuard.ExitRecord(50, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, 1_000L),
            SystemUiCrashGuard.ExitRecord(51, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, 2_000L),
            SystemUiCrashGuard.ExitRecord(52, SystemUiCrashGuard.SYSTEM_UI, SystemUiCrashGuard.REASON_CRASH, 100, 3_000L),
        )
        val initial = guard.evaluateBeforeInstall(21, 3600L, "fp-1", historical, sessionPid = 300, nowMs = 5_000L)
        assertTrue(initial.allowed)
        assertEquals(0, initial.crashCount)

        // ReloadSession 稼働中 (pid=300) だが、無関係な pid=999 のクラッシュは計上しない
        val unrelated = historical + SystemUiCrashGuard.ExitRecord(
            pid = 999,
            processName = SystemUiCrashGuard.SYSTEM_UI,
            reason = SystemUiCrashGuard.REASON_CRASH,
            importance = 100,
            timestampMs = 7_000L,
        )
        val next = guard.evaluateBeforeInstall(21, 3600L, "fp-1", unrelated, sessionPid = 301, nowMs = 8_000L)
        assertTrue(next.allowed)
        assertEquals(0, next.crashCount)
    }

    @Test
    fun autoClearsOnModuleSystemUiOrFingerprintUpdateAndManualReset() {
        val dir = File(tempFolder.root, SystemUiCrashGuard.GUARD_DIR_NAME)
        val guard = SystemUiCrashGuard(dir)
        val exits = mutableListOf<SystemUiCrashGuard.ExitRecord>()

        fun blockNow(moduleVersion: Int, hostVersion: Long, fp: String, baseMs: Long, basePid: Int) {
            for (i in 0 until 3) {
                val t = baseMs + i * 5_000L
                val pid = basePid + i
                assertTrue(guard.evaluateBeforeInstall(moduleVersion, hostVersion, fp, exits, sessionPid = pid, nowMs = t).allowed)
                exits.add(
                    SystemUiCrashGuard.ExitRecord(
                        pid = pid,
                        processName = SystemUiCrashGuard.SYSTEM_UI,
                        reason = SystemUiCrashGuard.REASON_CRASH,
                        importance = 100,
                        timestampMs = t + 1_000L,
                    ),
                )
            }
            assertTrue(guard.evaluateBeforeInstall(moduleVersion, hostVersion, fp, exits, sessionPid = basePid + 3, nowMs = baseMs + 20_000L).blocked)
        }

        // モジュール更新で自動解除
        blockNow(21, 3600L, "fp-1", 10_000L, 400)
        assertFalse(guard.readEffectiveStatus(22, 3600L, "fp-1").blocked)
        val afterModule = guard.evaluateBeforeInstall(22, 3600L, "fp-1", exits, sessionPid = 450, nowMs = 50_000L)
        assertTrue(afterModule.allowed)
        assertTrue(afterModule.autoCleared)

        // SystemUI 版更新で自動解除
        blockNow(22, 3600L, "fp-1", 100_000L, 500)
        assertFalse(guard.readEffectiveStatus(22, 3700L, "fp-1").blocked)
        val afterHost = guard.evaluateBeforeInstall(22, 3700L, "fp-1", exits, sessionPid = 550, nowMs = 150_000L)
        assertTrue(afterHost.allowed)
        assertTrue(afterHost.autoCleared)

        // Build.FINGERPRINT 更新で自動解除
        blockNow(22, 3700L, "fp-1", 200_000L, 600)
        assertFalse(guard.readEffectiveStatus(22, 3700L, "fp-2").blocked)
        val afterFp = guard.evaluateBeforeInstall(22, 3700L, "fp-2", exits, sessionPid = 650, nowMs = 250_000L)
        assertTrue(afterFp.allowed)
        assertTrue(afterFp.autoCleared)

        // 手動リセットで解除され、過去のクラッシュ履歴で再ブロックされない
        blockNow(22, 3700L, "fp-2", 300_000L, 700)
        val epoch = guard.manualReset(22, 3700L, "fp-2", minEpoch = 1L, nowMs = 350_000L)
        assertEquals(1L, epoch)
        assertFalse(guard.readEffectiveStatus(22, 3700L, "fp-2").blocked)
        val afterManual = guard.evaluateBeforeInstall(22, 3700L, "fp-2", exits, sessionPid = 750, nowMs = 351_000L)
        assertTrue(afterManual.allowed)
        assertEquals(0, afterManual.crashCount)
    }

    @Test
    fun failedEpochCommitDoesNotReturnAResetRequest() {
        val prefs = RecordingSharedPreferences(commitSucceeds = false)
        assertThrows(IllegalStateException::class.java) { GuardPreferences.incrementResetEpoch(prefs) }
        assertEquals(1, prefs.commitCount)
        assertEquals(0, prefs.applyCount)
    }

    @Test
    fun guardPreferencesUsesCommitWhenIncrementingResetEpoch() {
        val prefs = RecordingSharedPreferences()
        assertEquals(1L, GuardPreferences.incrementResetEpoch(prefs))
        assertEquals(2L, GuardPreferences.incrementResetEpoch(prefs))
        assertEquals(2L, GuardPreferences.readResetEpoch(prefs))
        assertEquals(2, prefs.commitCount)
        assertEquals(0, prefs.applyCount)
    }

    private class RecordingSharedPreferences(private val commitSucceeds: Boolean = true) : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()
        var commitCount = 0
            private set
        var applyCount = 0
            private set

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)
        override fun getString(key: String?, defValue: String?): String? = (values[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (values[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (values[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (values[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (values[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, value: MutableSet<String>?) = apply { if (key != null) pending[key] = value }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { pending.clear(); values.clear() }
            override fun commit(): Boolean {
                commitCount++
                if (commitSucceeds) values.putAll(pending)
                return commitSucceeds
            }
            override fun apply() {
                values.putAll(pending)
                applyCount++
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
