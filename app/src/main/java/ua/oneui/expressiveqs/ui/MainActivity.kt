package ua.oneui.expressiveqs.ui

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import ua.oneui.expressiveqs.R
import ua.oneui.expressiveqs.config.ExpressiveConfig
import ua.oneui.expressiveqs.config.MotionScheme
import ua.oneui.expressiveqs.config.ShadeThemeMode

class MainActivity : AppCompatActivity() {

    private lateinit var activePrefs: SharedPreferences
    private var statusTextView: TextView? = null
    private val syncUiCallbacks = mutableListOf<() -> Unit>()

    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            runOnUiThread {
                val remote = runCatching {
                    service.getRemotePreferences(ExpressiveConfig.PREFS_GROUP)
                }.getOrNull()
                if (remote != null) {
                    activePrefs = remote
                    statusTextView?.text = getString(R.string.status_connected)
                    syncUiCallbacks.forEach { it() }
                }
            }
        }

        override fun onServiceDied(service: XposedService) {
            runOnUiThread {
                statusTextView?.text = getString(R.string.status_disconnected)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        activePrefs = getSharedPreferences(ExpressiveConfig.PREFS_GROUP, Context.MODE_PRIVATE)
        XposedServiceHelper.registerListener(serviceListener)

        val dp = resources.displayMetrics.density
        val pad = (20 * dp).toInt()

        val rootScroll = ScrollView(this).apply { isFillViewport = true }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (24 * dp).toInt(), pad, (24 * dp).toInt())
        }
        rootScroll.addView(container)

        ViewCompat.setOnApplyWindowInsetsListener(rootScroll) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            container.setPadding(
                pad + bars.left,
                (16 * dp).toInt() + bars.top,
                pad + bars.right,
                (24 * dp).toInt() + bars.bottom
            )
            insets
        }

        container.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 28f
            typeface = Typeface.create(typeface, 700, false)
        })

        container.addView(buildCard(dp) { c ->
            val tv = TextView(this).apply {
                text = getString(R.string.status_disconnected)
                textSize = 15f
                typeface = Typeface.create(typeface, 600, false)
            }
            statusTextView = tv
            c.addView(tv)
        })

        container.addView(buildCard(dp) { c ->
            c.addView(sectionTitle("Основні налаштування"))
            c.addView(buildSwitch("Увімкнути модуль", ExpressiveConfig.KEY_ENABLED, true))
            c.addView(buildSwitch("Pixel Quick Panel (замість One UI 9 Compose)", ExpressiveConfig.KEY_REPLACE_COMPOSE, true))
            c.addView(buildSwitch("Показувати плеєр (коли грає музика)", ExpressiveConfig.KEY_SHOW_MEDIA, true))
            c.addView(buildSwitch("Фізика пружин M3 Expressive", ExpressiveConfig.KEY_SPRING_PHYSICS, true))
            c.addView(buildSwitch("Тактильний відгук (Haptics)", ExpressiveConfig.KEY_HAPTIC, true))
        })

        container.addView(buildCard(dp) { c ->
            c.addView(sectionTitle("Тема шторки"))
            val group = MaterialButtonToggleGroup(this).apply {
                isSingleSelection = true
                isSelectionRequired = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * dp).toInt() }
            }
            val autoBtn = outlineBtn("Авто")
            val darkBtn = outlineBtn("Темна")
            val lightBtn = outlineBtn("Світла")
            group.addView(autoBtn)
            group.addView(darkBtn)
            group.addView(lightBtn)

            val syncTheme = {
                val cur = activePrefs.getString(ExpressiveConfig.KEY_THEME_MODE, ShadeThemeMode.AUTO_SYSTEM.name)
                group.check(
                    when (cur) {
                        ShadeThemeMode.DARK_EXPRESSIVE.name -> darkBtn.id
                        ShadeThemeMode.LIGHT_EXPRESSIVE.name -> lightBtn.id
                        else -> autoBtn.id
                    }
                )
            }
            syncTheme()
            syncUiCallbacks.add(syncTheme)

            group.addOnButtonCheckedListener { _, id, checked ->
                if (!checked) return@addOnButtonCheckedListener
                val mode = when (id) {
                    darkBtn.id -> ShadeThemeMode.DARK_EXPRESSIVE
                    lightBtn.id -> ShadeThemeMode.LIGHT_EXPRESSIVE
                    else -> ShadeThemeMode.AUTO_SYSTEM
                }
                activePrefs.edit().putString(ExpressiveConfig.KEY_THEME_MODE, mode.name).apply()
            }
            c.addView(group)
        })

        container.addView(buildCard(dp) { c ->
            c.addView(sectionTitle("Схема фізики руху"))
            val group = MaterialButtonToggleGroup(this).apply {
                isSingleSelection = true
                isSelectionRequired = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (8 * dp).toInt() }
            }
            val expBtn = outlineBtn("Expressive")
            val stdBtn = outlineBtn("Standard")
            group.addView(expBtn)
            group.addView(stdBtn)

            val syncMotion = {
                val cur = activePrefs.getString(ExpressiveConfig.KEY_MOTION_SCHEME, MotionScheme.EXPRESSIVE.name)
                group.check(if (cur == MotionScheme.STANDARD.name) stdBtn.id else expBtn.id)
            }
            syncMotion()
            syncUiCallbacks.add(syncMotion)

            group.addOnButtonCheckedListener { _, id, checked ->
                if (!checked) return@addOnButtonCheckedListener
                val scheme = if (id == stdBtn.id) MotionScheme.STANDARD else MotionScheme.EXPRESSIVE
                activePrefs.edit().putString(ExpressiveConfig.KEY_MOTION_SCHEME, scheme.name).apply()
            }
            c.addView(group)
        })

        container.addView(buildCard(dp) { c ->
            c.addView(sectionTitle("Прозорість фону"))
            addSliderRow(c, "Непрозорість фону шторки (%)", ExpressiveConfig.KEY_BACKDROP_ALPHA, 0.84f, 0.40f, 0.95f, 0.05f, isPercent = true)
        })

        container.addView(MaterialButton(this).apply {
            text = getString(R.string.restart_systemui)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (16 * dp).toInt() }
            setOnClickListener { restartSystemUi() }
        })

        setContentView(rootScroll)
    }

    private fun outlineBtn(label: String): MaterialButton = MaterialButton(
        this,
        null,
        com.google.android.material.R.attr.materialButtonOutlinedStyle
    ).apply {
        id = android.view.View.generateViewId()
        text = label
    }

    private fun buildCard(dp: Float, populate: (LinearLayout) -> Unit): MaterialCardView {
        return MaterialCardView(this).apply {
            radius = 24f * dp
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (14 * dp).toInt() }
            val inner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = (16 * dp).toInt()
                setPadding(p, p, p, p)
            }
            populate(inner)
            addView(inner)
        }
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 16f
        typeface = Typeface.create(typeface, 650, false)
    }

    private fun buildSwitch(label: String, key: String, defaultValue: Boolean): MaterialSwitch {
        val sw = MaterialSwitch(this).apply {
            text = label
            isChecked = activePrefs.getBoolean(key, defaultValue)
            setOnCheckedChangeListener { _, checked ->
                activePrefs.edit().putBoolean(key, checked).apply()
            }
        }
        syncUiCallbacks.add { sw.isChecked = activePrefs.getBoolean(key, defaultValue) }
        return sw
    }

    private fun addSliderRow(
        parent: LinearLayout,
        label: String,
        key: String,
        defaultValue: Float,
        min: Float,
        max: Float,
        step: Float,
        isPercent: Boolean = false
    ) {
        fun snap(raw: Float): Float {
            val c = raw.coerceIn(min, max)
            val steps = kotlin.math.round((c - min) / step)
            return (min + steps * step).coerceIn(min, max)
        }
        fun fmt(v: Float): String = if (isPercent) "${(v * 100).toInt()}%" else "${v.toInt()}"

        val initial = snap(activePrefs.getFloat(key, defaultValue))
        val titleView = TextView(this).apply {
            text = "$label: ${fmt(initial)}"
            textSize = 14f
        }
        val slider = Slider(this).apply {
            valueFrom = min
            valueTo = max
            stepSize = step
            value = initial
            addOnChangeListener { _, v, _ ->
                titleView.text = "$label: ${fmt(v)}"
                activePrefs.edit().putFloat(key, v).apply()
            }
        }
        syncUiCallbacks.add {
            val v = snap(activePrefs.getFloat(key, defaultValue))
            slider.value = v
            titleView.text = "$label: ${fmt(v)}"
        }
        parent.addView(titleView)
        parent.addView(slider)
    }

    private fun restartSystemUi() {
        val ok = runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", "pkill -f com.android.systemui"))
            proc.waitFor() == 0
        }.getOrDefault(false)

        Toast.makeText(
            this,
            if (ok) R.string.restart_sent else R.string.restart_failed,
            Toast.LENGTH_SHORT
        ).show()
    }
}
