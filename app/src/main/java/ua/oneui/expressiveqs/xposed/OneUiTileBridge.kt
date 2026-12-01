package ua.oneui.expressiveqs.xposed

import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

data class LiveTileItem(
    val spec: String,
    val label: String,
    val secondaryLabel: String,
    val state: Int,
    val iconDrawable: Drawable?,
    val iconHash: Int,
    val rawTile: Any
)

/**
 * Low-overhead debounced bridge to Samsung One UI 9's SecQSTileInstanceManager & QSTileHost.
 * - Hooks ONLY QSTileImpl.handleStateChanged (not 3 redundant refresh methods).
 * - Caches icon Drawables + reflection Method lookups with iconHash diffing (zero per-refresh allocation).
 * - Coalesces rapid bursts into at most 1 UI update per 250ms.
 */
object OneUiTileBridge {

    private const val GROUP = "OneUiTileBridge"
    private const val DEBOUNCE_MS = 250L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val notifyScheduled = AtomicBoolean(false)

    private val dispatchRunnable = Runnable {
        notifyScheduled.set(false)
        listeners.forEach { runCatching { it() } }
    }

    @Volatile
    private var tileManagerRef: WeakReference<Any>? = null

    @Volatile
    private var tileHostRef: WeakReference<Any>? = null

    @Volatile
    private var globalActionsRef: WeakReference<Any>? = null

    @Volatile
    private var commandQueueRef: WeakReference<Any>? = null

    private val iconCache = ConcurrentHashMap<String, Pair<Int, Drawable>>()
    private val getDrawableMethodCache = ConcurrentHashMap<Class<*>, Method>()

    fun addListener(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyChangedDebounced() {
        if (notifyScheduled.compareAndSet(false, true)) {
            mainHandler.postDelayed(dispatchRunnable, DEBOUNCE_MS)
        }
    }

    fun install(classLoader: ClassLoader) {
        val managerClass = Api102Runtime.findClassOrNull(
            "com.android.systemui.qs.SecQSTileInstanceManager",
            classLoader
        )
        if (managerClass != null) {
            managerClass.declaredConstructors.forEach { ctor ->
                Api102Runtime.hookAfter(ctor) { thisObj, _, _ ->
                    if (thisObj != null) {
                        tileManagerRef = WeakReference(thisObj)
                        Api102Runtime.log("$GROUP: Captured SecQSTileInstanceManager")
                        notifyChangedDebounced()
                    }
                }
            }
        }

        listOf(
            "com.android.systemui.qs.QSTileHost",
            "com.android.systemui.qs.SecQSTileHost"
        ).forEach { name ->
            val hostClass = Api102Runtime.findClassOrNull(name, classLoader) ?: return@forEach
            hostClass.declaredConstructors.forEach { ctor ->
                Api102Runtime.hookAfter(ctor) { thisObj, _, _ ->
                    if (thisObj != null) {
                        tileHostRef = WeakReference(thisObj)
                        Api102Runtime.log("$GROUP: Captured ${hostClass.simpleName}")
                        notifyChangedDebounced()
                    }
                }
            }
        }

        val tileImplClass = Api102Runtime.findClassOrNull(
            "com.android.systemui.qs.tileimpl.QSTileImpl",
            classLoader
        )
        if (tileImplClass != null) {
            // Hook ONLY handleStateChanged (avoids 3x redundant dispatches per state change)
            val stateChangedMethods = tileImplClass.declaredMethods.filter { it.name == "handleStateChanged" }
            val targets = if (stateChangedMethods.isNotEmpty()) {
                stateChangedMethods
            } else {
                tileImplClass.declaredMethods.filter { it.name == "handleRefreshState" }
            }
            targets.forEach { method ->
                Api102Runtime.hookAfter(method) { _, _, _ ->
                    notifyChangedDebounced()
                }
            }
        }

        // Capture SystemUI's GlobalActionsComponent & CommandQueue for native Power Menu invocation
        Api102Runtime.findClassOrNull(
            "com.android.systemui.globalactions.GlobalActionsComponent",
            classLoader
        )?.declaredConstructors?.forEach { ctor ->
            Api102Runtime.hookAfter(ctor) { thisObj, _, _ ->
                if (thisObj != null) globalActionsRef = WeakReference(thisObj)
            }
        }
        Api102Runtime.findClassOrNull(
            "com.android.systemui.statusbar.CommandQueue",
            classLoader
        )?.declaredConstructors?.forEach { ctor ->
            Api102Runtime.hookAfter(ctor) { thisObj, _, _ ->
                if (thisObj != null) commandQueueRef = WeakReference(thisObj)
            }
        }
    }

    fun collapseShade(context: Context) {
        CrashGuard.runSafely(GROUP) {
            val sbm = runCatching { context.getSystemService("statusbar") }.getOrNull()
            if (sbm != null) {
                val ok = runCatching {
                    sbm.javaClass.getMethod("collapsePanels").invoke(sbm)
                    true
                }.getOrDefault(false)
                if (ok) return@runSafely
            }
            runCatching {
                val sm = Class.forName("android.os.ServiceManager")
                val binder = sm.getMethod("getService", String::class.java).invoke(null, "statusbar")
                val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
                val svc = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                svc?.javaClass?.getMethod("collapsePanels")?.invoke(svc)
            }
        }
    }

    fun launchActivityFromShade(context: Context, intent: Intent, requestCode: Int = 100) {
        collapseShade(context)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val launched = runCatching {
            android.app.PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            ).send()
            true
        }.getOrDefault(false)
        if (!launched) {
            runCatching { context.startActivity(intent) }
        }
    }

