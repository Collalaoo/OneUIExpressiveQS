package ua.oneui.expressiveqs.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * High-performance libxposed API 102 runtime with reflection caching (Field/Method maps)
 * and a dedicated background single-thread executor for off-UI-thread Binder IPC.
 */
object Api102Runtime {

    const val TAG = "OneUIExpressiveQS"

    private val fieldCache = ConcurrentHashMap<String, Field>()
    private val missingFields = ConcurrentHashMap.newKeySet<String>()
    private val zeroArgMethodCache = ConcurrentHashMap<String, Method>()
    private val missingMethods = ConcurrentHashMap.newKeySet<String>()

    val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OneUIExpressiveQS-BG").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY - 1
        }
    }

    @Volatile
    lateinit var xposed: XposedInterface

    fun isInitialized(): Boolean = ::xposed.isInitialized

    fun log(msg: String) {
        if (isInitialized()) xposed.log(Log.INFO, TAG, msg) else Log.i(TAG, msg)
    }

    fun error(context: String, t: Throwable) {
        if (isInitialized()) xposed.log(Log.ERROR, TAG, "ERROR in $context", t) else Log.e(TAG, "ERROR in $context", t)
    }

    fun findClassOrNull(name: String, classLoader: ClassLoader): Class<*>? {
        return runCatching { Class.forName(name, false, classLoader) }.getOrNull()
    }

    fun hookAfter(
        executable: Executable,
        onAfter: (thisObj: Any?, args: List<Any?>, result: Any?) -> Unit
    ): XposedInterface.HookHandle {
        return xposed.hook(executable)
            .setPriority(XposedInterface.PRIORITY_DEFAULT)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val result = chain.proceed()
                onAfter(chain.thisObject, chain.args, result)
                result
            }
    }

    fun getFieldValue(target: Any, fieldName: String): Any? {
        val key = "${target.javaClass.name}#$fieldName"
        if (missingFields.contains(key)) return null
        val cached = fieldCache[key]
        if (cached != null) return cached.get(target)

        var clazz: Class<*>? = target.javaClass
        while (clazz != null && clazz != Any::class.java) {
            val field: Field? = runCatching { clazz.getDeclaredField(fieldName) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                fieldCache[key] = field
                return field.get(target)
            }
            clazz = clazz.superclass
        }
        missingFields.add(key)
        return null
    }

    fun getIntField(target: Any, fieldName: String, defaultValue: Int): Int {
        return (getFieldValue(target, fieldName) as? Number)?.toInt() ?: defaultValue
    }

    fun callZeroArg(target: Any, methodName: String): Any? {
        val key = "${target.javaClass.name}#$methodName()"
        if (missingMethods.contains(key)) return null
        val cached = zeroArgMethodCache[key]
        if (cached != null) return cached.invoke(target)

        val m = target.javaClass.methods.firstOrNull { it.name == methodName && it.parameterCount == 0 }
        if (m != null) {
            zeroArgMethodCache[key] = m
            return m.invoke(target)
        }
        missingMethods.add(key)
        return null
    }
}
