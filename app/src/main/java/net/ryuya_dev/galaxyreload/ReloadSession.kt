package net.ryuya_dev.galaxyreload

import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.LocalSocketAddress.Namespace
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings.Global
import android.system.Os
import android.system.OsConstants
import android.util.Log
import dev.ryuya.xposedkit.AutoDeoptSession
import dev.ryuya.xposedkit.FileDeoptCacheStore
import dev.ryuya.xposedkit.HookTransaction
import dev.ryuya.xposedkit.UnlockGate
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedInterface.HookHandle
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.lang.Boolean as JavaBoolean

internal data class SessionSnapshot(val mediator: Any, val ticket: ReloadTicket, val deadline: Long)

/**
 * Binder スレッドとメインスレッドでセッションの状態遷移を直列化する。
 * SystemUI の内部ロックとの競合を避けるため、リフレクションとソケット通信は必ずロック外で行う。
 */
internal class ReloadSessionState {
    private val lock = Any()
    private val hookTransaction = HookTransaction()
    private var active = false
    private var stopped = false
    private var mediator: Any? = null
    private var ticket: ReloadTicket? = null
    private var deadline = 0L

    fun isActive(): Boolean = synchronized(lock) { active && !stopped }

    fun isStopped(): Boolean = synchronized(lock) { stopped }

    fun registerHook(handle: HookHandle): Boolean {
        synchronized(lock) {
            if (!stopped) {
                hookTransaction.addHook(handle)
                return true
            }
        }
        // 登録中に停止した場合は、停止処理の解除対象に含まれないフックをここで解除する。
        runCatching { handle.unhook() }
        return false
    }

    fun commitHooks() {
        synchronized(lock) {
            if (!stopped) hookTransaction.commit()
        }
    }

    fun activate(mediator: Any, ticket: ReloadTicket, deadline: Long): Boolean = synchronized(lock) {
        if (stopped) return false
        this.mediator = mediator
        this.ticket = ticket
        this.deadline = deadline
        active = true
        true
    }

    fun activeSnapshot(): SessionSnapshot? = synchronized(lock) {
        if (!active || stopped) return null
        SessionSnapshot(mediator ?: return null, ticket ?: return null, deadline)
    }

    fun runWhileNotStopped(action: () -> Unit): Boolean = synchronized(lock) {
        if (stopped) return false
        action()
        true
    }

    fun runWhileActive(expectedTicket: ReloadTicket? = null, action: () -> Unit): Boolean = synchronized(lock) {
        if (!active || stopped || (expectedTicket != null && ticket != expectedTicket)) return false
        action()
        true
    }

    fun completeResumed(
        expectedTicket: ReloadTicket,
        writeResult: () -> Unit,
        clearCallbacks: () -> Unit,
    ): Boolean = runWhileActive(expectedTicket) {
        // 書き込み失敗時は呼び出し元の停止処理でロック画面を復元できるよう、稼働状態を保つ。
        writeResult()
        finishLocked(showNativeLock = false, clearCallbacks = clearCallbacks)
    }

    fun finish(showNativeLock: Boolean, clearCallbacks: () -> Unit): Any? = synchronized(lock) {
        finishLocked(showNativeLock, clearCallbacks)
    }

    private fun finishLocked(showNativeLock: Boolean, clearCallbacks: () -> Unit): Any? {
        // 先に終了したスレッドが予約したロック画面の復元を消さない。
        if (!active) return null
        active = false
        clearCallbacks()
        return if (showNativeLock) mediator else null
    }

    fun stop(
        clearCallbacks: () -> Unit,
        onStopped: (restoreMediator: Any?, releaseHooks: () -> Unit) -> Unit,
    ): Boolean {
        val restoreMediator = synchronized(lock) {
            if (stopped) return false
            stopped = true
            finishLocked(showNativeLock = true, clearCallbacks = clearCallbacks)
        }
        try {
            onStopped(restoreMediator) { hookTransaction.releaseAll() }
        } finally {
            hookTransaction.releaseAll()
        }
        return true
    }
}

