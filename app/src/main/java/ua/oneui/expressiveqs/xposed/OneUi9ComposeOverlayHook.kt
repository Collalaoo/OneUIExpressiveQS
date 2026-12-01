package ua.oneui.expressiveqs.xposed

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import ua.oneui.expressiveqs.config.ExpressiveConfig
import ua.oneui.expressiveqs.design.M3DynamicPalette
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Surgical Zero-Deopt Scope & Replacement Hook (v4.0):
 * - NEVER hooks methods on android.view.View (eliminates ART View deoptimization across SystemUI).
 * - Hooks ONLY SecPanelBackground constructors and ComposeView constructors, attaching standard
 *   Android View.OnLayoutChangeListener directly to candidate instances.
 * - Replaces Quick Panel ComposeView via View.INVISIBLE (stops Compose GPU draw & touch dispatch
 *   completely instead of merely alpha = 0f) and unhooks constructor hooks once mounted.
 */
object OneUi9ComposeOverlayHook {

    private const val GROUP = "OneUi9ComposeOverlayHook"
    private const val OVERLAY_TAG = "oneui_expressive_qs_overlay_v40"

    @Volatile
    private var composeViewRef: WeakReference<View>? = null

    @Volatile
    private var panelBgRef: WeakReference<View>? = null

    private val bgHandles = CopyOnWriteArrayList<XposedInterface.HookHandle>()
    private val composeHandles = CopyOnWriteArrayList<XposedInterface.HookHandle>()

    @Volatile
    private var cachedClassLoader: ClassLoader? = null

    @Volatile
    private var isHotReloading: Boolean = false

    fun install(classLoader: ClassLoader) {
        cachedClassLoader = classLoader
        isHotReloading = false
        hookPanelBackground(classLoader)
        hookQuickPanelComposeView(classLoader)

        OneUiTileBridge.addListener {
            composeViewRef?.get()?.let { v ->
                v.post { syncOverlayState(v, forceBrightness = false) }
            }
        }

        ExpressiveConfig.onConfigChanged = {
            panelBgRef?.get()?.let { bg -> bg.post { applyPanelScrim(bg) } }
            composeViewRef?.get()?.let { v -> v.post { syncOverlayState(v, forceBrightness = true) } }
        }
    }

