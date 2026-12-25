package net.ryuya_dev.galaxyreload

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.LocalServerSocket
import android.os.Build
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.system.Os
import android.util.Log
import java.io.IOException
import java.lang.reflect.Method
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.Properties
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.jvm.JvmStatic

/** root 専用コマンドの入口。対象プロセスとシェルコマンドは固定する。 */
class ReloadCommand {
    private lateinit var context: Context
    private var boot = 0
    private var hostUid = 0
    private var hostVersionCode = 0L
    private lateinit var hostApk: String
    private var setupCompatible: Boolean? = null

    private fun crashGuard(): SystemUiCrashGuard =
        SystemUiCrashGuard(HOST.resolve(SystemUiCrashGuard.GUARD_DIR_NAME).toFile())

    private fun readGuardStatus(): SystemUiCrashGuard.EffectiveStatus =
        crashGuard().readEffectiveStatus(
            moduleVersion = BuildConfig.VERSION_CODE,
            hostVersion = hostVersionCode,
            fingerprint = Build.FINGERPRINT,
            ownerUid = hostUid,
        )

    /** 監視記録と現在のプロセスの両方が一致するときだけサポート情報を確認する。 */
    private fun guardStatus(): String {
        val status = readGuardStatus()
        val pid = if (status.status == SystemUiCrashGuard.Status.MONITORING) systemUiPid() else 0
        return guardStatusCode(status, pid, ::hasSupport)
    }

    /** SystemUI の CrashGuard 保護状態を手動リセットし、`resetEpoch` を更新する。 */
    private fun resetGuard(minEpoch: Long = 0L): String {
        crashGuard().manualReset(
            moduleVersion = BuildConfig.VERSION_CODE,
            hostVersion = hostVersionCode,
            fingerprint = Build.FINGERPRINT,
            minEpoch = minEpoch,
            ownerUid = hostUid,
        )
        return "GUARD_RESET"
    }

    @Throws(Exception::class)
    private fun check(): String? {
        if (!ReloadCommand.firmwareSupported()) return "UNSUPPORTED"
        if (readGuardStatus().blocked) return "GUARD_BLOCKED"
        val unlocked = unlocked()
        if (unlocked != "OK") return unlocked
        val pid = systemUiPid()
        if (pid <= 0) return "NO_SYSTEMUI"
        return when {
            hasSupport(pid) -> "READY"
            canSetUp() -> "SETUP"
            else -> "CONTRACT_UNAVAILABLE"
        }
    }