/** この SystemUI プロセスにおけるロック解除引き継ぎセッションを管理する。 */
internal class ReloadSession(
    private val module: ReloadHook,
    private val contract: ReloadContract.Binding,
    private val context: Context,
    private val guard: SystemUiCrashGuard? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private val state = ReloadSessionState()
    // 初回ロック解除前でも要求ファイルと解析キャッシュを利用できるようにする。
    private val deContext = context.createDeviceProtectedStorageContext()
    private val files = deContext.filesDir.toPath()
    private val autoDeopt = AutoDeoptSession(
        module = module,
        loader = context.classLoader,
        moduleInfo = runCatching { module.moduleApplicationInfo }.getOrNull(),
        moduleVersion = BuildConfig.VERSION_CODE,
        feature = "galaxy_reload_systemui",
        logTag = TAG,
        cacheStore = FileDeoptCacheStore(deContext.codeCacheDir),
    )
    private val boot = Global.getInt(context.contentResolver, Global.BOOT_COUNT, -1)

    fun install() {
        try {
            val declaringClasses = mutableSetOf<Class<*>>()
            fun hook(name: String, interceptor: io.github.libxposed.api.XposedInterface.Hooker) {
                if (state.isStopped()) return
                val target = contract.method(name)
                val handle = module.hook(target).setId("reload-$name")
                    .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(interceptor)
                if (!state.registerHook(handle)) return
                autoDeopt.record(target)
                declaringClasses += target.declaringClass
            }
            hook("onSystemReady") { chain ->
                try {
                    consume(chain.thisObject)
                } catch (error: Throwable) {
                    stop(error)
                }
                val result = try {
                    chain.proceed()
                } catch (error: Throwable) {
                    finish(true)
                    throw error
                }
                state.runWhileActive { main.post(::resumeWhenReady) }
                result
            }
            hook("doKeyguardLocked") { chain ->
                val snapshot = state.activeSnapshot()
                if (snapshot != null && chain.thisObject === snapshot.mediator) {
                    try {
                        if (chain.args[0] == null && eligible(snapshot) && state.isActive()) return@hook false
                        finish(true)
                    } catch (error: Throwable) {
                        stop(error)
                    }
                }
                chain.proceed()
            }
            hook("onStartedGoingToSleep") { chain ->
                finish(true)
                chain.proceed()
            }
            state.commitHooks()
            runCatching { autoDeopt.deoptimizeClassesSync(*declaringClasses.toTypedArray()) }
            runCatching { autoDeopt.scheduleCallGraph(context) }

            val support = Properties().apply {
                setProperty("protocol", ReloadTicket.PROTOCOL.toString())
                setProperty("pid", Process.myPid().toString())
                setProperty("boot", boot.toString())
                setProperty("sdk", Build.VERSION.SDK_INT.toString())
                setProperty("moduleVersion", BuildConfig.VERSION_CODE.toString())
            }
            if (state.runWhileNotStopped { write(ReloadTicket.SUPPORT, support) }) {
                Log.i(TAG, "SYSTEMUI_RELOAD_READY version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}")
            }
        } catch (error: Throwable) {
            stop(error)
        }
    }

    @Throws(Exception::class)
    private fun consume(owner: Any?) {
        if (state.isStopped()) return
        val request = files.resolve(ReloadTicket.REQUEST)
        if (!Files.exists(request, LinkOption.NOFOLLOW_LINKS)) return
        val properties: Properties
        try {
            val stat = Os.lstat(request.toString())
            if (
                !OsConstants.S_ISREG(stat.st_mode) ||
                    stat.st_uid != Process.myUid() ||
                    (stat.st_mode and 63) != 0 ||
                    stat.st_size > 2048
            )
                return
            properties = read(request)
        } finally {
            // 拒否・期限切れ・中断時も含め、判定前に要求を消費して再利用を防ぐ。
            Files.deleteIfExists(request)
        }
        val candidate = ReloadTicket.parse(properties) ?: return
        checkNotNull(owner)
        val user = selectedUserId(owner)
        val power = contract.get(owner, "mPM") as PowerManager
        if (
            !candidate.accepts(
                boot,
                user,
                SystemClock.uptimeMillis(),
                power.isInteractive,
                UnlockGate.isUnlocked(context),
            )
        )
            return
        // 古い要求だけで引き継がないよう、再起動中も画面を監視しているヘルパーに確認する。
        try {
            LocalSocket().use { socket ->
                socket.connect(
                    LocalSocketAddress(
                        "galaxy-reload-" + candidate.nonce,
                        Namespace.ABSTRACT,
                    ),
                )
                socket.setSoTimeout(1000)
                if (socket.getPeerCredentials().getUid() != 0) return
                socket
                    .getOutputStream()
                    .write((candidate.nonce + "\n").toByteArray(StandardCharsets.US_ASCII))
                if (
                    "ALLOW\n" !=
                        String(socket.getInputStream().readNBytes(6), StandardCharsets.US_ASCII)
                )
                    return
            }
        } catch (noLiveHelper: IOException) {
            return
        }
        if (!state.activate(owner, candidate, SystemClock.uptimeMillis() + 5000)) return
        val snapshot = state.activeSnapshot() ?: return
        if (!eligible(snapshot)) {
            finish(true)
            return
        }
        val result = candidate.properties()
        result.setProperty("phase", "accepted")
        result.setProperty("pid", Process.myPid().toString())
        state.runWhileActive(candidate) { write(ReloadTicket.RESULT, result) }
    }

    private fun selectedUserId(targetMediator: Any): Int {
        val interactor = contract.get(targetMediator, "mSelectedUserInteractor")!!
        return (contract.call(interactor, "getSelectedUserId") as Number).toInt()
    }

    @Throws(Exception::class)
    private fun eligible(snapshot: SessionSnapshot): Boolean {
        if (!state.isActive() || SystemClock.uptimeMillis() > snapshot.deadline) return false
        if (!(contract.get(snapshot.mediator, "mPM") as PowerManager).isInteractive) return false
        val user = selectedUserId(snapshot.mediator)
        if (user != snapshot.ticket.user) return false
        val monitor = contract.get(snapshot.mediator, "mUpdateMonitor") ?: return false
        if (
            JavaBoolean.TRUE == contract.call(monitor, "isUserInLockdown", user) ||
                !contract.forceLockClear(monitor) ||
                JavaBoolean.TRUE == contract.call(monitor, "isSimPinSecure")
        )
            return false
        val cancel = files.resolve(ReloadTicket.CANCEL)
        return !Files.exists(cancel) || snapshot.ticket.nonce != read(cancel).getProperty("nonce")
    }

    private fun observeCompletion() {
        val snapshot = state.activeSnapshot() ?: return
        try {
            if (!eligible(snapshot)) {
                finish(true)
                return
            }
            if (
                contract.get(snapshot.mediator, "mShowing") != true &&
                    keyguardState(snapshot.mediator) == "GONE"
            ) {
                val result = snapshot.ticket.properties()
                result.setProperty("phase", "resumed")
                result.setProperty("pid", Process.myPid().toString())
                state.completeResumed(
                    expectedTicket = snapshot.ticket,
                    writeResult = { write(ReloadTicket.RESULT, result) },
                    clearCallbacks = { main.removeCallbacksAndMessages(null) },
                )
            } else {
                state.runWhileActive(snapshot.ticket) { main.postDelayed(::observeCompletion, 100) }
            }
        } catch (error: Throwable) {
            stop(error)
        }
    }

    private fun resumeWhenReady() {
        val snapshot = state.activeSnapshot() ?: return
        try {
            if (!eligible(snapshot)) {
                finish(true)
                return
            }
            // 起動時の LOCKSCREEN 遷移で解除が上書きされ、ステータスバーが隠れたままになるのを防ぐ。
            if (
                contract.get(snapshot.mediator, "mSystemReady") != true ||
                    keyguardState(snapshot.mediator) != "LOCKSCREEN"
            ) {
                state.runWhileActive(snapshot.ticket) { main.postDelayed(::resumeWhenReady, 50) }
                return
            }
            val lazyController = contract.get(snapshot.mediator, "mKeyguardViewControllerLazy")!!
            val controller = contract.call(lazyController, "get")
            if (!state.isActive()) return
            contract.call(controller!!, "hide", SystemClock.uptimeMillis(), 0L)
            if (!state.isActive()) return
            contract.call(snapshot.mediator, "onKeyguardExitFinished", "Galaxy Reload resume")
            state.runWhileActive(snapshot.ticket) { main.postDelayed(::observeCompletion, 100) }
        } catch (error: Throwable) {
            stop(error)
        }
    }

    @Throws(Exception::class)
    private fun keyguardState(targetMediator: Any): String? {
        val interactor = contract.get(targetMediator, "mKeyguardInteractor")
        val transition = contract.get(interactor!!, "keyguardTransitionInteractor")
        val flow = contract.get(transition!!, "currentKeyguardState")
        return (contract.call(flow!!, "getValue") as Enum<*>).name
    }

    @Throws(Exception::class)
    private fun read(path: Path?): Properties {
        require(Files.size(path) <= 2048) { "Oversized reload record" }
        val result = Properties()
        Files.newInputStream(path).use { input ->
            result.load(input)
        }
        return result
    }

    @Throws(Exception::class)
    private fun write(name: String?, properties: Properties) {
        val temporary = files.resolve(name + ".tmp")
        Files.newOutputStream(temporary).use { output ->
            properties.store(output, "Galaxy Reload")
        }
        Os.chmod(temporary.toString(), 384)
        Files.move(
            temporary,
            files.resolve(name),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    private fun finish(showNativeLock: Boolean) {
        val owner = state.finish(showNativeLock) { main.removeCallbacksAndMessages(null) }
        if (owner != null) postRestoreNativeLock(owner)
    }

    private fun postRestoreNativeLock(owner: Any) {
        main.post {
            try {
                contract.call(owner, "showKeyguard", null as Any?)
            } catch (error: Throwable) {
                Log.w(TAG, "Could not restore the native lockscreen", error)
            }
        }
    }

    private fun stop(error: Throwable?) {
        state.stop(clearCallbacks = { main.removeCallbacksAndMessages(null) }) { restoreOwner, releaseHooks ->
            runCatching { autoDeopt.retire() }
            if (restoreOwner != null) postRestoreNativeLock(restoreOwner)
            releaseHooks()
            runCatching { Files.deleteIfExists(files.resolve(ReloadTicket.SUPPORT)) }
            runCatching { guard?.markSessionStopped() }
            Log.w(TAG, "SystemUI reload session stopped", error)
        }
    }

    private companion object {
        const val TAG = "GalaxyReload"
    }
}
