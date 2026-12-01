package ua.oneui.expressiveqs.design

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.animation.DecelerateInterpolator
import androidx.annotation.ColorInt
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import ua.oneui.expressiveqs.config.MotionScheme

class ExpressiveTileDrawable(
    @ColorInt initialFill: Int,
    initialRadiusPx: Float
) : Drawable() {

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = initialFill
    }

    private val boundsF = RectF()
    var currentRadiusPx: Float = initialRadiusPx
        private set
    private var targetRadiusPx: Float = initialRadiusPx
    private var currentFillColor: Int = initialFill
    private var targetFillColor: Int = initialFill
    private var animStartColor: Int = initialFill

    private var radiusSpring: SpringAnimation? = null
    private var colorAnimator: ValueAnimator? = null

    val rippleMaskDrawable: Drawable = object : Drawable() {
        private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private val maskRect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            maskRect.set(b)
            val maxR = minOf(maskRect.width(), maskRect.height()) / 2f
            val r = currentRadiusPx.coerceIn(0f, maxR)
            canvas.drawRoundRect(maskRect, r, r, maskPaint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    fun morphTo(
        @ColorInt fillColor: Int,
        cornerRadiusPx: Float,
        scheme: MotionScheme,
        animate: Boolean
    ) {
        if (targetFillColor == fillColor && targetRadiusPx == cornerRadiusPx) return

        if (!animate) {
            radiusSpring?.cancel()
            colorAnimator?.cancel()
            currentRadiusPx = cornerRadiusPx
            targetRadiusPx = cornerRadiusPx
            currentFillColor = fillColor
            targetFillColor = fillColor
            fillPaint.color = fillColor
            invalidateSelf()
            rippleMaskDrawable.invalidateSelf()
            return
        }

        if (targetRadiusPx != cornerRadiusPx) {
            targetRadiusPx = cornerRadiusPx
            val spring = radiusSpring ?: ExpressiveMotionEngine.createPropertySpring(
                this,
                RADIUS_PROPERTY,
                cornerRadiusPx,
                scheme
            ).also { radiusSpring = it }
            ExpressiveMotionEngine.configureSpring(spring.spring, scheme)
            spring.animateToFinalPosition(cornerRadiusPx)
        }

        if (targetFillColor != fillColor) {
            animStartColor = currentFillColor
            targetFillColor = fillColor
            val anim = colorAnimator ?: ValueAnimator.ofFloat(0f, 1f).apply {
                interpolator = DECEL_INTERPOLATOR
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    currentFillColor = lerpArgb(animStartColor, targetFillColor, f)
                    fillPaint.color = currentFillColor
                    invalidateSelf()
                }
                colorAnimator = this
            }
            anim.cancel()
            anim.duration = scheme.effectDurationMs
            anim.start()
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        boundsF.set(b)
        val maxRadius = minOf(boundsF.width(), boundsF.height()) / 2f
        val r = currentRadiusPx.coerceIn(0f, maxRadius)
        canvas.drawRoundRect(boundsF, r, r, fillPaint)
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private val DECEL_INTERPOLATOR = DecelerateInterpolator()

        private val RADIUS_PROPERTY = object : FloatPropertyCompat<ExpressiveTileDrawable>("cornerRadiusPx") {
            override fun getValue(drawable: ExpressiveTileDrawable): Float = drawable.currentRadiusPx
            override fun setValue(drawable: ExpressiveTileDrawable, value: Float) {
                drawable.currentRadiusPx = value.coerceAtLeast(0f)
                drawable.invalidateSelf()
                drawable.rippleMaskDrawable.invalidateSelf()
            }
        }

        private fun lerpArgb(start: Int, end: Int, f: Float): Int {
            val a1 = (start ushr 24) and 0xFF
            val r1 = (start ushr 16) and 0xFF
            val g1 = (start ushr 8) and 0xFF
            val b1 = start and 0xFF
            val a2 = (end ushr 24) and 0xFF
            val r2 = (end ushr 16) and 0xFF
            val g2 = (end ushr 8) and 0xFF
            val b2 = end and 0xFF
            val a = (a1 + ((a2 - a1) * f).toInt()).coerceIn(0, 255)
            val r = (r1 + ((r2 - r1) * f).toInt()).coerceIn(0, 255)
            val g = (g1 + ((g2 - g1) * f).toInt()).coerceIn(0, 255)
            val b = (b1 + ((b2 - b1) * f).toInt()).coerceIn(0, 255)
            return (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
}
