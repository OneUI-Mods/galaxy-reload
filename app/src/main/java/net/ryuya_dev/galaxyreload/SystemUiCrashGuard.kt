package net.ryuya_dev.galaxyreload

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.system.Os
import dev.ryuya.xposedkit.CrashGuardPolicy
import dev.ryuya.xposedkit.CrashGuardState
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties

/**
 * `com.android.systemui` 向けの軽量 CrashGuard。
 * DE ストレージ専用サブディレクトリ `galaxyreload_guard/guard.properties` へ
 * `FileChannel.lock()` + `fd.sync()` + 原子リネームで状態を保存する。
 *
 * `galaxy-reload` 自身が送る `SIGTERM` (`REASON_SIGNALED`) 等の意図的な再起動は
 * クラッシュとしてカウントせず、`ReloadSession` 稼働開始後の
 * `REASON_CRASH` / `REASON_CRASH_NATIVE` / フォアグラウンド `REASON_ANR` のみを
 * 120 秒間のスライディング窓で 3 回検知したときだけ自動抑止（`blocked=true`）する。
 */
internal class SystemUiCrashGuard(
    private val guardDir: File,
) {
    /** `ApplicationExitInfo` から抽出した終了レコード（JVM テスト可能形式）。 */
    data class ExitRecord(
        val pid: Int,
        val processName: String,
        val reason: Int,
        val importance: Int,
        val timestampMs: Long,
    )

    /** インストール前評価の結果。 */
    data class Decision(
        val allowed: Boolean,
        val blocked: Boolean,
        val crashCount: Int,
        val resetEpoch: Long,
        val autoCleared: Boolean = false,
    )

    /** 現在の保護状態スナップショット（CLI・UI 表示用）。 */
    data class EffectiveStatus(
        val blocked: Boolean,
        val crashCount: Int,
        val resetEpoch: Long,
        val blockedAtMs: Long,
    )

    /** 永続化ファイルに保持する内部状態。 */
    data class GuardState(
        val moduleVersion: Int = 0,
        val hostVersion: Long = 0L,
        val fingerprint: String = "",
        val resetEpoch: Long = 0L,
        val blocked: Boolean = false,
        val blockedAtMs: Long = 0L,
        val sessionActive: Boolean = false,
        val sessionPid: Int = 0,
        val sessionStartMs: Long = 0L,
        val lastProcessedExitMs: Long = 0L,
        val lastProcessedExitPid: Int = 0,
        val crashTimestamps: List<Long> = emptyList(),
    )

    private val stateFile: File get() = File(guardDir, GUARD_FILE_NAME)
    private val tempFile: File get() = File(guardDir, "$GUARD_FILE_NAME.tmp")
    private val lockFile: File get() = File(guardDir, LOCK_FILE_NAME)

    /**
     * `ReloadSession` を組み込む前に過去の異常終了履歴を評価し、実行可否を返す。
     * モジュール版・SystemUI 版・`Build.FINGERPRINT` が変化している場合はブロックを自動解除する。
     */
    fun evaluateBeforeInstall(
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        exits: List<ExitRecord>,
        nowMs: Long = System.currentTimeMillis(),
    ): Decision = withLock(ownerUid = null) {
        val previous = readStateLocked()
        val versionChanged = previous.moduleVersion != 0 && (
            previous.moduleVersion != moduleVersion ||
                previous.hostVersion != hostVersion ||
                previous.fingerprint != fingerprint
            )

        val latestExit = exits.maxWithOrNull(compareBy<ExitRecord> { it.timestampMs }.thenBy { it.pid })
        if (versionChanged) {
            val watermarkMs = maxOf(previous.lastProcessedExitMs, latestExit?.timestampMs ?: 0L)
            val watermarkPid = if (latestExit != null && latestExit.timestampMs >= previous.lastProcessedExitMs) {
                latestExit.pid
            } else {
                previous.lastProcessedExitPid
            }
            val cleared = GuardState(
                moduleVersion = moduleVersion,
                hostVersion = hostVersion,
                fingerprint = fingerprint,
                resetEpoch = previous.resetEpoch,
                blocked = false,
                blockedAtMs = 0L,
                sessionActive = false,
                sessionPid = 0,
                sessionStartMs = 0L,
                lastProcessedExitMs = watermarkMs,
                lastProcessedExitPid = watermarkPid,
                crashTimestamps = emptyList(),
            )
            writeStateLocked(cleared, ownerUid = null)
            return@withLock Decision(
                allowed = true,
                blocked = false,
                crashCount = 0,
                resetEpoch = previous.resetEpoch,
                autoCleared = previous.blocked || previous.crashTimestamps.isNotEmpty(),
            )
        }

        if (previous.blocked) {
            return@withLock Decision(
                allowed = false,
                blocked = true,
                crashCount = previous.crashTimestamps.size,
                resetEpoch = previous.resetEpoch,
            )
        }

        var nextProcessedMs = previous.lastProcessedExitMs
        var nextProcessedPid = previous.lastProcessedExitPid
        val combinedCrashes = previous.crashTimestamps.toMutableList()

        if (previous.sessionActive && previous.sessionPid > 0) {
            val sessionExits = exits
                .filter { record ->
                    record.processName == SYSTEM_UI &&
                        record.pid == previous.sessionPid &&
                        record.timestampMs >= previous.sessionStartMs &&
                        isNewerExit(record, previous.lastProcessedExitMs, previous.lastProcessedExitPid)
                }
                .sortedWith(compareBy<ExitRecord> { it.timestampMs }.thenBy { it.pid })

            for (record in sessionExits) {
                if (isQualifyingCrash(record)) {
                    combinedCrashes.add(record.timestampMs)
                }
                if (record.timestampMs > nextProcessedMs ||
                    (record.timestampMs == nextProcessedMs && record.pid != nextProcessedPid)
                ) {
                    nextProcessedMs = record.timestampMs
                    nextProcessedPid = record.pid
                }
            }
        } else if (previous.moduleVersion == 0 && latestExit != null) {
            // 初回導入時は導入以前の終了履歴を誤計上しないよう基準時刻だけ記録する。
            nextProcessedMs = maxOf(nextProcessedMs, latestExit.timestampMs)
            nextProcessedPid = latestExit.pid
        }

        val anchorMs = maxOf(nowMs, combinedCrashes.maxOrNull() ?: 0L)
        val prunedCrashes = combinedCrashes
            .filter { ts -> ts > 0L && ts <= anchorMs && (anchorMs - ts) <= CRASH_WINDOW_MS }
            .sorted()

        // スライディング窓内の対象クラッシュだけを時系列順に共通ポリシーへ渡す。
        val scopeSignature = "$hostVersion|$fingerprint"
        var kitState: CrashGuardState =
            CrashGuardPolicy.evaluateHealthy(moduleVersion, scopeSignature, previous.resetEpoch)
        for (ts in prunedCrashes) {
            kitState = CrashGuardPolicy.evaluateBegin(
                kitState,
                moduleVersion,
                scopeSignature,
                previous.resetEpoch,
                nowMs = ts,
                maxStrikes = CRASH_THRESHOLD,
                strikeWindowMs = CRASH_WINDOW_MS,
            ).second
        }

        if (kitState.disabled) {
            val blockedState = GuardState(
                moduleVersion = moduleVersion,
                hostVersion = hostVersion,
                fingerprint = fingerprint,
                resetEpoch = previous.resetEpoch,
                blocked = true,
                blockedAtMs = nowMs,
                sessionActive = false,
                sessionPid = 0,
                sessionStartMs = 0L,
                lastProcessedExitMs = nextProcessedMs,
                lastProcessedExitPid = nextProcessedPid,
                crashTimestamps = prunedCrashes,
            )
            writeStateLocked(blockedState, ownerUid = null)
            return@withLock Decision(
                allowed = false,
                blocked = true,
                crashCount = prunedCrashes.size,
                resetEpoch = previous.resetEpoch,
            )
        }

        val evaluatedState = GuardState(
            moduleVersion = moduleVersion,
            hostVersion = hostVersion,
            fingerprint = fingerprint,
            resetEpoch = previous.resetEpoch,
            blocked = false,
            blockedAtMs = 0L,
            sessionActive = false,
            sessionPid = 0,
            sessionStartMs = 0L,
            lastProcessedExitMs = nextProcessedMs,
            lastProcessedExitPid = nextProcessedPid,
            crashTimestamps = prunedCrashes,
        )
        writeStateLocked(evaluatedState, ownerUid = null)
        Decision(
            allowed = true,
            blocked = false,
            crashCount = prunedCrashes.size,
            resetEpoch = previous.resetEpoch,
        )
    }

    /** `ReloadSession` の稼働開始を記録する。これ以降に発生した異常クラッシュのみ監視対象となる。 */
    fun markSessionStarted(
        pid: Int,
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = withLock(ownerUid = null) {
        val current = readStateLocked()
        if (current.blocked) return@withLock
        val updated = current.copy(
            moduleVersion = moduleVersion,
            hostVersion = hostVersion,
            fingerprint = fingerprint,
            sessionActive = true,
            sessionPid = pid,
            sessionStartMs = nowMs,
        )
        writeStateLocked(updated, ownerUid = null)
    }

    /** `ReloadSession` が正常にフックを解除して停止した際にセッション稼働フラグを下ろす。 */
    fun markSessionStopped() = withLock(ownerUid = null) {
        val current = readStateLocked()
        if (!current.sessionActive) return@withLock
        writeStateLocked(
            current.copy(sessionActive = false, sessionPid = 0, sessionStartMs = 0L),
            ownerUid = null,
        )
    }

    /**
     * 現在の保護状態を読み取る。
     * モジュール版・SystemUI 版・`Build.FINGERPRINT` 更新後は自動的に解除済みとして返す。
     */
    fun readEffectiveStatus(
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        ownerUid: Int? = null,
    ): EffectiveStatus {
        val state = readState(ownerUid)
        val versionChanged = state.moduleVersion != 0 && (
            state.moduleVersion != moduleVersion ||
                state.hostVersion != hostVersion ||
                state.fingerprint != fingerprint
            )
        if (versionChanged) {
            return EffectiveStatus(
                blocked = false,
                crashCount = 0,
                resetEpoch = state.resetEpoch,
                blockedAtMs = 0L,
            )
        }
        return EffectiveStatus(
            blocked = state.blocked,
            crashCount = state.crashTimestamps.size,
            resetEpoch = state.resetEpoch,
            blockedAtMs = state.blockedAtMs,
        )
    }

    /**
     * UI / CLI からの手動リセットを実行し、`resetEpoch` を更新してブロックを解除する。
     * root プロセスから呼ばれる場合は `ownerUid` を指定して SystemUI 所有権を保つ。
     */
    fun manualReset(
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        minEpoch: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        ownerUid: Int? = null,
    ): Long = withLock(ownerUid = ownerUid) {
        val current = readStateLocked()
        val nextEpoch = maxOf(current.resetEpoch + 1L, minEpoch)
        val resetState = GuardState(
            moduleVersion = moduleVersion,
            hostVersion = hostVersion,
            fingerprint = fingerprint,
            resetEpoch = nextEpoch,
            blocked = false,
            blockedAtMs = 0L,
            sessionActive = false,
            sessionPid = 0,
            sessionStartMs = 0L,
            lastProcessedExitMs = maxOf(current.lastProcessedExitMs, nowMs),
            lastProcessedExitPid = current.lastProcessedExitPid,
            crashTimestamps = emptyList(),
        )
        writeStateLocked(resetState, ownerUid = ownerUid)
        nextEpoch
    }

    /** root からの照会で SystemUI が開けないロックファイルを作らない。 */
    fun readState(ownerUid: Int? = null): GuardState {
        if (!stateFile.isFile) return GuardState()
        // ロックがない場合や取得できない場合も、原子的に置換される状態ファイルを直接読める。
        if (!lockFile.isFile) return readStateLocked()
        return runCatching { withExistingLock(ownerUid = ownerUid) { readStateLocked() } }
            .getOrElse { readStateLocked() }
    }

    private inline fun <T> withExistingLock(ownerUid: Int?, block: () -> T): T {
        val result = FileChannel.open(lockFile.toPath(), StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { block() }
        }
        if (ownerUid != null && ownerUid > 0) applyOwnershipAndMode(lockFile, ownerUid, FILE_MODE)
        return result
    }

    private inline fun <T> withLock(ownerUid: Int?, block: () -> T): T {
        if (!guardDir.exists()) {
            guardDir.mkdirs()
            applyOwnershipAndMode(guardDir, ownerUid, DIR_MODE)
        }
        val result = FileChannel.open(
            lockFile.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        ).use { channel ->
            channel.lock().use { block() }
        }
        applyOwnershipAndMode(lockFile, ownerUid, FILE_MODE)
        return result
    }

    private fun readStateLocked(): GuardState {
        if (!stateFile.isFile) return GuardState()
        val props = Properties()
        runCatching {
            FileInputStream(stateFile).use { props.load(it) }
        }.onFailure {
            return GuardState()
        }
        val schema = props.getProperty(PROP_SCHEMA)?.toIntOrNull() ?: 0
        if (schema != SCHEMA_VERSION) return GuardState()
        val timestamps = props.getProperty(PROP_CRASH_TIMESTAMPS).orEmpty()
            .split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { it > 0L }
        return GuardState(
            moduleVersion = props.getProperty(PROP_MODULE_VERSION)?.toIntOrNull() ?: 0,
            hostVersion = props.getProperty(PROP_HOST_VERSION)?.toLongOrNull() ?: 0L,
            fingerprint = props.getProperty(PROP_FINGERPRINT).orEmpty(),
            resetEpoch = props.getProperty(PROP_RESET_EPOCH)?.toLongOrNull() ?: 0L,
            blocked = props.getProperty(PROP_BLOCKED)?.toBooleanStrictOrNull() ?: false,
            blockedAtMs = props.getProperty(PROP_BLOCKED_AT_MS)?.toLongOrNull() ?: 0L,
            sessionActive = props.getProperty(PROP_SESSION_ACTIVE)?.toBooleanStrictOrNull() ?: false,
            sessionPid = props.getProperty(PROP_SESSION_PID)?.toIntOrNull() ?: 0,
            sessionStartMs = props.getProperty(PROP_SESSION_START_MS)?.toLongOrNull() ?: 0L,
            lastProcessedExitMs = props.getProperty(PROP_LAST_EXIT_MS)?.toLongOrNull() ?: 0L,
            lastProcessedExitPid = props.getProperty(PROP_LAST_EXIT_PID)?.toIntOrNull() ?: 0,
            crashTimestamps = timestamps,
        )
    }

    private fun writeStateLocked(state: GuardState, ownerUid: Int?) {
        if (!guardDir.exists()) {
            guardDir.mkdirs()
            applyOwnershipAndMode(guardDir, ownerUid, DIR_MODE)
        }
        val props = Properties().apply {
            setProperty(PROP_SCHEMA, SCHEMA_VERSION.toString())
            setProperty(PROP_MODULE_VERSION, state.moduleVersion.toString())
            setProperty(PROP_HOST_VERSION, state.hostVersion.toString())
            setProperty(PROP_FINGERPRINT, state.fingerprint)
            setProperty(PROP_RESET_EPOCH, state.resetEpoch.toString())
            setProperty(PROP_BLOCKED, state.blocked.toString())
            setProperty(PROP_BLOCKED_AT_MS, state.blockedAtMs.toString())
            setProperty(PROP_SESSION_ACTIVE, state.sessionActive.toString())
            setProperty(PROP_SESSION_PID, state.sessionPid.toString())
            setProperty(PROP_SESSION_START_MS, state.sessionStartMs.toString())
            setProperty(PROP_LAST_EXIT_MS, state.lastProcessedExitMs.toString())
            setProperty(PROP_LAST_EXIT_PID, state.lastProcessedExitPid.toString())
            setProperty(PROP_CRASH_TIMESTAMPS, state.crashTimestamps.joinToString(","))
        }
        FileOutputStream(tempFile).use { output ->
            props.store(output, "GalaxyReload SystemUiCrashGuard")
            output.flush()
            output.fd.sync()
        }
        applyOwnershipAndMode(tempFile, ownerUid, FILE_MODE)
        try {
            Files.move(
                tempFile.toPath(),
                stateFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: UnsupportedOperationException) {
            Files.move(
                tempFile.toPath(),
                stateFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
        applyOwnershipAndMode(stateFile, ownerUid, FILE_MODE)
    }

    private fun applyOwnershipAndMode(target: File, ownerUid: Int?, mode: Int) {
        runCatching {
            if (ownerUid != null && ownerUid > 0) {
                Os.chown(target.absolutePath, ownerUid, ownerUid)
            }
            Os.chmod(target.absolutePath, mode)
        }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val SYSTEM_UI = "com.android.systemui"
        const val GUARD_DIR_NAME = "galaxyreload_guard"
        const val GUARD_FILE_NAME = "guard.properties"
        const val LOCK_FILE_NAME = "guard.lock"
        const val CRASH_WINDOW_MS = 120_000L
        const val CRASH_THRESHOLD = CrashGuardPolicy.DEFAULT_MAX_STRIKES

        // ApplicationExitInfo / RunningAppProcessInfo の定数値（JVM ユニットテストでも直接参照可能）
        const val REASON_SIGNALED = 2
        const val REASON_CRASH = 4
        const val REASON_CRASH_NATIVE = 5
        const val REASON_ANR = 6
        const val IMPORTANCE_FOREGROUND = 100

        private const val DIR_MODE = 448 // 0700
        private const val FILE_MODE = 384 // 0600

        private const val PROP_SCHEMA = "schemaVersion"
        private const val PROP_MODULE_VERSION = "moduleVersion"
        private const val PROP_HOST_VERSION = "hostVersion"
        private const val PROP_FINGERPRINT = "fingerprint"
        private const val PROP_RESET_EPOCH = "resetEpoch"
        private const val PROP_BLOCKED = "blocked"
        private const val PROP_BLOCKED_AT_MS = "blockedAtMs"
        private const val PROP_SESSION_ACTIVE = "sessionActive"
        private const val PROP_SESSION_PID = "sessionPid"
        private const val PROP_SESSION_START_MS = "sessionStartMs"
        private const val PROP_LAST_EXIT_MS = "lastProcessedExitMs"
        private const val PROP_LAST_EXIT_PID = "lastProcessedExitPid"
        private const val PROP_CRASH_TIMESTAMPS = "crashTimestamps"

        /**
         * カウント対象の異常終了かを判定する。
         * `REASON_CRASH` / `REASON_CRASH_NATIVE` / フォアグラウンド `REASON_ANR` のみを対象とし、
         * `galaxy-reload` による `REASON_SIGNALED` (SIGTERM) や正常終了は一切カウントしない。
         */
        fun isQualifyingCrash(record: ExitRecord): Boolean {
            if (record.processName != SYSTEM_UI) return false
            return when (record.reason) {
                REASON_CRASH, REASON_CRASH_NATIVE -> true
                REASON_ANR -> record.importance in 1..IMPORTANCE_FOREGROUND
                else -> false
            }
        }

        private fun isNewerExit(record: ExitRecord, lastMs: Long, lastPid: Int): Boolean =
            record.timestampMs > lastMs || (record.timestampMs == lastMs && record.pid != lastPid)

        /** SystemUI プロセス内の DE ストレージ専用サブディレクトリからインスタンスを生成する。 */
        fun forContext(context: Context): SystemUiCrashGuard {
            val deContext = context.createDeviceProtectedStorageContext()
            return SystemUiCrashGuard(File(deContext.filesDir, GUARD_DIR_NAME))
        }

        /** `ActivityManager` から SystemUI の過去終了履歴を取得する。 */
        fun collectHistoricalExits(context: Context): List<ExitRecord> {
            val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
            val infos = runCatching {
                am.getHistoricalProcessExitReasons(SYSTEM_UI, 0, 16)
            }.getOrDefault(emptyList())
            return infos.map { info ->
                ExitRecord(
                    pid = info.pid,
                    processName = info.processName.orEmpty(),
                    reason = info.reason,
                    importance = info.importance,
                    timestampMs = info.timestamp,
                )
            }
        }

        /** ホスト SystemUI の `longVersionCode` を取得する。 */
        fun readSystemUiVersionCode(context: Context): Long = runCatching {
            context.packageManager.getPackageInfo(SYSTEM_UI, 0).longVersionCode
        }.getOrDefault(0L)
    }
}

/** UI 側で手動リセット世代（`resetEpoch`）を `commit()` で永続化するヘルパー。 */
internal object GuardPreferences {
    private const val PREFS_NAME = "galaxyreload_guard_ui"
    private const val KEY_RESET_EPOCH = "reset_epoch"

    /** UI から手動リセットを要求し、更新後の `resetEpoch` を `commit()` で保存して返す。 */
    fun incrementResetEpoch(context: Context): Long =
        incrementResetEpoch(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    internal fun incrementResetEpoch(store: SharedPreferences): Long {
        val nextEpoch = store.getLong(KEY_RESET_EPOCH, 0L) + 1L
        store.edit().putLong(KEY_RESET_EPOCH, nextEpoch).commit()
        return nextEpoch
    }

    internal fun readResetEpoch(store: SharedPreferences): Long =
        store.getLong(KEY_RESET_EPOCH, 0L)
}
