package net.ryuya_dev.galaxyreload

import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.luckypray.dexkit.DexKitBridge

/** The same class/member contract is checked in the stock APK and again in the loaded host. */
internal object ReloadContract {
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

    fun matchesApk(module: ApplicationInfo, systemUiApk: String): Boolean {
        loadDexKit(module)
        return DexKitBridge.create(systemUiApk).use { bridge ->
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