    /** 端末のロック画面を維持して再読み込みし、解除状態の引き継ぎ要求は作成しない。 */
    @Throws(Exception::class)
    private fun reloadLocked(): String? {
        if (!firmwareSupported()) return "UNSUPPORTED"
        lockedReloadRejection()?.let {
            return it
        }
        FileChannel.open(
                HOST.resolve("galaxy-reload-operation.lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
            )
            .use { channel ->
                channel.tryLock().use { lock ->
                    if (lock == null) return "BUSY"
                    val pid = systemUiPid()
                    if (pid <= 0 || !isSystemUi(pid)) return "NO_SYSTEMUI"
                    if (!hasSupport(pid) && !canSetUp()) return "CONTRACT_UNAVAILABLE"
                    lockedReloadRejection()?.let {
                        return it
                    }
                    // 中断された通常の再読み込みから古い解除要求を引き継がない。
                    for (name in
                        arrayOf(
                            ReloadTicket.REQUEST,
                            ReloadTicket.RESULT,
                            ReloadTicket.CANCEL,
                        )) Files.deleteIfExists(HOST.resolve(name))
                    if (!isSystemUi(pid)) return "STATE_CHANGED"
                    Process.sendSignal(pid, 15)
                    val deadline = SystemClock.elapsedRealtime() + 20000
                    var candidate = pid
                    var stableSince = 0L
                    while (SystemClock.elapsedRealtime() < deadline) {
                        // 同じ PID の生存と所有者は /proc で検証し、見失ったときだけ再検索する。
                        val current = if (isSystemUi(candidate)) candidate else systemUiPid()
                        val now = SystemClock.elapsedRealtime()
                        if (current > 0 && current != pid && current == candidate) {
                            if (now - stableSince >= 3000 && lockedReloadRejection() == null)
                                return "RELOADED_LOCKED"
                        } else {
                            candidate = current
                            stableSince = now
                        }
                        SystemClock.sleep(100)
                    }
                    return "LOCKED_RELOAD_TIMEOUT"
                }
            }
    }

    private fun lockedReloadRejection(): String? {
        val user =
            (invokeStatic(Class.forName("android.app.ActivityManager"), "getCurrentUser") as Number)
                .toInt()
        val credentialReady =
            boot >= 0 && context.getSystemService(UserManager::class.java).isUserUnlocked()
        val interactive = context.getSystemService(PowerManager::class.java).isInteractive()
        val window = service("window", "android.view.IWindowManager\$Stub")
        val trust = service("trust", "android.app.trust.ITrustManager\$Stub")
        val locked =
            java.lang.Boolean.TRUE == invoke(window, "isKeyguardLocked") &&
                java.lang.Boolean.TRUE == invoke(trust, "isDeviceLocked", 0, 0)
        return LockedReloadPolicy.rejection(user, credentialReady, interactive, locked)
    }

    @Throws(Exception::class)
    private fun reload(): String? {
        val readiness = check()
        if (readiness != "READY" && readiness != "SETUP") return readiness
        FileChannel.open(
                ReloadCommand.HOST.resolve("galaxy-reload-operation.lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
            )
            .use { channel ->
                channel.tryLock().use { lock ->
                    if (lock == null) return "BUSY"
                    val pid = systemUiPid()
                    if (pid <= 0 || !isSystemUi(pid)) return "NO_SYSTEMUI"
                    val preflight = unlocked()
                    if (preflight != "OK") return preflight
                    if (!hasSupport(pid) && !canSetUp()) return "CONTRACT_UNAVAILABLE"
                    val ticket =
                        ReloadTicket(
                            boot,
                            0,
                            SystemClock.uptimeMillis(),
                            UUID.randomUUID().toString(),
                        )
                    val authorized = AtomicBoolean(true)
                    LocalServerSocket("galaxy-reload-" + ticket.nonce).use { broker ->
                        val receiver =
                            Thread(
                                Runnable { authorize(broker, ticket, pid, authorized) },
                                "reload-handover",
                            )
                        receiver.setDaemon(true)
                        receiver.start()
                        try {
                            Files.deleteIfExists(ReloadCommand.HOST.resolve(ReloadTicket.CANCEL))
                            Files.deleteIfExists(ReloadCommand.HOST.resolve(ReloadTicket.RESULT))
                            write(ReloadTicket.REQUEST, ticket.properties())
                            // 終了シグナルの送信直前に、要求時と同じプロセスと画面状態であることを再確認する。
                            if (
                                unlocked() != "OK" || !isSystemUi(pid) ||
                                    (!hasSupport(pid) && !canSetUp())
                            ) {
                                Files.deleteIfExists(
                                    ReloadCommand.HOST.resolve(ReloadTicket.REQUEST),
                                )
                                return "STATE_CHANGED"
                            }
                            Process.sendSignal(pid, 15)
                            val deadline = SystemClock.uptimeMillis() + 10_000L
                            val completion = CompletionReader(HOST.resolve(ReloadTicket.RESULT), ticket.nonce)
                            while (SystemClock.uptimeMillis() < deadline) {
                                if (
                                    (context
                                        .getSystemService<PowerManager?>(PowerManager::class.java)
                                        ?.isInteractive() != true)
                                ) {
                                    authorized.set(false)
                                    write(ReloadTicket.CANCEL, ticket.properties())
                                    Files.deleteIfExists(
                                        ReloadCommand.HOST.resolve(ReloadTicket.REQUEST),
                                    )
                                    return "SCREEN_OFF"
                                }
                                val resumedPid = completion.resumedPid()
                                if (resumedPid > 0 && resumedPid != pid && isSystemUi(resumedPid) && unlocked() == "OK") {
                                    return "RELOADED"
                                }
                                SystemClock.sleep(50)
                            }
                            authorized.set(false)
                            write(ReloadTicket.CANCEL, ticket.properties())
                            Files.deleteIfExists(HOST.resolve(ReloadTicket.REQUEST))
                            val currentPid = try {
                                systemUiPid()
                            } catch (_: IOException) {
                                0
                            }
                            return timeoutResult(pid, currentPid)
                        } finally {
                            authorized.set(false)
                        }
                    }
                }
            }
    }

    /** 旧版の中間結果を見つけても、原子的な置換まで同じファイルを再解析しない。 */
    internal class CompletionReader(private val path: Path, private val nonce: String?) {
        private var lastFile: Any? = null
        private var completedPid = 0

        fun resumedPid(): Int {
            if (completedPid > 0 || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return completedPid
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val identity = attributes.fileKey() ?: attributes.lastModifiedTime()
            if (lastFile == identity) return 0
            lastFile = identity
            val result = read(path)
            if (nonce != null && nonce == result.getProperty("nonce") && result.getProperty("phase") == "resumed") {
                completedPid = result.getProperty("pid")?.toIntOrNull()?.takeIf { it > 0 } ?: 0
            }
            return completedPid
        }
    }

    private fun authorize(
        server: LocalServerSocket,
        ticket: ReloadTicket,
        oldPid: Int,
        authorized: AtomicBoolean,
    ) {
        while (authorized.get()) {
            try {
                server.accept().use { socket ->
                    socket.setSoTimeout(1000)
                    val peer = socket.getPeerCredentials()
                    if (
                        peer.getUid() != hostUid ||
                            peer.getPid() == oldPid ||
                            !isSystemUi(peer.getPid())
                    )
                        continue
                    val request =
                        String(
                            socket.getInputStream().readNBytes(37),
                            StandardCharsets.US_ASCII,
                        )
                    if (
                        (request != ticket.nonce + "\n") ||
                            !authorized.get() ||
                            (context
                                .getSystemService<PowerManager?>(PowerManager::class.java)
                                ?.isInteractive() != true)
                    )
                        continue
                    socket.getOutputStream().write("ALLOW\n".toByteArray(StandardCharsets.US_ASCII))
                    return
                }
            } catch (stopped: IOException) {
                return
            }
        }
    }

    @Throws(Exception::class)
    private fun unlocked(): String? {
        val user =
            (ReloadCommand.invokeStatic(
                    Class.forName("android.app.ActivityManager"),
                    "getCurrentUser",
                ) as Number)
                .toInt()
        if (user != 0) return "UNSUPPORTED_USER"
        if (
            boot < 0 ||
                (context
                    .getSystemService<UserManager?>(UserManager::class.java)
                    ?.isUserUnlocked() != true)
        )
            return "LOCKED"
        if (
            (context.getSystemService<PowerManager?>(PowerManager::class.java)?.isInteractive() !=
                true)
        )
            return "SCREEN_OFF"
        val window = ReloadCommand.service("window", "android.view.IWindowManager\$Stub")
        val trust = ReloadCommand.service("trust", "android.app.trust.ITrustManager\$Stub")
        return if (
            java.lang.Boolean.TRUE == ReloadCommand.invoke(window, "isKeyguardLocked") ||
                java.lang.Boolean.TRUE == ReloadCommand.invoke(trust, "isDeviceLocked", 0, 0)
        )
            "LOCKED"
        else "OK"
    }

    private fun canSetUp(): Boolean {
        setupCompatible?.let { return it }
        val compatible = runCatching {
            val module = context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0)
            ReloadContract.matchesApk(module, hostApk)
        }.onFailure { Log.w("GalaxyReload", "Could not verify the SystemUI APK", it) }
            .getOrDefault(false)
        setupCompatible = compatible
        return compatible
    }

    private fun hasSupport(pid: Int): Boolean = matchesSupport(
        read(HOST.resolve(ReloadTicket.SUPPORT)), pid, boot, Build.VERSION.SDK_INT, BuildConfig.VERSION_CODE,
    )

    @Throws(Exception::class)
    private fun systemUiPid(): Int {
        val process = ProcessBuilder("/system/bin/pidof", "com.android.systemui").start()
        try {
            if (!process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0) return 0
            val text =
                String(
                        process.getInputStream().readNBytes(128),
                        StandardCharsets.US_ASCII,
                    )
                    .trim { it <= ' ' }
            if (!PID_PATTERN.matches(text)) return 0
            val pid = text.toInt()
            return if (isSystemUi(pid)) pid else 0
        } finally {
            process.destroyForcibly()
        }
    }

    private fun isSystemUi(pid: Int): Boolean {
        if (pid <= 0) return false
        try {
            Files.newInputStream(Path.of("/proc", pid.toString(), "cmdline")).use { input ->
                val text = input.readNBytes(128)
                var end = 0
                while (end < text.size && text[end].toInt() != 0) end++
                if ("com.android.systemui" != String(text, 0, end, StandardCharsets.UTF_8))
                    return false
                return Files.newBufferedReader(Path.of("/proc", pid.toString(), "status")).useLines { lines ->
                    val uidLine = lines.firstOrNull { it.startsWith("Uid:") } ?: return@useLines false
                    matchesUid(uidLine, hostUid)
                }
            }
        } catch (missing: IOException) {
            return false
        }
    }

    @Throws(Exception::class)
    private fun write(name: String?, properties: Properties) {
        val temporary = ReloadCommand.HOST.resolve(name + ".root-tmp")
        Files.newOutputStream(temporary).use { output ->
            properties.store(output, "Galaxy Reload")
        }
        Os.chown(temporary.toString(), hostUid, hostUid)
        Os.chmod(temporary.toString(), 384)
        Files.move(
            temporary,
            ReloadCommand.HOST.resolve(name),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    companion object {
        private val PID_PATTERN = Regex("[1-9][0-9]{0,8}")
        private val UID_PATTERN = Regex("""Uid:\s+([0-9]+)\s+\1\s+\1\s+\1\s*""")

        internal fun matchesUid(line: String, uid: Int): Boolean =
            UID_PATTERN.matchEntire(line)?.groupValues?.get(1)?.toIntOrNull() == uid

        /** PID の検索はプロセス名と UID を照合し、特定できない場合は 0 を返す。 */
        internal fun timeoutResult(previousPid: Int, currentPid: Int): String =
            if (currentPid > 0 && currentPid != previousPid) "UNLOCK_NEEDED" else "RELOAD_TIMEOUT"

        internal fun matchesSupport(
            support: Properties,
            pid: Int,
            boot: Int,
            sdk: Int,
            moduleVersion: Int,
        ): Boolean = boot >= 0 && pid > 0 &&
            ReloadTicket.PROTOCOL.toString() == support.getProperty("protocol") &&
            boot.toString() == support.getProperty("boot") &&
            pid.toString() == support.getProperty("pid") &&
            sdk.toString() == support.getProperty("sdk") &&
            moduleVersion.toString() == support.getProperty("moduleVersion")

        internal fun guardStatusCode(
            status: SystemUiCrashGuard.EffectiveStatus,
            currentPid: Int,
            hasSupport: (Int) -> Boolean,
        ): String = when (status.status) {
            SystemUiCrashGuard.Status.MISSING -> "GUARD_MISSING"
            SystemUiCrashGuard.Status.UNINITIALIZED -> "GUARD_UNINITIALIZED"
            SystemUiCrashGuard.Status.STOPPED -> "GUARD_STOPPED"
            SystemUiCrashGuard.Status.BLOCKED -> "GUARD_BLOCKED"
            SystemUiCrashGuard.Status.MONITORING ->
                if (currentPid > 0 && status.sessionPid == currentPid && hasSupport(currentPid)) "GUARD_OK"
                else "GUARD_UNCONFIRMED"
        }

        private val HOST = Path.of("/data/user_de/0/com.android.systemui/files")
        private val CLI = Path.of("/data/local/tmp/galaxy-reload")
        private val WRAPPER =
            """
            #!/system/bin/sh
            # Galaxy Reload CLI protocol 1（既存コマンドの識別用）
            app_apk=${'$'}(pm path net.ryuya_dev.galaxyreload | sed -n 's/^package://p' | head -n 1)
            [ -n "${'$'}app_apk" ] || { echo APP_NOT_INSTALLED; exit 2; }
            export CLASSPATH="${'$'}app_apk"
            exec /system/bin/app_process / net.ryuya_dev.galaxyreload.ReloadCommand "${'$'}@"

            """
                .trimIndent()

        @JvmStatic
        fun main(args: Array<String>) {
            var status: String?
            try {
                if (Process.myUid() != 0) status = "ROOT_REQUIRED"
                else {
                    if (Looper.myLooper() == null) Looper.prepareMainLooper()
                    val tool = ReloadCommand()
                    val thread =
                        ReloadCommand.invokeStatic(
                            Class.forName("android.app.ActivityThread"),
                            "systemMain",
                        )
                    tool.context =
                        ReloadCommand.invoke(requireNotNull(thread), "getSystemContext") as Context
                    tool.boot = ReloadCommand.readBootCount()
                    val host =
                        tool.context
                            .getPackageManager()
                            .getApplicationInfo("com.android.systemui", 0)
                    if (
                        (host.flags and ApplicationInfo.FLAG_SYSTEM) == 0 ||
                            host.uid < 1000 ||
                            host.uid >= 100000
                    )
                        throw SecurityException("Unexpected host")
                    tool.hostUid = host.uid
                    tool.hostApk = host.sourceDir
                    tool.hostVersionCode = SystemUiCrashGuard.readSystemUiVersionCode(tool.context)
                    val command = when {
                        args.isEmpty() -> "help"
                        args.size == 1 -> args[0]
                        args.size == 2 && args[0] == "reset-guard" -> "reset-guard"
                        else -> "invalid"
                    }
                    val requestedEpoch = if (args.size == 2) args[1].toLongOrNull() ?: 0L else 0L
                    status =
                        when (command) {
                            "check" -> tool.check()
                            "reload" -> tool.reload()
                            "reload-locked" -> tool.reloadLocked()
                            "guard-status" -> tool.guardStatus()
                            "reset-guard" -> tool.resetGuard(requestedEpoch)
                            "install-cli" -> ReloadCommand.installCli()
                            "help" ->
                                "USAGE: galaxy-reload check | reload | reload-locked | guard-status | reset-guard | install-cli"
                            else -> "UNKNOWN_COMMAND"
                        }
                }
            } catch (failure: Exception) {
                Log.e("GalaxyReload", "Command failed", failure)
                status = "FAILED"
            }
            println(status)
            System.out.flush()
            System.exit(
                if (
                    java.util.Set.of<String?>(
                            "READY",
                            "SETUP",
                            "RELOADED",
                            "RELOADED_LOCKED",
                            "INSTALLED",
                            "GUARD_OK",
                            "GUARD_RESET",
                        )
                        .contains(status) || status!!.startsWith("USAGE:")
                )
                    0
                else 2,
            )
        }

        private fun firmwareSupported(): Boolean =
            ReloadFirmware.isCandidate(Build.VERSION.SDK_INT)

        @Throws(Exception::class)
        private fun readBootCount(): Int {
            val command =
                ProcessBuilder("/system/bin/settings", "get", "global", "boot_count").start()
            try {
                if (!command.waitFor(3, TimeUnit.SECONDS) || command.exitValue() != 0) return -1
                val text =
                    String(
                            command.getInputStream().readNBytes(64),
                            StandardCharsets.US_ASCII,
                        )
                        .trim { it <= ' ' }
                return if (text.matches("[0-9]{1,9}".toRegex())) text.toInt() else -1
            } finally {
                command.destroyForcibly()
            }
        }

        @Throws(Exception::class)
        private fun read(path: Path?): Properties {
            val result = Properties()
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return result
            if (Files.size(path) > 2048) throw IOException("Oversized reload record")
            Files.newInputStream(path).use { input ->
                result.load(input)
            }
            return result
        }

        @Throws(Exception::class)
        private fun installCli(): String? {
            if (
                Files.exists(
                    ReloadCommand.CLI,
                    LinkOption.NOFOLLOW_LINKS,
                )
            ) {
                if (
                    Files.isSymbolicLink(ReloadCommand.CLI) ||
                        Files.size(ReloadCommand.CLI) > 4096 ||
                        !String(
                                Files.readAllBytes(ReloadCommand.CLI),
                                StandardCharsets.UTF_8,
                            )
                            .contains("# Galaxy Reload CLI protocol 1")
                )
                    return "CLI_CONFLICT"
            }
            val temporary = ReloadCommand.CLI.resolveSibling(".galaxy-reload-" + UUID.randomUUID())
            Files.write(
                temporary,
                ReloadCommand.WRAPPER.toByteArray(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW,
            )
            Os.chmod(temporary.toString(), 493)
            Files.move(
                temporary,
                ReloadCommand.CLI,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            return "INSTALLED"
        }

        @Throws(Exception::class)
        private fun service(name: String, stub: String?): Any {
            val binder =
                ReloadCommand.invokeStatic(
                    Class.forName("android.os.ServiceManager"),
                    "getService",
                    name,
                )
            if (binder == null) throw IOException("Service unavailable")
            return requireNotNull(
                ReloadCommand.invokeStatic(
                    Class.forName(stub),
                    "asInterface",
                    binder,
                ),
            )
        }

        @Throws(Exception::class)
        private fun invokeStatic(
            type: Class<*>?,
            name: String?,
            vararg args: Any?,
        ): Any? {
            return ReloadCommand.method(type, name, args.size).invoke(null, *args)
        }

        @Throws(Exception::class)
        private fun invoke(
            target: Any,
            name: String?,
            vararg args: Any?,
        ): Any? {
            return ReloadCommand.method(target.javaClass, name, args.size).invoke(target, *args)
        }

        @Throws(NoSuchMethodException::class)
        private fun method(
            type: Class<*>?,
            name: String?,
            count: Int,
        ): Method {
            var current = type
            while (current != null) {
                for (method in current.getDeclaredMethods()) if (
                    method.getName() == name && method.getParameterCount() == count
                ) {
                    method.setAccessible(true)
                    return method
                }
                current = current.getSuperclass()
            }
            throw NoSuchMethodException(name)
        }
    }
}
