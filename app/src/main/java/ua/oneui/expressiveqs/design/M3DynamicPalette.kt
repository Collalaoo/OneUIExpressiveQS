package ua.oneui.expressiveqs.design

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.annotation.ColorInt
import ua.oneui.expressiveqs.config.ShadeThemeMode

data class M3DynamicPalette(
    @ColorInt val primary: Int,
    @ColorInt val onPrimary: Int,
    @ColorInt val tileInactiveSurface: Int,
    @ColorInt val tileBadgeInactive: Int,
    @ColorInt val sliderTrackInactive: Int,
    @ColorInt val mediaCardBg: Int,
    @ColorInt val onSurface: Int,
    @ColorInt val onSurfaceVariant: Int,
    @ColorInt val footerPillBg: Int,
    @ColorInt val shadeScrimBase: Int,
    val isDark: Boolean
) {
    companion object {
        fun resolve(context: Context, mode: ShadeThemeMode): M3DynamicPalette {
            val sysDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val isDark = when (mode) {
                ShadeThemeMode.LIGHT_EXPRESSIVE -> false
                ShadeThemeMode.DARK_EXPRESSIVE -> true
                ShadeThemeMode.AUTO_SYSTEM -> sysDark
            }

            fun sysColor(resId: Int, fallback: Int): Int {
                return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { context.getColor(resId) }.getOrDefault(fallback)
                } else {
                    fallback
                }
            }

            return if (isDark) {
                // True Google Pixel Dark Material 3 Expressive palette (high-contrast charcoal + vivid Monet accent)
                val accent = sysColor(android.R.color.system_accent1_200, 0xFFA8C7FA.toInt())
                val onAccent = sysColor(android.R.color.system_accent1_900, 0xFF062E6F.toInt())
                val surfaceCard = sysColor(android.R.color.system_neutral1_800, 0xFF282A30.toInt())
                val surfaceDeep = sysColor(android.R.color.system_neutral1_900, 0xFF1A1C20.toInt())
                M3DynamicPalette(
                    primary = accent,
                    onPrimary = onAccent,
                    tileInactiveSurface = withAlpha(surfaceCard, 0.90f),
                    tileBadgeInactive = withAlpha(sysColor(android.R.color.system_neutral1_700, 0xFF3A3D46.toInt()), 0.92f),
                    sliderTrackInactive = withAlpha(surfaceCard, 0.85f),
                    mediaCardBg = withAlpha(surfaceDeep, 0.92f),
                    onSurface = 0xFFE8EAED.toInt(),
                    onSurfaceVariant = 0xFFBEC3CC.toInt(),
                    footerPillBg = withAlpha(surfaceCard, 0.94f),
                    shadeScrimBase = 0xFF0E1014.toInt(),
                    isDark = true
                )
            } else {
                // Pixel Light frosted Material 3 Expressive palette
                val accentDark = sysColor(android.R.color.system_accent1_700, 0xFF7B4B24.toInt())
                val lightContainer = sysColor(android.R.color.system_accent2_100, 0xFFF2E6DC.toInt())
                val lightSurface = sysColor(android.R.color.system_neutral1_50, 0xFFF7F2EC.toInt())
                M3DynamicPalette(
                    primary = accentDark,
                    onPrimary = Color.WHITE,
                    tileInactiveSurface = withAlpha(lightContainer, 0.82f),
                    tileBadgeInactive = withAlpha(lightSurface, 0.88f),
                    sliderTrackInactive = withAlpha(lightContainer, 0.70f),
                    mediaCardBg = withAlpha(lightSurface, 0.88f),
                    onSurface = sysColor(android.R.color.system_neutral1_900, 0xFF201A17.toInt()),
                    onSurfaceVariant = sysColor(android.R.color.system_neutral2_700, 0xFF52443C.toInt()),
                    footerPillBg = withAlpha(Color.WHITE, 0.94f),
                    shadeScrimBase = sysColor(android.R.color.system_accent2_200, 0xFFD9C2AE.toInt()),
                    isDark = false
                )
            }
        }

        @ColorInt
        fun withAlpha(@ColorInt color: Int, alphaFraction: Float): Int {
            val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
            return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
        }
    }
}
