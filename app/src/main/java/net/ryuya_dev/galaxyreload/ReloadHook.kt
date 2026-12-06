package net.ryuya_dev.galaxyreload

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import io.github.libxposed.api.XposedInterface.ExceptionMode
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ReloadHook : XposedModule() {
    private val bootstrapRegistered = AtomicBoolean()
    private val hostAttached = AtomicBoolean()

    override fun onPackageReady(param: PackageReadyParam) {
        if (!param.isFirstPackage) return
        if (param.packageName != SYSTEM_UI ||
            Application.getProcessName() != SYSTEM_UI || Process.myUid() / 100_000 != 0 ||
            !ReloadFirmware.isCandidate(Build.VERSION.SDK_INT, Build.MANUFACTURER)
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
        try {
            // Resource lookups can deliver another package-ready callback with a different loader.
            val contract = ReloadContract.bind(host.classLoader)
            ReloadSession(this, contract, host).install()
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
