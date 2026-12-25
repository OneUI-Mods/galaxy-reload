package net.ryuya_dev.galaxyreload

import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.system.Os
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.luckypray.dexkit.DexKitBridge

/** SystemUI の APK 検証と実行時リフレクションで共通のクラス・メンバー契約を検査する。 */
internal object ReloadContract {
    internal const val CACHE_SCHEMA_VERSION = 1
    private const val CACHE_FILE_NAME = "contract-cache.properties"
    private const val CACHE_FILE_MODE = 384 // 所有者のみ読み書き可能（0600）
    private val cacheMonitor = Any()
    private const val PROP_KEY = "key"
    private const val PROP_MATCHED = "matched"

    private const val MEDIATOR = "com.android.systemui.keyguard.KeyguardViewMediator"
    private const val INTERACTOR = "com.android.systemui.keyguard.domain.interactor.KeyguardInteractor"
    private const val TRANSITION = "com.android.systemui.keyguard.domain.interactor.KeyguardTransitionInteractor"
    private const val CONTROLLER = "com.android.keyguard.KeyguardViewController"
    private const val MONITOR = "com.android.keyguard.KeyguardUpdateMonitor"
    private const val SEC_MONITOR = "com.android.keyguard.KeyguardSecUpdateMonitorImpl"
    private const val SELECTED_USER = "com.android.systemui.user.domain.interactor.SelectedUserInteractor"
    private const val FLOW = "kotlinx.coroutines.flow.ReadonlyStateFlow"
    private const val LAZY = "dagger.Lazy"
    private const val BUNDLE = "android.os.Bundle"
    private const val POWER = "android.os.PowerManager"

    private data class MethodSpec(
        val owner: String,
        val name: String,
        val returns: String,
        val params: List<String> = emptyList(),
        val namePrefix: Boolean = false,
    ) {
        fun matchesName(actual: String): Boolean =
            if (namePrefix) actual == name || actual.startsWith("$name\$") else actual == name
    }
    private data class FieldSpec(val owner: String, val name: String, val type: String)

    private val methods = listOf(
        MethodSpec(MEDIATOR, "onSystemReady", "void"),
        MethodSpec(MEDIATOR, "doKeyguardLocked", "boolean", listOf(BUNDLE, "boolean", "boolean")),
        MethodSpec(MEDIATOR, "onStartedGoingToSleep", "void", listOf("int")),
        MethodSpec(MEDIATOR, "onKeyguardExitFinished", "void", listOf("java.lang.String")),
        MethodSpec(MEDIATOR, "showKeyguard", "void", listOf(BUNDLE), namePrefix = true),
        MethodSpec(CONTROLLER, "hide", "void", listOf("long", "long")),
        MethodSpec(SEC_MONITOR, "isForcedLock", "boolean"),
        MethodSpec(MONITOR, "isSimPinSecure", "boolean"),
        MethodSpec(MONITOR, "isUserInLockdown", "boolean", listOf("int")),
        MethodSpec(SELECTED_USER, "getSelectedUserId", "int"),
        MethodSpec(LAZY, "get", "java.lang.Object"),
        MethodSpec(FLOW, "getValue", "java.lang.Object"),
    )
    private val fields = listOf(
        FieldSpec(MEDIATOR, "mKeyguardViewControllerLazy", LAZY),
        FieldSpec(MEDIATOR, "mSystemReady", "boolean"),
        FieldSpec(MEDIATOR, "mKeyguardInteractor", INTERACTOR),
        FieldSpec(MEDIATOR, "mShowing", "boolean"),
        FieldSpec(MEDIATOR, "mPM", POWER),
        FieldSpec(MEDIATOR, "mSelectedUserInteractor", SELECTED_USER),
        FieldSpec(MEDIATOR, "mUpdateMonitor", MONITOR),
        FieldSpec(INTERACTOR, "keyguardTransitionInteractor", TRANSITION),
        FieldSpec(TRANSITION, "currentKeyguardState", FLOW),
    )

