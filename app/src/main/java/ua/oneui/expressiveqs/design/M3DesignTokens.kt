package ua.oneui.expressiveqs.design

/**
 * Official Material Design 3 Expressive design tokens from https://m3.material.io/
 * - Corner radius scale: https://m3.material.io/styles/shape/corner-radius-scale
 * - Slider specs & pressed handle feedback: https://m3.material.io/components/sliders
 * - Motion physics springs: https://m3.material.io/styles/motion/overview/specs
 */
object M3DesignTokens {
    // M3 Corner Radius Scale (dp)
    const val CORNER_NONE = 0f
    const val CORNER_EXTRA_SMALL = 4f
    const val CORNER_SMALL = 8f
    const val CORNER_MEDIUM = 12f
    const val CORNER_LARGE = 16f
    const val CORNER_LARGE_INCREASED = 20f
    const val CORNER_EXTRA_LARGE = 28f
    const val CORNER_EXTRA_LARGE_INCREASED = 32f
    const val CORNER_EXTRA_EXTRA_LARGE = 48f
    const val CORNER_FULL = 999f

    // M3 Slider Geometry (dp)
    const val SLIDER_OUTER_RADIUS_DP = CORNER_LARGE_INCREASED
    const val SLIDER_INNER_RADIUS_DP = CORNER_EXTRA_SMALL
    const val SLIDER_HANDLE_WIDTH_REST_DP = 4f
    const val SLIDER_HANDLE_WIDTH_PRESSED_DP = 2.2f
    const val SLIDER_GAP_DP = 5.5f

    // M3 Spatial Pager Spring
    const val PAGER_SPRING_STIFFNESS = 380f
    const val PAGER_SPRING_DAMPING = 0.86f
}
