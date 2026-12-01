package ua.oneui.expressiveqs.design

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import ua.oneui.expressiveqs.config.ExpressiveConfig
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

class ExpressiveBrightnessBar(context: Context) : View(context) {

    private var palette = M3DynamicPalette.resolve(context, ExpressiveConfig.current().themeMode)
    private var progress: Float = 0.5f
    private var isDragging = false
    private var currentHandleWidthDp: Float = M3DesignTokens.SLIDER_HANDLE_WIDTH_REST_DP
    private var handleWidthSpring: SpringAnimation? = null

    private var minBrightness = 0.0f
    private var maxBrightness = 1.0f

    private val displayManager: DisplayManager? = runCatching {
        context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    }.getOrNull()

    private var dmMethodsLoaded = false
    private var dmGetBrightnessMethod: Method? = null
    private var dmSetTempBrightnessMethod: Method? = null
    private var dmSetBrightnessMethod: Method? = null
    private var displayGetBrightnessInfoMethod: Method? = null

    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val sunDrawable = MaterialSymbolsDrawable(M3Symbol.LIGHT_MODE, palette.onSurface)

    private val leftPath = Path()
    private val rightPath = Path()
    private val rectLeft = RectF()
    private val rectRight = RectF()
    private val rectHandle = RectF()
    private val gestureExclusionRect = Rect()
    private val gestureExclusionList = listOf(gestureExclusionRect)

    init {
        ensureDisplayManagerMethods()
        progress = readSystemBrightness()
    }

    private fun ensureDisplayManagerMethods() {
        if (dmMethodsLoaded) return
        dmMethodsLoaded = true
        val dm = displayManager ?: return
        runCatching {
            dmGetBrightnessMethod = dm.javaClass.getMethod("getBrightness", Int::class.javaPrimitiveType)
        }
        runCatching {
            dmSetTempBrightnessMethod = dm.javaClass.getMethod(
                "setTemporaryBrightness",
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType
            )
        }
        runCatching {
            dmSetBrightnessMethod = dm.javaClass.getMethod(
                "setBrightness",
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType
            )
        }
        runCatching {
            displayGetBrightnessInfoMethod = Display::class.java.getMethod("getBrightnessInfo")
        }
    }

    private fun currentDisplayId(): Int {
        return runCatching { display?.displayId ?: Display.DEFAULT_DISPLAY }
            .getOrDefault(Display.DEFAULT_DISPLAY)
    }

    private fun refreshHardwareBounds(): Float? {
        ensureDisplayManagerMethods()
        val disp = runCatching {
            display ?: displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        }.getOrNull() ?: return null
        val info = runCatching { displayGetBrightnessInfoMethod?.invoke(disp) }.getOrNull() ?: return null
        var current: Float? = null
        runCatching {
            val minF = (info.javaClass.getField("brightnessMinimum").get(info) as? Float)
            val maxF = (info.javaClass.getField("brightnessMaximum").get(info) as? Float)
            val curF = (info.javaClass.getField("brightness").get(info) as? Float)
            if (minF != null && !minF.isNaN() && maxF != null && !maxF.isNaN() && maxF > minF) {
                minBrightness = minF.coerceIn(0f, 0.5f)
                maxBrightness = maxF.coerceIn(minBrightness + 0.01f, 1f)
            }
            if (curF != null && !curF.isNaN()) {
                current = curF
            }
        }
        return current
    }

    private fun sliderToLinear(p: Float): Float {
        val clamped = p.coerceIn(0f, 1f)
        val curved = clamped.pow(1.8f)
        return (minBrightness + (maxBrightness - minBrightness) * curved).coerceIn(minBrightness, maxBrightness)
    }

    private fun linearToSlider(linear: Float): Float {
        val span = (maxBrightness - minBrightness).coerceAtLeast(0.001f)
        val norm = ((linear - minBrightness) / span).coerceIn(0f, 1f)
        return norm.pow(1f / 1.8f).coerceIn(0f, 1f)
    }

    private fun animateHandleWidth(targetDp: Float) {
        val cfg = ExpressiveConfig.current()
        if (!cfg.springPhysics) {
            currentHandleWidthDp = targetDp
            invalidate()
            return
        }
        val spring = handleWidthSpring ?: ExpressiveMotionEngine.createPropertySpring(
            this,
            HANDLE_WIDTH_PROP,
            targetDp,
            cfg.motionScheme
        ).apply {
            minimumVisibleChange = 0.05f
            handleWidthSpring = this
        }
        ExpressiveMotionEngine.configureSpring(spring.spring, cfg.motionScheme)
        spring.animateToFinalPosition(targetDp)
    }

    fun updatePalette(newPalette: M3DynamicPalette, refreshBrightness: Boolean = false) {
        var dirty = false
        if (palette != newPalette) {
            palette = newPalette
            dirty = true
        }
        if (refreshBrightness && !isDragging) {
            val sys = readSystemBrightness()
            if (abs(sys - progress) > 0.005f) {
                progress = sys
                dirty = true
            }
        }
        if (dirty) invalidate()
    }

