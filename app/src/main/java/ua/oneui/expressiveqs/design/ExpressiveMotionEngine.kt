package ua.oneui.expressiveqs.design

import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import ua.oneui.expressiveqs.config.MotionScheme

/**
 * Powered by official AndroidX DynamicAnimation (androidx.dynamicanimation:dynamicanimation:1.0.0)
 * — zero hand-rolled Choreographer loops, zero XML resource dependencies.
 */
object ExpressiveMotionEngine {

    private const val TAG_SPRING_X = 0x51A0E001
    private const val TAG_SPRING_Y = 0x51A0E002

    fun animateScaleSpring(view: View, targetScale: Float, scheme: MotionScheme) {
        val animX = (view.getTag(TAG_SPRING_X) as? SpringAnimation)
            ?: SpringAnimation(view, DynamicAnimation.SCALE_X, targetScale).also {
                it.minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
                view.setTag(TAG_SPRING_X, it)
            }
        val animY = (view.getTag(TAG_SPRING_Y) as? SpringAnimation)
            ?: SpringAnimation(view, DynamicAnimation.SCALE_Y, targetScale).also {
                it.minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE
                view.setTag(TAG_SPRING_Y, it)
            }

        configureSpring(animX.spring, scheme)
        configureSpring(animY.spring, scheme)
        animX.animateToFinalPosition(targetScale)
        animY.animateToFinalPosition(targetScale)
    }

    fun <T> createPropertySpring(
        target: T,
        property: FloatPropertyCompat<T>,
        initialTarget: Float,
        scheme: MotionScheme
    ): SpringAnimation {
        return SpringAnimation(target, property, initialTarget).apply {
            minimumVisibleChange = DynamicAnimation.MIN_VISIBLE_CHANGE_PIXELS
            configureSpring(spring, scheme)
        }
    }

    fun configureSpring(spring: SpringForce, scheme: MotionScheme) {
        spring.stiffness = scheme.spatialStiffness
        spring.dampingRatio = scheme.spatialDamping
    }
}
