package net.ryuya_dev.galaxyreload

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import dev.ryuya.xposedkit.ProcessGuards
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** SystemUI プロセスへのアタッチを監視し、CrashGuard 判定後に ReloadSession を組み込むフック本体。 */
class ReloadHook : XposedModule() {
    private val bootstrapRegistered = AtomicBoolean()
    private val hostAttached = AtomicBoolean()

    override fun onPackageReady(param: PackageReadyParam) {
        if (!param.isFirstPackage) return
        if (param.packageName != SYSTEM_UI ||
            !ProcessGuards.isEligibleAppProcess(
                packageName = param.packageName,
                processName = Application.getProcessName(),
                isFirstPackage = param.isFirstPackage,
                requireMainProcess = true,
            ) ||
            Process.myUid() / 100_000 != 0 ||
            !ReloadFirmware.isCandidate(Build.VERSION.SDK_INT)
        ) {
            // 対象外の補助プロセス（:screenshot等）は即座にデタッチし、不要なDEX保持とホットリロード拒否を防ぐ。
            detach()
            return
        }
        if (!bootstrapRegistered.compareAndSet(false, true)) return

        val bootstrap = AtomicReference<HookHandle>()
        try {
            val attach = Application::class.java.getDeclaredMethod("attach", Context::class.java)
            val handle = hook(attach).setId("reload-application-attach")
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept { chain ->
                    val result = chain.proceed()
                    val host = chain.thisObject as? Application
                    if (host?.packageName == SYSTEM_UI && hostAttached.compareAndSet(false, true)) {
                        bootstrap.getAndSet(null)?.unhook()
                        installHost(host)
                    }
                    result
                }
            bootstrap.set(handle)
            if (hostAttached.get()) bootstrap.getAndSet(null)?.unhook()
        } catch (error: Exception) {
            bootstrapRegistered.set(false)
            Log.w(TAG, "SystemUI attach hook unavailable", error)
        } catch (error: LinkageError) {
            bootstrapRegistered.set(false)
            Log.w(TAG, "SystemUI attach hook unavailable", error)
        }
    }

    private fun installHost(host: Application) {
        val guard = SystemUiCrashGuard.forContext(host)
        val hostVersion = SystemUiCrashGuard.readSystemUiVersionCode(host)
        val moduleVersion = BuildConfig.VERSION_CODE
        val fingerprint = Build.FINGERPRINT

        val decision = runCatching {
            val exits = SystemUiCrashGuard.collectHistoricalExits(host)
            guard.evaluateBeforeInstall(moduleVersion, hostVersion, fingerprint, exits)
        }.getOrElse { error ->
            Log.w(TAG, "CrashGuard evaluation unavailable, continuing safely", error)
            SystemUiCrashGuard.Decision(
                allowed = true,
                blocked = false,
                crashCount = 0,
                resetEpoch = 0L,
            )
        }

        if (!decision.allowed) {
            runCatching {
                val deFiles = host.createDeviceProtectedStorageContext().filesDir.toPath()
                Files.deleteIfExists(deFiles.resolve(ReloadTicket.SUPPORT))
            }
            Log.w(
                TAG,
                "SYSTEMUI_CRASH_GUARD_BLOCKED crashes=${decision.crashCount} version=$moduleVersion",
            )
            return
        }

        try {
            // リソース参照などで別 ClassLoader によるコールバックが来る場合があるため、ホストの ClassLoader で契約を検証する。
            val contract = ReloadContract.bind(host.classLoader)
            runCatching {
                guard.markSessionStarted(
                    pid = Process.myPid(),
                    moduleVersion = moduleVersion,
                    hostVersion = hostVersion,
                    fingerprint = fingerprint,
                )
            }.onFailure { Log.w(TAG, "CrashGuard session start record skipped", it) }
            ReloadSession(this, contract, host, guard).install()
        } catch (error: Exception) {
            Log.w(TAG, "SystemUI contract unavailable", error)
        } catch (error: LinkageError) {
            Log.w(TAG, "SystemUI contract unavailable", error)
        }
    }

    private companion object {
        const val SYSTEM_UI = "com.android.systemui"
        const val TAG = "GalaxyReload"
    }
}
