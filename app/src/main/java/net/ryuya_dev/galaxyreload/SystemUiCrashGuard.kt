package net.ryuya_dev.galaxyreload

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.system.Os
import dev.ryuya.xposedkit.CrashGuardPolicy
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

    /** 監視記録だけではフックの稼働は確定しない。照会時に現在の PID とサポート情報も検証する。 */
    enum class Status { MISSING, UNINITIALIZED, STOPPED, MONITORING, BLOCKED }

    data class EffectiveStatus(
        val status: Status,
        val crashCount: Int = 0,
        val resetEpoch: Long = 0L,
        val blockedAtMs: Long = 0L,
        val sessionPid: Int = 0,
    ) {
        val blocked: Boolean get() = status == Status.BLOCKED
    }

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
    ) {
        fun matches(moduleVersion: Int, hostVersion: Long, fingerprint: String): Boolean =
            this.moduleVersion > 0 && this.moduleVersion == moduleVersion &&
                this.hostVersion == hostVersion && this.fingerprint == fingerprint
    }

    private val stateFile: File get() = File(guardDir, GUARD_FILE_NAME)
    private val tempFile: File get() = File(guardDir, "$GUARD_FILE_NAME.tmp")
    private val lockFile: File get() = File(guardDir, LOCK_FILE_NAME)

    /** 前回の終了履歴を評価し、許可時は今回の監視対象も同じロック内で一度だけ保存する。 */
    fun evaluateBeforeInstall(
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        exits: List<ExitRecord>,
        sessionPid: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Decision = withLock(ownerUid = null) {
        require(sessionPid > 0)
        val previous = readStateLocked()
        val sameVersion = previous.matches(moduleVersion, hostVersion, fingerprint)
        if (sameVersion && previous.blocked) {
            return@withLock Decision(false, true, previous.crashTimestamps.size, previous.resetEpoch)
        }

        val crashes = if (sameVersion) previous.crashTimestamps.toMutableList() else mutableListOf<Long>()
        var lastExitMs = previous.lastProcessedExitMs
        var lastExitPid = previous.lastProcessedExitPid
        var blocked = false
        if (!sameVersion) {
            // 初回導入と更新時は過去の終了を計上せず、処理済みの位置だけを進める。
            val latest = exits.maxWithOrNull(EXIT_ORDER)
            if (latest != null && isNewerExit(latest, lastExitMs, lastExitPid)) {
                lastExitMs = latest.timestampMs
                lastExitPid = latest.pid
            }
        } else if (previous.sessionActive && previous.sessionPid > 0) {
            val sessionExits = exits.filter {
                it.processName == SYSTEM_UI && it.pid == previous.sessionPid &&
                    it.timestampMs >= previous.sessionStartMs && it.timestampMs > 0L
            }.sortedWith(EXIT_ORDER)
            for (record in sessionExits) {
                if (!isNewerExit(record, lastExitMs, lastExitPid)) continue
                lastExitMs = record.timestampMs
                lastExitPid = record.pid
                if (!isQualifyingCrash(record)) continue

                // 次の起動が遅れても、異常終了した瞬間の 120 秒窓で判定する。
                crashes.removeAll { it > record.timestampMs || record.timestampMs - it > CRASH_WINDOW_MS }
                crashes.add(record.timestampMs)
                if (crashes.size >= CRASH_THRESHOLD) {
                    blocked = true
                    break
                }
            }
        }

        // 発動時は根拠となった履歴を保持し、未発動時だけ次の監視開始時刻まで窓を進める。
        if (!blocked) crashes.removeAll { nowMs - it > CRASH_WINDOW_MS }
        val updated = GuardState(
            moduleVersion = moduleVersion,
            hostVersion = hostVersion,
            fingerprint = fingerprint,
            resetEpoch = previous.resetEpoch,
            blocked = blocked,
            blockedAtMs = if (blocked) nowMs else 0L,
            sessionActive = !blocked,
            sessionPid = if (blocked) 0 else sessionPid,
            sessionStartMs = if (blocked) 0L else nowMs,
            lastProcessedExitMs = lastExitMs,
            lastProcessedExitPid = lastExitPid,
            crashTimestamps = crashes,
        )
        writeStateLocked(updated, ownerUid = null)
        Decision(
            allowed = !blocked,
            blocked = blocked,
            crashCount = crashes.size,
            resetEpoch = updated.resetEpoch,
            autoCleared = !sameVersion && (previous.blocked || previous.crashTimestamps.isNotEmpty()),
        )
    }

    /** 別の SystemUI が監視を引き継いでいた場合、その監視は終了させない。 */
    fun markSessionStopped(pid: Int) = withLock(ownerUid = null) {
        val current = readStateLocked()
        if (!current.sessionActive || current.sessionPid != pid) return@withLock
        writeStateLocked(
            current.copy(sessionActive = false, sessionPid = 0, sessionStartMs = 0L),
            ownerUid = null,
        )
    }

    /** 対象バージョンの監視記録がない場合は、稼働確認前の状態として返す。 */
    fun readEffectiveStatus(
        moduleVersion: Int,
        hostVersion: Long,
        fingerprint: String,
        ownerUid: Int? = null,
    ): EffectiveStatus {
        if (!stateFile.isFile) return EffectiveStatus(Status.MISSING)
        val state = readState(ownerUid)
        if (!state.matches(moduleVersion, hostVersion, fingerprint)) {
            return EffectiveStatus(Status.UNINITIALIZED, resetEpoch = state.resetEpoch)
        }
        val status = when {
            state.blocked -> Status.BLOCKED
            !state.sessionActive -> Status.STOPPED
            state.sessionPid <= 0 || state.sessionStartMs <= 0L -> Status.UNINITIALIZED
            else -> Status.MONITORING
        }
        return EffectiveStatus(
            status = status,
            crashCount = state.crashTimestamps.size,
            resetEpoch = state.resetEpoch,
            blockedAtMs = state.blockedAtMs,
            sessionPid = if (status == Status.MONITORING) state.sessionPid else 0,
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
        val keepSession = current.matches(moduleVersion, hostVersion, fingerprint) &&
            !current.blocked && current.sessionActive && current.sessionPid > 0
        val resetState = GuardState(
            moduleVersion = moduleVersion,
            hostVersion = hostVersion,
            fingerprint = fingerprint,
            resetEpoch = nextEpoch,
            sessionActive = keepSession,
            sessionPid = if (keepSession) current.sessionPid else 0,
            sessionStartMs = if (keepSession) nowMs else 0L,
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
        private val EXIT_ORDER = compareBy<ExitRecord> { it.timestampMs }.thenBy { it.pid }

        // ApplicationExitInfo / RunningAppProcessInfo の定数値（JVM ユニットテストでも直接参照可能）
        const val REASON_SIGNALED = 2
        const val REASON_CRASH = 4
        const val REASON_CRASH_NATIVE = 5
        const val REASON_ANR = 6
        const val IMPORTANCE_FOREGROUND = 100

        private const val DIR_MODE = 448 // 所有者のみアクセス可能（0700）
        private const val FILE_MODE = 384 // 所有者のみ読み書き可能（0600）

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
        check(store.edit().putLong(KEY_RESET_EPOCH, nextEpoch).commit()) {
            "クラッシュ保護のリセット世代を保存できませんでした"
        }
        return nextEpoch
    }

    internal fun readResetEpoch(store: SharedPreferences): Long =
        store.getLong(KEY_RESET_EPOCH, 0L)
}
