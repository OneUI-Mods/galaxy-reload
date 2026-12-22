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
import android.os.UserManager
import android.provider.Settings.Global
import android.system.Os
import android.system.OsConstants
import android.util.Log
import dev.ryuya.xposedkit.AutoDeoptSession
import dev.ryuya.xposedkit.FileDeoptCacheStore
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

/** この SystemUI プロセスにおけるロック解除引き継ぎセッションを管理する。 */
internal class ReloadSession(
    private val module: ReloadHook,
    private val contract: ReloadContract.Binding,
    private val context: Context,
    private val guard: SystemUiCrashGuard? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private val hooks = mutableListOf<HookHandle>()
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
    private var mediator: Any? = null
    private var ticket: ReloadTicket? = null
    @Volatile private var active = false
    private var deadline = 0L

    fun install() {
        try {
            val declaringClasses = mutableSetOf<Class<*>>()
            fun hook(name: String, interceptor: io.github.libxposed.api.XposedInterface.Hooker) {
                val target = contract.method(name)
                hooks += module.hook(target).setId("reload-$name")
                    .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(interceptor)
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
                if (active) main.post(::resumeWhenReady)
                result
            }
            hook("doKeyguardLocked") { chain ->
                if (active && chain.thisObject === mediator) {
                    try {
                        if (chain.args[0] == null && eligible()) return@hook false
                        finish(true)
                    } catch (error: Throwable) {
                        stop(error)
                    }
                }
                chain.proceed()
            }
            hook("onStartedGoingToSleep") { chain ->
                if (active) finish(true)
                chain.proceed()
            }
            runCatching { autoDeopt.deoptimizeClassesSync(*declaringClasses.toTypedArray()) }
            runCatching { autoDeopt.scheduleCallGraph(context) }

            val support = Properties().apply {
                setProperty("protocol", ReloadTicket.PROTOCOL.toString())
                setProperty("pid", Process.myPid().toString())
                setProperty("boot", boot.toString())
                setProperty("sdk", Build.VERSION.SDK_INT.toString())
                setProperty("moduleVersion", BuildConfig.VERSION_CODE.toString())
            }
            write(ReloadTicket.SUPPORT, support)
            Log.i(TAG, "SYSTEMUI_RELOAD_READY version=${BuildConfig.VERSION_CODE} pid=${Process.myPid()}")
        } catch (error: Throwable) {
            stop(error)
        }
    }

    @Throws(Exception::class)
    private fun consume(owner: Any?) {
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
            // Consume before using it, including rejected, expired, and interrupted requests.
            Files.deleteIfExists(request)
        }
        val candidate = ReloadTicket.parse(properties)
        val user =
            (contract.call(
                    contract.get(owner!!, "mSelectedUserInteractor")!!,
                    "getSelectedUserId",
                ) as Number)
                .toInt()
        val power = contract.get(owner, "mPM") as PowerManager
        if (
            candidate == null ||
                !candidate.accepts(
                    boot,
                    user,
                    SystemClock.uptimeMillis(),
                    power.isInteractive,
                    (context.getSystemService<UserManager?>(UserManager::class.java)
                        ?.isUserUnlocked() == true),
                )
        )
            return
        // The helper must still be alive and watching the screen through the restart gap.
        // A stale file alone can never authorize a later, unrelated SystemUI start.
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
        mediator = owner
        ticket = candidate
        deadline = SystemClock.uptimeMillis() + 5000
        active = true
        if (!eligible()) {
            finish(true)
            return
        }
        val result = candidate.properties()
        result.setProperty("phase", "accepted")
        result.setProperty("pid", Process.myPid().toString())
        write(ReloadTicket.RESULT, result)
    }

    @Throws(Exception::class)
    private fun eligible(): Boolean {
        if (
            !active ||
                mediator == null ||
                SystemClock.uptimeMillis() > deadline
        )
            return false
        if (
            !(contract.get(mediator!!, "mPM") as PowerManager)
                .isInteractive()
        )
            return false
        val user =
            (contract.call(
                    contract.get(mediator!!, "mSelectedUserInteractor")!!,
                    "getSelectedUserId",
                ) as Number)
                .toInt()
        if (user != ticket!!.user) return false
        val monitor = contract.get(mediator!!, "mUpdateMonitor") ?: return false
        if (
            JavaBoolean.TRUE == contract.call(monitor, "isUserInLockdown", user) ||
                !contract.forceLockClear(monitor) ||
                JavaBoolean.TRUE == contract.call(monitor, "isSimPinSecure")
        )
            return false
        val cancel = files.resolve(ReloadTicket.CANCEL)
        return !Files.exists(cancel) ||
            !ticket!!.nonce.equals(read(cancel).getProperty("nonce"))
    }

    private fun observeCompletion() {
        if (!active) return
        try {
            if (!eligible()) {
                finish(true)
                return
            }
            if (
                !(contract.get(mediator!!, "mShowing") == true) &&
                    "GONE" == keyguardState()
            ) {
                val result = ticket!!.properties()
                result.setProperty("phase", "resumed")
                result.setProperty("pid", Process.myPid().toString())
                write(ReloadTicket.RESULT, result)
                // No persistent exemption: subsequent lock requests use the unmodified native
                // logic.
                finish(false)
            } else
                main.postDelayed(
                    Runnable { observeCompletion() },
                    100,
                )
        } catch (error: Throwable) {
            stop(error)
        }
    }

    private fun resumeWhenReady() {
        if (!active) return
        try {
            if (!eligible()) {
                finish(true)
                return
            }
            // onSystemReady only queues work. Wait for the native startup transition before
            // dismissing;
            // an earlier exit can be overwritten by LOCKSCREEN and leave the status bar hidden.
            if (
                !(contract.get(mediator!!, "mSystemReady") == true) ||
                    "LOCKSCREEN" != keyguardState()
            ) {
                main.postDelayed(
                    Runnable { resumeWhenReady() },
                    50,
                )
                return
            }
            val controller =
                contract.call(
                    contract.get(
                        mediator!!,
                        "mKeyguardViewControllerLazy",
                    )!!,
                    "get",
                )
            contract.call(controller!!, "hide", SystemClock.uptimeMillis(), 0L)
            contract.call(
                mediator!!,
                "onKeyguardExitFinished",
                "Galaxy Reload resume",
            )
            main.postDelayed(
                Runnable { observeCompletion() },
                100,
            )
        } catch (error: Throwable) {
            stop(error)
        }
    }

    @Throws(Exception::class)
    private fun keyguardState(): String? {
        val interactor = contract.get(mediator!!, "mKeyguardInteractor")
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
        if (!active) return
        active = false
        main.removeCallbacksAndMessages(null)
        val owner = mediator
        if (showNativeLock && owner != null)
            main.post(
                Runnable {
                    try {
                        contract.call(owner, "showKeyguard", null as Any?)
                    } catch (error: Throwable) {
                        Log.w(TAG, "Could not restore the native lockscreen", error)
                    }
                },
            )
    }

    private fun stop(error: Throwable?) {
        runCatching { autoDeopt.retire() }
        finish(true)
        for (hook in hooks) try {
            hook.unhook()
        } catch (ignored: Throwable) {}
        hooks.clear()
        runCatching { Files.deleteIfExists(files.resolve(ReloadTicket.SUPPORT)) }
        runCatching { guard?.markSessionStopped() }
        Log.w(TAG, "SystemUI reload session stopped", error)
    }

    private companion object {
        const val TAG = "GalaxyReload"
    }
}
