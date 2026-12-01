package ua.oneui.expressiveqs.config

import android.content.SharedPreferences

enum class MotionScheme(
    val spatialStiffness: Float,
    val spatialDamping: Float,
    val effectDurationMs: Long
) {
    EXPRESSIVE(380f, 0.68f, 220L),
    STANDARD(520f, 0.90f, 180L)
}

enum class ShadeThemeMode {
    AUTO_SYSTEM,      // Automatically follows Dark / Light system theme
    DARK_EXPRESSIVE,  // Pixel Dark M3 Expressive
    LIGHT_EXPRESSIVE  // Pixel Light warm frosted M3 Expressive
}

data class ExpressiveConfig(
    val enabled: Boolean = true,
    val replaceComposePanel: Boolean = true,
    val showMediaPlayer: Boolean = true,
    val springPhysics: Boolean = true,
    val hapticFeedback: Boolean = true,
    val motionScheme: MotionScheme = MotionScheme.EXPRESSIVE,
    val themeMode: ShadeThemeMode = ShadeThemeMode.AUTO_SYSTEM,
    val backdropAlpha: Float = 0.84f
) {
    companion object {
        const val PREFS_GROUP = "expressive_qs_prefs"

        const val KEY_ENABLED = "enabled"
        const val KEY_REPLACE_COMPOSE = "replace_compose_panel"
        const val KEY_SHOW_MEDIA = "show_media_player"
        const val KEY_SPRING_PHYSICS = "spring_physics"
        const val KEY_HAPTIC = "haptic_feedback"
        const val KEY_MOTION_SCHEME = "motion_scheme"
        const val KEY_THEME_MODE = "theme_mode"
        const val KEY_BACKDROP_ALPHA = "backdrop_alpha"

        @Volatile
        private var remotePrefs: SharedPreferences? = null

        @Volatile
        private var cached: ExpressiveConfig = ExpressiveConfig()

        @Volatile
        var onConfigChanged: (() -> Unit)? = null

        fun bindRemotePreferences(prefs: SharedPreferences) {
            remotePrefs = prefs
            reloadNow()
            prefs.registerOnSharedPreferenceChangeListener { _, _ ->
                reloadNow()
                onConfigChanged?.invoke()
            }
        }

        fun reloadNow(): ExpressiveConfig {
            val p = remotePrefs ?: return cached
            val scheme = runCatching {
                MotionScheme.valueOf(p.getString(KEY_MOTION_SCHEME, MotionScheme.EXPRESSIVE.name) ?: "")
            }.getOrDefault(MotionScheme.EXPRESSIVE)

            val themeMode = runCatching {
                ShadeThemeMode.valueOf(p.getString(KEY_THEME_MODE, ShadeThemeMode.AUTO_SYSTEM.name) ?: "")
            }.getOrDefault(ShadeThemeMode.AUTO_SYSTEM)

            val updated = ExpressiveConfig(
                enabled = p.getBoolean(KEY_ENABLED, true),
                replaceComposePanel = p.getBoolean(KEY_REPLACE_COMPOSE, true),
                showMediaPlayer = p.getBoolean(KEY_SHOW_MEDIA, true),
                springPhysics = p.getBoolean(KEY_SPRING_PHYSICS, true),
                hapticFeedback = p.getBoolean(KEY_HAPTIC, true),
                motionScheme = scheme,
                themeMode = themeMode,
                backdropAlpha = p.getFloat(KEY_BACKDROP_ALPHA, 0.84f).coerceIn(0.40f, 0.96f)
            )
            cached = updated
            return updated
        }

        fun current(): ExpressiveConfig = cached
    }
}