    /**
     * SystemUI APK の `path:length:lastModified` + `moduleVersion` + `Build.FINGERPRINT` +
     * `schemaVersion` から永続キャッシュキーを構築する。
     */
    internal fun buildApkCacheKey(
        systemUiApk: String,
        length: Long,
        lastModified: Long,
        moduleVersion: Int,
        fingerprint: String,
        schemaVersion: Int = CACHE_SCHEMA_VERSION,
    ): String = "$schemaVersion|$moduleVersion|$fingerprint|$systemUiApk:$length:$lastModified"

    /** モジュール側の読み書き可能なキャッシュファイルパスを解決する。 */
    private fun defaultCacheFile(module: ApplicationInfo): File? {
        val baseDir = module.deviceProtectedDataDir?.takeIf { it.isNotEmpty() }
            ?: return null
        return File(File(baseDir, "cache"), CACHE_FILE_NAME)
    }

    /**
     * キャッシュファイルを参照し、一致時は DexKit を起動せず結果を返す。
     * キャッシュの読み書きに失敗した場合は例外を伝播させず無キャッシュ実行へフォールバックする。
     */
    internal fun matchesApkCached(
        cacheFile: File?,
        key: String,
        ownerUid: Int? = null,
        scanner: () -> Boolean,
    ): Boolean {
        if (cacheFile == null || key.isEmpty()) return scanner()
        runCatching { readCache(cacheFile, key) }.getOrNull()?.let { return it }

        // 同一 JVM での重複ロックを防ぎ、別プロセスの解析完了後にキャッシュを再確認する。
        return synchronized(cacheMonitor) {
            // 保存やロック解放に失敗しても、解析結果と解析例外はそのまま再利用する。
            val scan by lazy(LazyThreadSafetyMode.NONE) { runCatching(scanner) }
            try {
                val parent = requireNotNull(cacheFile.absoluteFile.parentFile)
                if (parent.mkdirs() && ownerUid != null && ownerUid > 0) {
                    runCatching { Os.chown(parent.absolutePath, ownerUid, ownerUid) }
                }
                val lockFile = File(parent, cacheFile.name + ".lock")
                FileChannel.open(
                    lockFile.toPath(),
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    LinkOption.NOFOLLOW_LINKS,
                ).use { channel ->
                    channel.lock().use {
                        setCachePermissions(lockFile, ownerUid)
                        runCatching { readCache(cacheFile, key) }.getOrNull() ?: run {
                            val matched = scan.getOrThrow()
                            writeCache(cacheFile, key, matched, ownerUid)
                            matched
                        }
                    }
                }
            } catch (_: Exception) {
                scan.getOrThrow()
            }
        }
    }

    private fun readCache(cacheFile: File, expectedKey: String): Boolean? {
        if (!cacheFile.isFile || cacheFile.length() > 8192L) return null
        val props = Properties()
        FileInputStream(cacheFile).use { props.load(it) }
        if (props.getProperty(PROP_KEY) != expectedKey) return null
        return when (props.getProperty(PROP_MATCHED)) {
            "true" -> true
            "false" -> false
            else -> null
        }
    }

    private fun setCachePermissions(file: File, ownerUid: Int?) {
        if (ownerUid != null && ownerUid > 0) {
            runCatching { Os.chown(file.absolutePath, ownerUid, ownerUid) }
        }
        runCatching { Os.chmod(file.absolutePath, CACHE_FILE_MODE) }
    }