    fun openPowerMenu(context: Context) {
        CrashGuard.runSafely(GROUP) {
            collapseShade(context)
            // 1. Captured SystemUI GlobalActionsComponent (native One UI / AOSP Power Menu)
            globalActionsRef?.get()?.let { ga ->
                val ok = runCatching {
                    ga.javaClass.getMethod("handleShowGlobalActionsMenu").invoke(ga)
                    true
                }.getOrDefault(false)
                if (ok) return@runSafely
            }
            // 2. Captured SystemUI CommandQueue
            commandQueueRef?.get()?.let { cq ->
                val ok = runCatching {
                    cq.javaClass.getMethod("showGlobalActionsMenu").invoke(cq)
                    true
                }.getOrDefault(false)
                if (ok) return@runSafely
            }
            // 3. IWindowManager.showGlobalActions() via ServiceManager
            val wmOk = runCatching {
                val sm = Class.forName("android.os.ServiceManager")
                val binder = sm.getMethod("getService", String::class.java).invoke(null, "window")
                val stub = Class.forName("android.view.IWindowManager\$Stub")
                val wm = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                wm?.javaClass?.getMethod("showGlobalActions")?.invoke(wm)
                true
            }.getOrDefault(false)
            if (wmOk) return@runSafely

            // 4. IStatusBarService.handleSystemKey(KEYCODE_POWER) fallback
            runCatching {
                val sm = Class.forName("android.os.ServiceManager")
                val binder = sm.getMethod("getService", String::class.java).invoke(null, "statusbar")
                val stub = Class.forName("com.android.internal.statusbar.IStatusBarService\$Stub")
                val svc = stub.getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
                svc?.javaClass?.getMethod("handleSystemKey", Int::class.javaPrimitiveType)
                    ?.invoke(svc, android.view.KeyEvent.KEYCODE_POWER)
            }
        }
    }

    fun getLiveTiles(context: Context): List<LiveTileItem> {
        val rawTiles = collectRawTiles()
        if (rawTiles.isEmpty()) return emptyList()

        val result = ArrayList<LiveTileItem>(rawTiles.size)
        for (tile in rawTiles) {
            runCatching {
                val stateObj = Api102Runtime.callZeroArg(tile, "getState") ?: return@runCatching
                val spec = (Api102Runtime.getFieldValue(stateObj, "spec") as? String)
                    ?: (Api102Runtime.callZeroArg(tile, "getTileSpec") as? String)
                    ?: tile.javaClass.simpleName

                val label = (Api102Runtime.getFieldValue(stateObj, "label") as? CharSequence)
                    ?.toString()?.trim().orEmpty().ifEmpty { spec }

                val secondary = (Api102Runtime.getFieldValue(stateObj, "secondaryLabel") as? CharSequence)
                    ?.toString()?.trim().orEmpty()

                val tileState = Api102Runtime.getIntField(stateObj, "state", 1)
                val (iconHash, drawable) = resolveTileIcon(context, spec, stateObj)

                result.add(LiveTileItem(spec, label, secondary, tileState, drawable, iconHash, tile))
            }
        }

        val priorityOrder = listOf(
            "wifi", "bluetooth", "mobiledata", "dnd", "sharelive",
            "hotspot", "flashlight", "airplanemode", "rotationlock", "location"
        )
        return result.sortedWith(compareBy { item ->
            val key = item.spec.lowercase()
            val idx = priorityOrder.indexOfFirst { key.contains(it) }
            if (idx >= 0) idx else priorityOrder.size + 1
        })
    }