    private fun readSystemBrightness(): Float {
        val infoBrightness = refreshHardwareBounds()
        if (infoBrightness != null && infoBrightness >= 0f) {
            return linearToSlider(infoBrightness)
        }
        val dm = displayManager
        if (dm != null && dmGetBrightnessMethod != null) {
            val dmVal = runCatching {
                dmGetBrightnessMethod?.invoke(dm, currentDisplayId()) as? Float
            }.getOrNull()
            if (dmVal != null && !dmVal.isNaN() && dmVal >= 0f) {
                return linearToSlider(dmVal)
            }
        }
        return runCatching {
            val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val norm = (raw / 255f).coerceIn(0f, 1f)
            norm.pow(1f / 1.8f).coerceIn(0f, 1f)
        }.getOrDefault(0.5f)
    }

    private fun applySystemBrightness(sliderFraction: Float, commit: Boolean) {
        ensureDisplayManagerMethods()
        val linear = sliderToLinear(sliderFraction)
        val dm = displayManager
        val displayId = currentDisplayId()

        if (dm != null) {
            val method = if (commit) dmSetBrightnessMethod else (dmSetTempBrightnessMethod ?: dmSetBrightnessMethod)
            if (method != null) {
                val ok = runCatching {
                    method.invoke(dm, displayId, linear)
                    true
                }.getOrDefault(false)
                if (ok) return
            }
        }

        runCatching {
            val intVal = (sliderFraction.coerceIn(0f, 1f).pow(1.8f) * 255f).roundToInt().coerceIn(0, 255)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, intVal)
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val d = resources.displayMetrics.density
        if (width > 0 && height > 0) {
            val iconSize = (18f * d).roundToInt()
            val cx = width - (20f * d).roundToInt()
            val cy = height / 2
            sunDrawable.setBounds(
                cx - iconSize / 2,
                cy - iconSize / 2,
                cx + iconSize / 2,
                cy + iconSize / 2
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                gestureExclusionRect.set(0, 0, width, height)
                runCatching { systemGestureExclusionRects = gestureExclusionList }
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val outerR = M3DesignTokens.SLIDER_OUTER_RADIUS_DP * d
        val innerR = M3DesignTokens.SLIDER_INNER_RADIUS_DP * d
        val gap = M3DesignTokens.SLIDER_GAP_DP * d
        val handleW = currentHandleWidthDp * d
        val vInset = 2f * d

        val handleLeft = (progress * (w - handleW)).coerceIn(0f, w - handleW)
        val leftEnd = handleLeft - gap
        val rightStart = handleLeft + handleW + gap

        activePaint.color = palette.primary
        trackPaint.color = palette.sliderTrackInactive
        handlePaint.color = palette.primary

        if (leftEnd > 2f * d) {
            leftPath.reset()
            rectLeft.set(0f, vInset, leftEnd, h - vInset)
            val rLeft = outerR.coerceAtMost(leftEnd / 2f)
            val rRight = innerR.coerceAtMost(leftEnd / 2f)
            leftPath.addRoundRect(
                rectLeft,
                floatArrayOf(rLeft, rLeft, rRight, rRight, rRight, rRight, rLeft, rLeft),
                Path.Direction.CW
            )
            canvas.drawPath(leftPath, activePaint)
        }

        rectHandle.set(handleLeft, 0f, handleLeft + handleW, h)
        canvas.drawRoundRect(rectHandle, handleW / 2f, handleW / 2f, handlePaint)

        if (rightStart < w - 2f * d) {
            rightPath.reset()
            rectRight.set(rightStart, vInset, w, h - vInset)
            val rightW = w - rightStart
            val rLeft = innerR.coerceAtMost(rightW / 2f)
            val rRight = outerR.coerceAtMost(rightW / 2f)
            rightPath.addRoundRect(
                rectRight,
                floatArrayOf(rLeft, rLeft, rRight, rRight, rRight, rRight, rLeft, rLeft),
                Path.Direction.CW
            )
            canvas.drawPath(rightPath, trackPaint)
        }

        // Official Material Symbols LIGHT_MODE sun icon on the RIGHT end
        val sunCx = w - 20f * d
        val sunColor = if (leftEnd > sunCx - 10f * d) palette.onPrimary else palette.onSurface
        sunDrawable.setIconColor(sunColor)
        sunDrawable.draw(canvas)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isDragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                refreshHardwareBounds()
                animateHandleWidth(M3DesignTokens.SLIDER_HANDLE_WIDTH_PRESSED_DP)
                updateFromTouch(event.x, commit = false)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, commit = false)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                updateFromTouch(event.x, commit = true)
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateHandleWidth(M3DesignTokens.SLIDER_HANDLE_WIDTH_REST_DP)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromTouch(x: Float, commit: Boolean) {
        if (width <= 0) return
        val edgePad = 14f * resources.displayMetrics.density
        val usable = (width.toFloat() - edgePad * 2f).coerceAtLeast(1f)
        progress = ((x - edgePad) / usable).coerceIn(0f, 1f)
        applySystemBrightness(progress, commit = commit)
        invalidate()
    }

    companion object {
        private val HANDLE_WIDTH_PROP = object : FloatPropertyCompat<ExpressiveBrightnessBar>("handleWidthDp") {
            override fun getValue(v: ExpressiveBrightnessBar): Float = v.currentHandleWidthDp
            override fun setValue(v: ExpressiveBrightnessBar, value: Float) {
                v.currentHandleWidthDp = value.coerceIn(1.5f, 6f)
                v.invalidate()
            }
        }
    }
}