    private fun writeCache(cacheFile: File, key: String, matched: Boolean, ownerUid: Int?) {
        val props = Properties().apply {
            setProperty(PROP_KEY, key)
            setProperty(PROP_MATCHED, matched.toString())
        }
        val destination = cacheFile.toPath().toAbsolutePath()
        val temporary = Files.createTempFile(destination.parent, "${cacheFile.name}.", ".tmp")
        try {
            FileOutputStream(temporary.toFile()).use { output ->
                props.store(output, "GalaxyReload Contract Cache")
                output.flush()
                output.fd.sync()
            }
            setCachePermissions(temporary.toFile(), ownerUid)
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** SystemUI APK が必要なクラス・メソッド・フィールド契約を満たすか検証する（永続キャッシュ対応）。 */
    fun matchesApk(
        module: ApplicationInfo,
        systemUiApk: String,
        cacheFile: File? = defaultCacheFile(module),
    ): Boolean {
        val apkFile = File(systemUiApk)
        val cacheKey = if (apkFile.isFile) {
            buildApkCacheKey(
                systemUiApk = apkFile.path,
                length = apkFile.length(),
                lastModified = apkFile.lastModified(),
                moduleVersion = BuildConfig.VERSION_CODE,
                fingerprint = Build.FINGERPRINT,
                schemaVersion = CACHE_SCHEMA_VERSION,
            )
        } else {
            ""
        }
        val ownerUid = module.uid.takeIf { it > 0 }
        return matchesApkCached(cacheFile, cacheKey, ownerUid) {
            loadDexKit(module)
            DexKitBridge.create(systemUiApk).use { bridge ->
                bridge.setThreadNum(2)
                val classes = (methods.map { it.owner } + fields.map { it.owner })
                    .distinct().associateWith { bridge.getClassData(it) }
                classes[SEC_MONITOR]?.superClass?.name == MONITOR && methods.all { spec ->
                    classes[spec.owner]?.methods?.count {
                        spec.matchesName(it.name) && it.paramTypeNames == spec.params &&
                            it.returnTypeName == spec.returns && !Modifier.isStatic(it.modifiers)
                    } == 1
                } && fields.all { spec ->
                    classes[spec.owner]?.fields?.count {
                        it.name == spec.name && it.typeName == spec.type && !Modifier.isStatic(it.modifiers)
                    } == 1
                }
            }
        }
    }

    fun bind(loader: ClassLoader): Binding {
        fun type(name: String): Class<*> = when (name) {
            "boolean" -> Boolean::class.javaPrimitiveType!!
            "int" -> Int::class.javaPrimitiveType!!
            "long" -> Long::class.javaPrimitiveType!!
            else -> Class.forName(name, false, loader)
        }
        check(type(SEC_MONITOR).superclass == type(MONITOR))
        val boundMethods = methods.associate { spec ->
            val paramTypes = spec.params.map(::type)
            val method = if (spec.namePrefix) {
                type(spec.owner).declaredMethods.single { candidate ->
                    spec.matchesName(candidate.name) &&
                        candidate.parameterTypes.toList() == paramTypes &&
                        candidate.returnType.name == spec.returns &&
                        !Modifier.isStatic(candidate.modifiers)
                }
            } else {
                type(spec.owner).getDeclaredMethod(spec.name, *paramTypes.toTypedArray()).also {
                    check(it.returnType.name == spec.returns && !Modifier.isStatic(it.modifiers))
                }
            }
            method.isAccessible = true
            spec.name to method
        }
        val boundFields = fields.associate { spec ->
            val field = type(spec.owner).getDeclaredField(spec.name)
            check(field.type.name == spec.type && !Modifier.isStatic(field.modifiers))
            field.isAccessible = true
            spec.name to field
        }
        return Binding(boundMethods, boundFields)
    }

    class Binding(private val methods: Map<String, Method>, private val fields: Map<String, Field>) {
        fun method(name: String): Method = methods.getValue(name)
        fun get(receiver: Any, name: String): Any? = fields.getValue(name).get(receiver)
        fun call(receiver: Any, name: String, vararg arguments: Any?): Any? =
            method(name).invoke(receiver, *arguments)

        fun forceLockClear(monitor: Any): Boolean {
            val check = method("isForcedLock")
            if (!check.declaringClass.isInstance(monitor)) return false
            return try {
                check.invoke(monitor) == false
            } catch (_: InvocationTargetException) {
                false
            }
        }
    }

    private fun loadDexKit(module: ApplicationInfo) {
        val extracted = module.nativeLibraryDir?.let { File(it, "libdexkit.so") }
        if (extracted?.isFile == true) {
            System.load(extracted.absolutePath)
            return
        }
        val abis = if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val entry = ZipFile(module.sourceDir).use { zip ->
            abis.asSequence().map { "lib/$it/libdexkit.so" }
                .firstOrNull { zip.getEntry(it)?.method == ZipEntry.STORED }
        } ?: throw UnsatisfiedLinkError("No compatible library in Galaxy Reload")
        System.load("${module.sourceDir}!/$entry")
    }
}
