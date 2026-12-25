package net.ryuya_dev.galaxyreload

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReloadCommandTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun timeoutOnlyRequestsManualUnlockAfterAConfirmedPidChange() {
        assertEquals("RELOAD_TIMEOUT", ReloadCommand.timeoutResult(101, 0))
        assertEquals("RELOAD_TIMEOUT", ReloadCommand.timeoutResult(101, -1))
        assertEquals("RELOAD_TIMEOUT", ReloadCommand.timeoutResult(101, 101))
        assertEquals("UNLOCK_NEEDED", ReloadCommand.timeoutResult(101, 102))
    }

    @Test
    fun completionWaitsForMatchingFinalRecordAndCachesOnlyTheCompletedPid() {
        val directory = tempFolder.newFolder().toPath()
        val result = directory.resolve(ReloadTicket.RESULT)
        val reader = ReloadCommand.CompletionReader(result, "current")
        fun publish(phase: String, nonce: String) {
            val temporary = Files.createTempFile(directory, "result-", ".tmp")
            temporary.toFile().writeText("phase=$phase\nnonce=$nonce\npid=102\n")
            Files.move(temporary, result, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }
        assertEquals(0, reader.resumedPid())
        publish("accepted", "current")
        assertEquals(0, reader.resumedPid())
        assertEquals(0, reader.resumedPid())
        publish("resumed", "previous")
        assertEquals(0, reader.resumedPid())
        publish("resumed", "current")
        assertEquals(102, reader.resumedPid())
        Files.delete(result)
        assertEquals(102, reader.resumedPid())
    }

    @Test
    fun guardReportsMissingUninitializedStoppedAndBlockedSeparately() {
        val directory = tempFolder.newFolder()
        val guard = SystemUiCrashGuard(directory)
        fun status() = ReloadCommand.guardStatusCode(guard.readEffectiveStatus(29, 3600L, "fp"), 101) {
            error("監視中のセッションがないのにサポート情報を照会した")
        }

        assertEquals("GUARD_MISSING", status())
        assertEquals(R.string.reload_guard_status_missing, guardMessage(status()))
        File(directory, SystemUiCrashGuard.GUARD_FILE_NAME).writeText("schemaVersion=1\n")
        assertEquals("GUARD_UNINITIALIZED", status())
        guard.evaluateBeforeInstall(28, 3600L, "fp", emptyList(), 101, 1_000L)
        assertEquals(R.string.reload_guard_status_uninitialized, guardMessage(status()))
        guard.evaluateBeforeInstall(29, 3600L, "fp", emptyList(), 101, 2_000L)
        guard.markSessionStopped(101)
        assertEquals("GUARD_STOPPED", status())
        assertEquals(R.string.reload_guard_status_stopped, guardMessage(status()))

        val blocked = SystemUiCrashGuard.EffectiveStatus(SystemUiCrashGuard.Status.BLOCKED)
        assertEquals("GUARD_BLOCKED", ReloadCommand.guardStatusCode(blocked, 101) { true })
        assertEquals(R.string.reload_guard_status_blocked, guardMessage("GUARD_BLOCKED"))
    }

    @Test
    fun onlyCurrentMonitoredPidAndMatchingSupportCanReportActiveProtection() {
        val status = SystemUiCrashGuard.EffectiveStatus(SystemUiCrashGuard.Status.MONITORING, sessionPid = 101)
        val support = Properties().apply {
            setProperty("protocol", ReloadTicket.PROTOCOL.toString())
            setProperty("pid", "101")
            setProperty("boot", "42")
            setProperty("sdk", "37")
            setProperty("moduleVersion", "29")
        }
        fun code(pid: Int) = ReloadCommand.guardStatusCode(status, pid) {
            ReloadCommand.matchesSupport(support, it, 42, 37, 29)
        }
        assertEquals("GUARD_OK", code(101))
        assertEquals(R.string.reload_guard_status_ok, guardMessage(code(101)))
        assertEquals("GUARD_UNCONFIRMED", code(0))
        assertEquals("GUARD_UNCONFIRMED", ReloadCommand.guardStatusCode(status, 102) { true })
        for (key in listOf("protocol", "pid", "boot", "sdk", "moduleVersion")) {
            val original = support.getProperty(key)
            support.setProperty(key, "999")
            assertEquals(key, "GUARD_UNCONFIRMED", code(101))
            support.setProperty(key, original)
        }
        support.clear()
        assertEquals("GUARD_UNCONFIRMED", code(101))
        assertEquals(R.string.reload_guard_status_unconfirmed, guardMessage(code(101)))
        assertEquals(R.string.reload_guard_status_unconfirmed, guardMessage("SETUP"))
        assertEquals(R.string.reload_guard_status_unknown, guardMessage("READY"))
        assertEquals(R.string.reload_guard_status_unknown, guardMessage("RELOADED"))
    }

    @Test
    fun processOwnerMustMatchAllFourUidColumns() {
        assertTrue(ReloadCommand.matchesUid("Uid:\t1000\t1000\t1000\t1000", 1000))
        assertFalse(ReloadCommand.matchesUid("Uid: 1000 1000 1001 1000", 1000))
        assertFalse(ReloadCommand.matchesUid("Uid: 1000 1000 1000", 1000))
        assertFalse(ReloadCommand.matchesUid("Uid: 1001 1001 1001 1001", 1000))
        assertFalse(ReloadCommand.matchesUid("Gid: 1000 1000 1000 1000", 1000))
    }
}