    private fun collectRawTiles(): List<Any> {
        tileHostRef?.get()?.let { host ->
            val tiles = runCatching { Api102Runtime.callZeroArg(host, "getTiles") as? Collection<*> }.getOrNull()
            if (!tiles.isNullOrEmpty()) return tiles.filterNotNull()
        }
        tileManagerRef?.get()?.let { mgr ->
            val map = runCatching { Api102Runtime.getFieldValue(mgr, "mTileInstances") as? Map<*, *> }.getOrNull()
            if (!map.isNullOrEmpty()) return map.values.filterNotNull()
        }
        return emptyList()
    }

    private fun resolveTileIcon(context: Context, spec: String, stateObj: Any): Pair<Int, Drawable?> {
        val iconObj = Api102Runtime.getFieldValue(stateObj, "icon")
            ?: runCatching {
                val supplier = Api102Runtime.getFieldValue(stateObj, "iconSupplier")
                if (supplier != null) Api102Runtime.callZeroArg(supplier, "get") else null
            }.getOrNull()
            ?: return Pair(0, null)

        val iconHash = System.identityHashCode(iconObj)
        val cached = iconCache[spec]
        if (cached != null && cached.first == iconHash) {
            return Pair(iconHash, cached.second)
        }

        val resolved = runCatching {
            val m = getDrawableMethodCache.getOrPut(iconObj.javaClass) {
                iconObj.javaClass.methods.first { it.name == "getDrawable" && it.parameterCount == 1 }
            }
            (m.invoke(iconObj, context) as? Drawable)?.mutate()
        }.getOrElse {
            runCatching {
                val resId = Api102Runtime.getIntField(iconObj, "mResId", 0)
                if (resId != 0) context.getDrawable(resId)?.mutate() else null
            }.getOrNull()
        }

        if (resolved != null && spec.isNotEmpty()) {
            iconCache[spec] = Pair(iconHash, resolved)
        }
        return Pair(iconHash, resolved)
    }

    fun invokeTileClick(tile: Any) {
        CrashGuard.runSafely(GROUP) {
            val methods = tile.javaClass.methods.filter { it.name == "click" }
            val zeroArg = methods.firstOrNull { it.parameterCount == 0 }
            if (zeroArg != null) {
                zeroArg.invoke(tile)
                return@runSafely
            }
            val oneArg = methods.firstOrNull { it.parameterCount == 1 }
            if (oneArg != null) {
                oneArg.invoke(tile, *arrayOfNulls<Any>(1))
                return@runSafely
            }
            val handleClick = tile.javaClass.declaredMethods.firstOrNull {
                it.name == "handleClick" && it.parameterCount <= 1
            }
            if (handleClick != null) {
                handleClick.isAccessible = true
                if (handleClick.parameterCount == 0) {
                    handleClick.invoke(tile)
                } else {
                    handleClick.invoke(tile, *arrayOfNulls<Any>(1))
                }
            }
        }
    }

    fun invokeTileSecondaryClick(tile: Any): Boolean {
        var invoked = false
        CrashGuard.runSafely(GROUP) {
            val methods = tile.javaClass.methods.filter { it.name == "secondaryClick" }
            val zeroArg = methods.firstOrNull { it.parameterCount == 0 }
            if (zeroArg != null) {
                zeroArg.invoke(tile)
                invoked = true
                return@runSafely
            }
            val oneArg = methods.firstOrNull { it.parameterCount == 1 }
            if (oneArg != null) {
                oneArg.invoke(tile, *arrayOfNulls<Any>(1))
                invoked = true
            }
        }
        return invoked
    }

    fun invokeTileLongClick(tile: Any) {
        CrashGuard.runSafely(GROUP) {
            val methods = tile.javaClass.methods.filter { it.name == "longClick" || it.name == "secondaryClick" }
            val zeroArg = methods.firstOrNull { it.parameterCount == 0 }
            if (zeroArg != null) {
                zeroArg.invoke(tile)
                return@runSafely
            }
            val oneArg = methods.firstOrNull { it.parameterCount == 1 }
            if (oneArg != null) {
                oneArg.invoke(tile, *arrayOfNulls<Any>(1))
            }
        }
    }
}