    private fun hookPanelBackground(classLoader: ClassLoader) {
        val bgClass = Api102Runtime.findClassOrNull(
            "com.android.systemui.statusbar.phone.SecPanelBackground",
            classLoader
        ) ?: return

        bgClass.declaredConstructors.forEach { ctor ->
            Api102Runtime.hookAfter(ctor) { thisObj, _, _ ->
                val v = thisObj as? View ?: return@hookAfter
                panelBgRef = WeakReference(v)
                v.post { applyPanelScrim(v) }
                v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view: View) {
                        applyPanelScrim(view)
                    }
                    override fun onViewDetachedFromWindow(view: View) {}
                })
                unhookList(bgHandles)
                Api102Runtime.log("$GROUP: Captured SecPanelBackground via constructor (zero View hooks)")
            }?.let { bgHandles.add(it) }
        }
    }

    private fun applyPanelScrim(view: View) {
        CrashGuard.runSafely(GROUP) {
            val config = ExpressiveConfig.current()
            if (!config.enabled) return@runSafely
            val palette = M3DynamicPalette.resolve(view.context, config.themeMode)
            val scrim = M3DynamicPalette.withAlpha(palette.shadeScrimBase, config.backdropAlpha)
            val bg = (view.background as? GradientDrawable) ?: GradientDrawable().also {
                it.shape = GradientDrawable.RECTANGLE
                view.background = it
            }
            bg.setColor(scrim)
        }
    }

    private fun hookQuickPanelComposeView(classLoader: ClassLoader) {
        val composeViewClass = Api102Runtime.findClassOrNull(
            "androidx.compose.ui.platform.ComposeView",
            classLoader
        ) ?: return

        composeViewClass.declaredConstructors.forEach { ctor ->
            Api102Runtime.hookAfter(ctor) { thisObj, _, _ ->
                val v = thisObj as? View ?: return@hookAfter
                attachQuickPanelDetector(v)
            }?.let { composeHandles.add(it) }
        }
    }

    private fun attachQuickPanelDetector(composeView: View) {
        val detector = object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View,
                left: Int,
                top: Int,
                right: Int,
                bottom: Int,
                oldLeft: Int,
                oldTop: Int,
                oldRight: Int,
                oldBottom: Int
            ) {
                val w = right - left
                val h = bottom - top
                val dm = v.resources.displayMetrics
                if (w >= (dm.widthPixels * 0.85f) && h >= (dm.heightPixels * 0.55f)) {
                    v.removeOnLayoutChangeListener(this)
                    mountOnceIfQuickPanel(v)
                }
            }
        }
        composeView.addOnLayoutChangeListener(detector)
    }

    private fun mountOnceIfQuickPanel(composeView: View) {
        CrashGuard.runSafely(GROUP) {
            composeViewRef = WeakReference(composeView)
            val parent = composeView.parent as? ViewGroup ?: return@runSafely
            if (parent.findViewWithTag<ExpressiveQsOverlayView>(OVERLAY_TAG) == null) {
                val overlay = ExpressiveQsOverlayView(composeView.context).apply {
                    tag = OVERLAY_TAG
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    onDetachedCallback = {
                        if (!isHotReloading) {
                            rearmHooks()
                        }
                    }
                }
                parent.addView(overlay)

                // Keep stock ComposeView suppressed if One UI 9 tries to re-show it on layout
                composeView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    val cfg = ExpressiveConfig.current()
                    if (cfg.enabled && cfg.replaceComposePanel && overlay.visibility == View.VISIBLE) {
                        if (v.visibility == View.VISIBLE) v.visibility = View.INVISIBLE
                        if (v.alpha != 0f) v.alpha = 0f
                    }
                }
                Api102Runtime.log("$GROUP: Mounted overlay (${composeView.width}x${composeView.height}) & unhooked ComposeView ctors")
            }

            // Unhook constructor hooks once Quick Panel is captured — zero steady-state Xposed overhead!
            unhookList(composeHandles)
            syncOverlayState(composeView, forceBrightness = true)
        }
    }

    private fun syncOverlayState(composeView: View, forceBrightness: Boolean) {
        CrashGuard.runSafely(GROUP) {
            val parent = composeView.parent as? ViewGroup ?: return@runSafely
            val overlay = parent.findViewWithTag<ExpressiveQsOverlayView>(OVERLAY_TAG) ?: return@runSafely
            val config = ExpressiveConfig.current()

            if (!config.enabled || !config.replaceComposePanel) {
                if (composeView.visibility != View.VISIBLE) composeView.visibility = View.VISIBLE
                if (composeView.alpha != 1f) composeView.alpha = 1f
                if (overlay.visibility != View.GONE) overlay.visibility = View.GONE
                return@runSafely
            }

            val hasTiles = overlay.refreshPanel(forceBrightness = forceBrightness)
            if (hasTiles) {
                // View.INVISIBLE skips Compose draw & touch dispatch completely while preserving parent bounds
                if (composeView.visibility != View.INVISIBLE) composeView.visibility = View.INVISIBLE
                if (composeView.alpha != 0f) composeView.alpha = 0f
                if (overlay.visibility != View.VISIBLE) overlay.visibility = View.VISIBLE
            } else {
                if (composeView.visibility != View.VISIBLE) composeView.visibility = View.VISIBLE
                if (composeView.alpha != 1f) composeView.alpha = 1f
                if (overlay.visibility != View.GONE) overlay.visibility = View.GONE
            }
        }
    }

    private fun unhookList(handles: CopyOnWriteArrayList<XposedInterface.HookHandle>) {
        handles.forEach { runCatching { it.unhook() } }
        handles.clear()
    }

    private fun rearmHooks() {
        val cl = cachedClassLoader ?: return
        if (bgHandles.isEmpty()) hookPanelBackground(cl)
        if (composeHandles.isEmpty()) hookQuickPanelComposeView(cl)
    }

    fun detachAndCleanup() {
        isHotReloading = true
        unhookList(bgHandles)
        unhookList(composeHandles)
        composeViewRef?.get()?.let { v ->
            v.post {
                v.visibility = View.VISIBLE
                v.alpha = 1f
                val parent = v.parent as? ViewGroup
                parent?.findViewWithTag<View>(OVERLAY_TAG)?.let { parent.removeView(it) }
            }
        }
    }
}
