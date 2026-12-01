package ua.oneui.expressiveqs.xposed

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.view.VelocityTracker
import android.widget.HorizontalScrollView
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import ua.oneui.expressiveqs.design.M3DesignTokens
import ua.oneui.expressiveqs.design.M3Symbol
import ua.oneui.expressiveqs.design.MaterialSymbolsDrawable
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ua.oneui.expressiveqs.config.ExpressiveConfig
import ua.oneui.expressiveqs.design.ExpressiveBrightnessBar
import ua.oneui.expressiveqs.design.ExpressiveMotionEngine
import ua.oneui.expressiveqs.design.ExpressiveTileDrawable
import ua.oneui.expressiveqs.design.M3DynamicPalette
import ua.oneui.expressiveqs.design.PixelMediaPlayerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Google Pixel M3 Expressive Quick Settings v3.5 (aligned to references 1000002444 & 1000002443):
 * - Top-to-bottom order: Header -> Brightness bar (sun on right) -> Tile Grid -> Dots + Pencil -> Media Player -> Footer
 * - Inactive 2x1 tiles: full pill with subtle circular icon disc (1000002444.png)
 * - Active 2x1 tiles: entire tile morphs to 22dp rounded rect filled with primary, clean icon + vector chevron
 * - Full Edit Mode: select any tile -> Move Left, Move Right, Resize 1x1/2x1, Done (persisted order & sizes)
 * - Zero emoji anywhere (100% Canvas vector drawables)
 */
class ExpressiveQsOverlayView(context: Context) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sansMedium: Typeface = Typeface.create(Typeface.SANS_SERIF, 500, false)
    private val sansRegular: Typeface = Typeface.create(Typeface.SANS_SERIF, 400, false)
    private val clockFmt = SimpleDateFormat("H:mm", Locale.getDefault())
    private val dateFmt = SimpleDateFormat("EEE, d MMM", Locale.getDefault())

    private val localPrefs = context.getSharedPreferences("oneui_expressive_layout", Context.MODE_PRIVATE)
    private val wideTileSpecs = mutableSetOf<String>()
    private val customTileOrder = mutableListOf<String>()

    private val clockView = TextView(context)
    private val dateView = TextView(context)

    // Edit Mode toolbar (Move Left, Move Right, Resize 1x1/2x1, Done)
    private val editBar = LinearLayout(context)
    private val editMoveLeftBtn = TextView(context)
    private val editMoveRightBtn = TextView(context)
    private val editResizeBtn = TextView(context)
    private val editResetBtn = TextView(context)
    private val editDoneBtn = TextView(context)

    private val brightnessBar = ExpressiveBrightnessBar(context)
    private val pagerScroll = SnapHorizontalPager(context)
    private val pagerPagesRow = LinearLayout(context)
    private val pageIndicator = ExpressivePageIndicatorView(context)
    private var lastClockMinute: Long = -1L
    private val editPencilBtn = ImageView(context)
    private val mediaPlayerView = PixelMediaPlayerView(context)

    private val footerPillRow = LinearLayout(context)
    private val footerPillText = TextView(context)
    private val footerDotIcon = View(context)
    private val footerChevron = ImageView(context)
    private val settingsBtn = ImageView(context)
    private val powerBtn = ImageView(context)

    private val tileDrawables = mutableMapOf<String, ExpressiveTileDrawable>()
    private val tileViewsBySpec = mutableMapOf<String, View>()
    private val tileLastStates = mutableMapOf<String, Int>()
    private var lastOrderedSpecs: List<String> = emptyList()
    private var lastGridKey: String = ""
    private var lastPalette: M3DynamicPalette? = null

    private var editMode: Boolean = false
    private var selectedEditSpec: String? = null
    private var currentPage: Int = 0
    private var totalPages: Int = 1

    private val tileUpdateListener: () -> Unit = {
        if (isAttachedToWindow && visibility == View.VISIBLE) {
            refreshPanel(forceBrightness = false)
        }
    }

    init {
        isClickable = false
        loadLayoutPrefs()

        val mainLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = (16 * dp).toInt()
            setPadding(hPad, (42 * dp).toInt(), hPad, (22 * dp).toInt())
        }

        // 1. Header
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padStart = (4 * dp).toInt()
            setPadding(padStart, 0, padStart, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * dp).toInt() }
        }
        clockView.apply {
            textSize = 28f
            typeface = sansMedium
            includeFontPadding = false
            letterSpacing = -0.02f
        }
        dateView.apply {
            textSize = 13f
            typeface = sansRegular
            includeFontPadding = false
            setPadding(0, (2 * dp).toInt(), 0, 0)
        }
        header.addView(clockView)
        header.addView(dateView)
        mainLayout.addView(header)

        // 2. Edit Toolbar (visible only in Edit Mode: Move Left, Move Right, Resize 1x1/2x1, Done)
        buildEditToolbar()
        mainLayout.addView(editBar)

        // 3. Brightness Slider (sun icon on RIGHT end matching references)
        brightnessBar.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (48 * dp).toInt()
        ).apply {
            val m = (4 * dp).toInt()
            setMargins(m, 0, m, (12 * dp).toInt())
        }
        mainLayout.addView(brightnessBar)

        // 4. Horizontal Snap Pager for all tile pages
        pagerPagesRow.apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        pagerScroll.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(pagerPagesRow)
            onPageSelected = { page ->
                if (page != currentPage) {
                    currentPage = page
                    lastPalette?.let { updatePageDots(it) }
                }
            }
        }
        mainLayout.addView(pagerScroll)

        // 5. Pager Row (dots centered + Edit Pencil right, matching 1000002443.jpg)
        val pagerRow = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (36 * dp).toInt()
            ).apply { topMargin = (6 * dp).toInt() }
        }
        pageIndicator.apply {
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
            setOnClickListener {
                if (totalPages > 1) {
                    val next = (currentPage + 1) % totalPages
                    currentPage = next
                    pagerScroll.snapToPage(next, 0f)
                    lastPalette?.let { updatePageDots(it) }
                }
            }
        }
        editPencilBtn.apply {
            val s = (36 * dp).toInt()
            layoutParams = LayoutParams(s, s, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = (4 * dp).toInt()
            }
            val p = (8 * dp).toInt()
            setPadding(p, p, p, p)
            setOnClickListener {
                editMode = !editMode
                if (!editMode) selectedEditSpec = null
                editBar.visibility = if (editMode) View.VISIBLE else View.GONE
                lastGridKey = ""
                refreshPanel(forceBrightness = false)
            }
        }
        pagerRow.addView(pageIndicator)
        pagerRow.addView(editPencilBtn)
        mainLayout.addView(pagerRow)

        // 6. Pixel Media Player BELOW the tile grid & pager dots (exact 1000002443.jpg layout!)
        mediaPlayerView.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            (136 * dp).toInt()
        ).apply {
            val m = (4 * dp).toInt()
            setMargins(m, (10 * dp).toInt(), m, (8 * dp).toInt())
        }
        mediaPlayerView.onRequestCollapseShade = { OneUiTileBridge.collapseShade(context) }
        mainLayout.addView(mediaPlayerView)

        // 7. Flexible spacer
        mainLayout.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        })

        // 8. Bottom Pixel Footer
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                val m = (4 * dp).toInt()
                setMargins(m, (8 * dp).toInt(), m, (4 * dp).toInt())
            }
        }
        footerPillRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((14 * dp).toInt(), 0, (12 * dp).toInt(), 0)
            visibility = View.INVISIBLE
            layoutParams = LinearLayout.LayoutParams(0, (44 * dp).toInt(), 1f).apply {
                marginEnd = (10 * dp).toInt()
            }
            setOnClickListener {
                OneUiTileBridge.launchActivityFromShade(context, Intent(Settings.ACTION_APPLICATION_SETTINGS), 101)
            }
        }
        footerDotIcon.layoutParams = LinearLayout.LayoutParams((12 * dp).toInt(), (12 * dp).toInt()).apply {
            marginEnd = (10 * dp).toInt()
        }
        footerPillText.apply {
            textSize = 13f
            typeface = sansMedium
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        footerChevron.apply {
            layoutParams = LinearLayout.LayoutParams((16 * dp).toInt(), (16 * dp).toInt())
        }
        footerPillRow.addView(footerDotIcon)
        footerPillRow.addView(footerPillText)
        footerPillRow.addView(footerChevron)

        settingsBtn.apply {
            val s = (44 * dp).toInt()
            val p = (11 * dp).toInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(s, s).apply { marginEnd = (8 * dp).toInt() }
            setOnClickListener {
                OneUiTileBridge.launchActivityFromShade(context, Intent(Settings.ACTION_SETTINGS), 102)
            }
        }

        powerBtn.apply {
            val s = (44 * dp).toInt()
            val p = (11 * dp).toInt()
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(s, s)
            setOnClickListener {
                OneUiTileBridge.openPowerMenu(context)
            }
        }

        footer.addView(footerPillRow)
        footer.addView(settingsBtn)
        footer.addView(powerBtn)
        mainLayout.addView(footer)

        addView(mainLayout, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun buildEditToolbar() {
        editBar.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (38 * dp).toInt()
            ).apply {
                val m = (4 * dp).toInt()
                setMargins(m, 0, m, (10 * dp).toInt())
            }
        }

        fun styleEditChip(tv: TextView, label: String, weight: Float, onClick: () -> Unit) {
            tv.apply {
                text = label
                textSize = 12.5f
                typeface = sansMedium
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight).apply {
                    marginEnd = (6 * dp).toInt()
                }
                setOnClickListener { onClick() }
            }
        }

        styleEditChip(editMoveLeftBtn, "Ліворуч", 0.9f) { moveSelectedTile(-1) }
        styleEditChip(editMoveRightBtn, "Праворуч", 0.9f) { moveSelectedTile(+1) }
        styleEditChip(editResizeBtn, "1x1/2x1", 0.9f) {
            selectedEditSpec?.let { toggleTileSize(it) }
        }
        styleEditChip(editResetBtn, "Скинути", 0.9f) {
            resetTileLayout()
        }
        styleEditChip(editDoneBtn, "Готово", 0.85f) {
            editMode = false
            selectedEditSpec = null
            editBar.visibility = View.GONE
            lastGridKey = ""
            refreshPanel(forceBrightness = false)
        }
        (editDoneBtn.layoutParams as LinearLayout.LayoutParams).marginEnd = 0

        editBar.addView(editMoveLeftBtn)
        editBar.addView(editMoveRightBtn)
        editBar.addView(editResizeBtn)
        editBar.addView(editResetBtn)
        editBar.addView(editDoneBtn)
    }

    private fun moveTileToTarget(draggedSpec: String, targetSpec: String) {
        if (customTileOrder.isEmpty()) {
            customTileOrder.addAll(lastOrderedSpecs)
        }
        val fromIdx = customTileOrder.indexOf(draggedSpec)
        val toIdx = customTileOrder.indexOf(targetSpec)
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return
        customTileOrder.removeAt(fromIdx)
        customTileOrder.add(toIdx, draggedSpec)
        saveTileOrder()
        selectedEditSpec = draggedSpec
        lastGridKey = ""
        refreshPanel(forceBrightness = false)
    }

    private fun moveSelectedTile(delta: Int) {
        val spec = selectedEditSpec ?: return
        if (customTileOrder.isEmpty()) {
            customTileOrder.addAll(lastOrderedSpecs)
        }
        val idx = customTileOrder.indexOf(spec)
        if (idx < 0) return
        val newIdx = (idx + delta).coerceIn(0, customTileOrder.lastIndex)
        if (newIdx == idx) return

        customTileOrder.removeAt(idx)
        customTileOrder.add(newIdx, spec)
        saveTileOrder()
        lastGridKey = ""
        refreshPanel(forceBrightness = false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        OneUiTileBridge.addListener(tileUpdateListener)
        refreshPanel(forceBrightness = true)
    }

    var onDetachedCallback: (() -> Unit)? = null

    override fun onDetachedFromWindow() {
        OneUiTileBridge.removeListener(tileUpdateListener)
        super.onDetachedFromWindow()
        onDetachedCallback?.invoke()
    }

    private fun loadLayoutPrefs() {
        val savedWide = localPrefs.getStringSet("wide_specs", null)
        wideTileSpecs.clear()
        if (savedWide != null) {
            wideTileSpecs.addAll(savedWide)
        } else {
            wideTileSpecs.addAll(listOf("Wifi", "Bluetooth", "MobileData", "Dnd"))
        }

        val savedOrder = localPrefs.getString("tile_order_csv", null)
        customTileOrder.clear()
        if (!savedOrder.isNullOrBlank()) {
            customTileOrder.addAll(savedOrder.split("|").filter { it.isNotBlank() })
        }
    }

    private fun saveTileOrder() {
        localPrefs.edit().putString("tile_order_csv", customTileOrder.joinToString("|")).apply()
    }

    private fun resetTileLayout() {
        localPrefs.edit().remove("wide_specs").remove("tile_order_csv").apply()
        loadLayoutPrefs()
        selectedEditSpec = null
        lastGridKey = ""
        refreshPanel(forceBrightness = false)
    }

    private fun toggleTileSize(spec: String) {
        if (!wideTileSpecs.remove(spec)) wideTileSpecs.add(spec)
        localPrefs.edit().putStringSet("wide_specs", wideTileSpecs.toSet()).apply()
        lastGridKey = ""
        refreshPanel(forceBrightness = false)
    }

    private fun isWideTile(spec: String): Boolean = wideTileSpecs.any { it.equals(spec, ignoreCase = true) }

    private fun applyCustomOrder(tiles: List<LiveTileItem>): List<LiveTileItem> {
        if (customTileOrder.isEmpty()) return tiles
        val indexMap = customTileOrder.withIndex().associate { it.value to it.index }
        return tiles.sortedWith(compareBy { indexMap[it.spec] ?: Int.MAX_VALUE })
    }

    fun refreshPanel(forceBrightness: Boolean = false): Boolean {
        val config = ExpressiveConfig.current()
        val palette = M3DynamicPalette.resolve(context, config.themeMode)
        val rawTiles = OneUiTileBridge.getLiveTiles(context)
        if (rawTiles.isEmpty()) return false

        val tiles = applyCustomOrder(rawTiles)
        lastOrderedSpecs = tiles.map { it.spec }

        if (!isShown && !forceBrightness && lastGridKey.isNotEmpty()) return true
        val nowMinute = System.currentTimeMillis() / 60_000L
        if (nowMinute != lastClockMinute) {
            lastClockMinute = nowMinute
            val now = Date()
            clockView.text = clockFmt.format(now)
            dateView.text = dateFmt.format(now)
        }

        brightnessBar.updatePalette(palette, refreshBrightness = forceBrightness)
        mediaPlayerView.update(config.showMediaPlayer, palette)

        if (palette != lastPalette) {
            lastPalette = palette
            tileDrawables.clear()
            clockView.setTextColor(palette.onSurface)
            dateView.setTextColor(palette.onSurfaceVariant)

            listOf(editMoveLeftBtn, editMoveRightBtn, editResizeBtn, editResetBtn).forEach { btn ->
                btn.setTextColor(palette.onSurface)
                btn.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f * dp
                    setColor(palette.tileInactiveSurface)
                }
            }
            editDoneBtn.setTextColor(palette.onPrimary)
            editDoneBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * dp
                setColor(palette.primary)
            }

            footerPillText.setTextColor(palette.onSurface)
            footerChevron.setImageDrawable(MaterialSymbolsDrawable(M3Symbol.CHEVRON_RIGHT, palette.onSurfaceVariant))
            footerPillRow.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * dp
                setColor(palette.footerPillBg)
            }
            footerDotIcon.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.primary)
            }
            editPencilBtn.setImageDrawable(MaterialSymbolsDrawable(M3Symbol.EDIT, palette.onSurface))
            settingsBtn.setImageDrawable(MaterialSymbolsDrawable(M3Symbol.SETTINGS, palette.onSurface))
            settingsBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.tileInactiveSurface)
            }
            // Power button accented like Pixel reference 1000002443.jpg
            powerBtn.setImageDrawable(MaterialSymbolsDrawable(M3Symbol.POWER, palette.onPrimary))
            powerBtn.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.primary)
            }
        }

        refreshActiveAppsAsync()

        val pages = paginateTiles(tiles, maxSlotsPerPage = 16)
        totalPages = pages.size.coerceAtLeast(1)
        if (currentPage >= totalPages) currentPage = 0

        val measuredW = pagerScroll.width
        val pageWidthPx = if (measuredW > 100) measuredW else (resources.displayMetrics.widthPixels - (32 * dp).toInt()).coerceAtLeast(300)
        val gridKey = "${editMode}_${selectedEditSpec}_${palette.isDark}_" +
            tiles.joinToString(",") { "${it.spec}:${isWideTile(it.spec)}" }

        if (gridKey != lastGridKey || pagerPagesRow.childCount != totalPages) {
            lastGridKey = gridKey
            tileViewsBySpec.clear()
            pagerPagesRow.removeAllViews()
            pagerScroll.pageCount = totalPages
            pagerScroll.pageWidth = pageWidthPx

            pages.forEach { pageTiles ->
                val grid = GridLayout(context).apply {
                    columnCount = 4
                    layoutParams = LinearLayout.LayoutParams(pageWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                pageTiles.forEach { item ->
                    val v = if (isWideTile(item.spec)) {
                        buildWideTileView(item, palette, config)
                    } else {
                        buildCompactTileView(item, palette, config)
                    }
                    tileViewsBySpec[item.spec] = v
                    grid.addView(v)
                }
                pagerPagesRow.addView(grid)
            }
            updatePageDots(palette)
            pagerScroll.post { pagerScroll.scrollTo(currentPage * pageWidthPx, 0) }
        } else {
            tiles.forEach { item ->
                val v = tileViewsBySpec[item.spec] ?: return@forEach
                if (isWideTile(item.spec) && v is ViewGroup) {
                    updateWideTileView(v, item, palette, config)
                } else if (v is FrameLayout) {
                    updateCompactTileView(v, item, palette, config)
                }
            }
        }
        return true
    }

    private fun paginateTiles(tiles: List<LiveTileItem>, maxSlotsPerPage: Int): List<List<LiveTileItem>> {
        val pages = mutableListOf<List<LiveTileItem>>()
        var current = mutableListOf<LiveTileItem>()
        var slots = 0
        for (t in tiles) {
            val cost = if (isWideTile(t.spec)) 2 else 1
            if (slots + cost > maxSlotsPerPage && current.isNotEmpty()) {
                pages.add(current)
                current = mutableListOf()
                slots = 0
            }
            current.add(t)
            slots += cost
        }
        if (current.isNotEmpty()) pages.add(current)
        return pages
    }

    @Volatile
    private var lastAppsQueryUptimeMs: Long = 0L

    private fun refreshActiveAppsAsync() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAppsQueryUptimeMs < 3000L) return
        lastAppsQueryUptimeMs = now
        Api102Runtime.bgExecutor.execute {
            val count = queryUserForegroundAppsCount()
            mainHandler.post {
                if (!isAttachedToWindow) return@post
                if (count > 0) {
                    footerPillRow.visibility = View.VISIBLE
                    footerPillText.text = "$count активних"
                } else {
                    footerPillRow.visibility = View.INVISIBLE
                }
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == View.VISIBLE) {
            refreshPanel(forceBrightness = true)
        }
    }

    private fun queryUserForegroundAppsCount(): Int {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return 0
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val services = am.getRunningServices(80)
            services
                .filter { it.foreground }
                .map { it.service.packageName }
                .distinct()
                .count { pkg ->
                    if (pkg == "android" || pkg.startsWith("com.android.") ||
                        pkg.startsWith("com.samsung.") || pkg.startsWith("com.sec.") ||
                        pkg.startsWith("com.google.") || pkg.startsWith("com.osp.")
                    ) {
                        false
                    } else {
                        runCatching {
                            val info = pm.getApplicationInfo(pkg, 0)
                            val isUserApp = (info.flags and ApplicationInfo.FLAG_SYSTEM) == 0
                            val hasLauncher = pm.getLaunchIntentForPackage(pkg) != null
                            isUserApp && hasLauncher
                        }.getOrDefault(false)
                    }
                }
        }.getOrDefault(0)
    }

    private fun updatePageDots(palette: M3DynamicPalette) {
        pageIndicator.update(
            count = totalPages,
            activeIndex = currentPage,
            activeColor = palette.onSurface,
            inactiveColor = M3DynamicPalette.withAlpha(palette.onSurface, 0.35f)
        )
    }

    /**
     * Exact reference 1000002444.png 2x1 Tile:
     * - Inactive: full pill (36dp) with subtle circular icon disc on left
     * - Active: entire tile morphs to 22dp rounded rectangle filled with primary, clean icon + vector chevron
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun buildWideTileView(
        item: LiveTileItem,
        palette: M3DynamicPalette,
        config: ExpressiveConfig
    ): ViewGroup {
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt(), (10 * dp).toInt())
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = (72 * dp).toInt()
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 2, 2f)
                val m = (4 * dp).toInt()
                setMargins(m, m, m, m)
            }
        }

        val icon = ImageView(context).apply {
            tag = "icon"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams((38 * dp).toInt(), (38 * dp).toInt()).apply {
                marginEnd = (10 * dp).toInt()
            }
        }

        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(context).apply {
            tag = "title"
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = sansMedium
            includeFontPadding = false
        }
        val subtitle = TextView(context).apply {
            tag = "subtitle"
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = sansRegular
            includeFontPadding = false
            setPadding(0, (2 * dp).toInt(), 0, 0)
        }
        textCol.addView(title)
        textCol.addView(subtitle)

        val chevron = ImageView(context).apply {
            tag = "chevron"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (8 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams((30 * dp).toInt(), (38 * dp).toInt())
            setOnClickListener {
                if (editMode) {
                    selectOrToggleInEdit(item.spec)
                } else {
                    openQuickPicker(item)
                }
            }
        }

        pill.addView(icon)
        pill.addView(textCol)
        pill.addView(chevron)
        attachTileInteractions(pill, item, config, isWide = true)
        updateWideTileView(pill, item, palette, config)
        return pill
    }

    private fun updateWideTileView(
        pill: ViewGroup,
        item: LiveTileItem,
        palette: M3DynamicPalette,
        config: ExpressiveConfig,
        forceState: Int? = null
    ) {
        val effectiveState = forceState ?: item.state
        val isActive = effectiveState == 2
        val isSelected = editMode && selectedEditSpec == item.spec
        val prev = tileLastStates[item.spec]
        val animate = prev != null && prev != effectiveState
        tileLastStates[item.spec] = effectiveState

        val fill = if (isActive) palette.primary else palette.tileInactiveSurface
        val radius = if (isActive) (M3DesignTokens.CORNER_LARGE_INCREASED * dp) else (36f * dp)
        val key = "wide_${item.spec}"
        val drawable = tileDrawables.getOrPut(key) { ExpressiveTileDrawable(fill, radius) }
        drawable.morphTo(fill, radius, config.motionScheme, animate)

        if (isSelected) {
            pill.foreground = createSelectedResizeOverlay(radius, palette.onSurface)
        } else if (pill.foreground != null) {
            pill.foreground = null
        }

        if (pill.background == null) {
            val ripple = ColorStateList.valueOf(M3DynamicPalette.withAlpha(palette.onSurface, 0.14f))
            pill.background = RippleDrawable(ripple, drawable, drawable.rippleMaskDrawable)
        }

        val fg = if (isActive) palette.onPrimary else palette.onSurface
        val fgSub = if (isActive) M3DynamicPalette.withAlpha(palette.onPrimary, 0.80f) else palette.onSurfaceVariant

        val icon = pill.findViewWithTag<ImageView>("icon")
        if (icon.getTag(TAG_ICON_HASH) != item.iconHash) {
            icon.setTag(TAG_ICON_HASH, item.iconHash)
            icon.setImageDrawable(item.iconDrawable)
        }
        icon.imageTintList = ColorStateList.valueOf(fg)
        if (isActive) {
            if (icon.background != null) icon.background = null
        } else {
            val badge = (icon.background as? GradientDrawable) ?: GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                icon.background = this
            }
            badge.setColor(palette.tileBadgeInactive)
        }

        val title = pill.findViewWithTag<TextView>("title")
        val subtitle = pill.findViewWithTag<TextView>("subtitle")
        val chevron = pill.findViewWithTag<ImageView>("chevron")
        if (title.text != item.label) title.text = item.label
        title.setTextColor(fg)
        val chevDrawable = (chevron.drawable as? MaterialSymbolsDrawable)
            ?: MaterialSymbolsDrawable(M3Symbol.CHEVRON_RIGHT, fgSub).also { chevron.setImageDrawable(it) }
        chevDrawable.setIconColor(fgSub)

        if (item.secondaryLabel.isNotEmpty()) {
            subtitle.visibility = View.VISIBLE
            subtitle.text = item.secondaryLabel
            subtitle.setTextColor(fgSub)
        } else {
            subtitle.visibility = View.GONE
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildCompactTileView(
        item: LiveTileItem,
        palette: M3DynamicPalette,
        config: ExpressiveConfig
    ): FrameLayout {
        val cell = FrameLayout(context).apply {
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = (72 * dp).toInt()
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f)
                val m = (4 * dp).toInt()
                setMargins(m, m, m, m)
            }
        }
        val icon = ImageView(context).apply {
            tag = "icon"
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val pad = (22 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        cell.addView(icon)
        attachTileInteractions(cell, item, config, isWide = false)
        updateCompactTileView(cell, item, palette, config)
        return cell
    }

    private fun updateCompactTileView(
        cell: FrameLayout,
        item: LiveTileItem,
        palette: M3DynamicPalette,
        config: ExpressiveConfig,
        forceState: Int? = null
    ) {
        val effectiveState = forceState ?: item.state
        val isActive = effectiveState == 2
        val isSelected = editMode && selectedEditSpec == item.spec
        val prev = tileLastStates[item.spec]
        val animate = prev != null && prev != effectiveState
        tileLastStates[item.spec] = effectiveState

        val fill = if (isActive) palette.primary else palette.tileInactiveSurface
        val radius = if (isActive) (M3DesignTokens.CORNER_LARGE_INCREASED * dp) else (36f * dp)
        val key = "compact_${item.spec}"
        val drawable = tileDrawables.getOrPut(key) { ExpressiveTileDrawable(fill, radius) }
        drawable.morphTo(fill, radius, config.motionScheme, animate)

        if (isSelected) {
            cell.foreground = createSelectedResizeOverlay(radius, palette.onSurface)
        } else if (cell.foreground != null) {
            cell.foreground = null
        }

        if (cell.background == null) {
            val ripple = ColorStateList.valueOf(M3DynamicPalette.withAlpha(palette.onSurface, 0.14f))
            cell.background = RippleDrawable(ripple, drawable, drawable.rippleMaskDrawable)
        }

        val icon = cell.findViewWithTag<ImageView>("icon")
        if (icon.getTag(TAG_ICON_HASH) != item.iconHash) {
            icon.setTag(TAG_ICON_HASH, item.iconHash)
            icon.setImageDrawable(item.iconDrawable)
        }
        icon.imageTintList = ColorStateList.valueOf(if (isActive) palette.onPrimary else palette.onSurface)
    }

    private fun selectOrToggleInEdit(spec: String) {
        if (selectedEditSpec == spec) {
            // Second tap on selected tile (or its right resize handle) toggles 1x1 <-> 2x1
            toggleTileSize(spec)
        } else {
            selectedEditSpec = spec
            lastGridKey = ""
            refreshPanel(forceBrightness = false)
        }
    }

    /** Draws Pixel-style selection border + vertical resize handle pill on the right edge. */
    private fun createSelectedResizeOverlay(cornerRadiusPx: Float, strokeTint: Int): Drawable = object : Drawable() {
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeTint
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * dp
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = strokeTint
            style = Paint.Style.FILL
        }
        private val rect = RectF()
        private val handleRect = RectF()
        override fun draw(canvas: Canvas) {
            val inset = 1.5f * dp
            rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, borderPaint)
            val hw = 4f * dp
            val hh = 24f * dp
            val cy = bounds.centerY().toFloat()
            handleRect.set(bounds.right - hw - 3f * dp, cy - hh / 2f, bounds.right - 3f * dp, cy + hh / 2f)
            canvas.drawRoundRect(handleRect, hw / 2f, hw / 2f, handlePaint)
        }
        override fun setAlpha(alpha: Int) { borderPaint.alpha = alpha; handlePaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { borderPaint.colorFilter = cf; handlePaint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private fun openQuickPicker(item: LiveTileItem) {
        val spec = item.spec.lowercase()
        when {
            spec.contains("wifi") || spec.contains("mobiledata") -> {
                runCatching {
                    context.startActivity(
                        Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }.onFailure {
                    OneUiTileBridge.invokeTileLongClick(item.rawTile)
                }
            }
            spec.contains("bluetooth") -> {
                if (!OneUiTileBridge.invokeTileSecondaryClick(item.rawTile)) {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
            else -> {
                if (!OneUiTileBridge.invokeTileSecondaryClick(item.rawTile)) {
                    OneUiTileBridge.invokeTileLongClick(item.rawTile)
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachTileInteractions(
        view: View,
        item: LiveTileItem,
        config: ExpressiveConfig,
        isWide: Boolean
    ) {
        view.setOnClickListener {
            if (config.hapticFeedback) {
                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            if (editMode) {
                selectOrToggleInEdit(item.spec)
                return@setOnClickListener
            }

            val current = tileLastStates[item.spec] ?: item.state
            val optimisticNext = if (current == 2) 1 else 2
            val palette = lastPalette ?: M3DynamicPalette.resolve(context, ExpressiveConfig.current().themeMode)
            if (isWide && view is ViewGroup) {
                updateWideTileView(view, item, palette, ExpressiveConfig.current(), forceState = optimisticNext)
            } else if (view is FrameLayout) {
                updateCompactTileView(view, item, palette, ExpressiveConfig.current(), forceState = optimisticNext)
            }

            OneUiTileBridge.invokeTileClick(item.rawTile)
            mainHandler.postDelayed({ refreshPanel(forceBrightness = false) }, 180L)
            mainHandler.postDelayed({ refreshPanel(forceBrightness = false) }, 500L)
        }
        view.setOnLongClickListener { v ->
            if (editMode) {
                // Native Android Drag & Drop reordering (press & hold to drag tile to any slot)
                selectedEditSpec = item.spec
                val clip = android.content.ClipData.newPlainText("qs_tile", item.spec)
                val shadow = View.DragShadowBuilder(v)
                v.startDragAndDrop(clip, shadow, item.spec, 0)
            } else {
                openQuickPicker(item)
            }
            true
        }
        view.setOnDragListener { _, event ->
            if (!editMode) return@setOnDragListener false
            when (event.action) {
                android.view.DragEvent.ACTION_DRAG_STARTED -> true
                android.view.DragEvent.ACTION_DROP -> {
                    val draggedSpec = event.localState as? String ?: return@setOnDragListener false
                    if (draggedSpec != item.spec) {
                        moveTileToTarget(draggedSpec, item.spec)
                    }
                    true
                }
                else -> true
            }
        }
        view.setOnTouchListener { v, event ->
            val live = ExpressiveConfig.current()
            if (live.springPhysics) {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN ->
                        ExpressiveMotionEngine.animateScaleSpring(v, 0.93f, live.motionScheme)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        ExpressiveMotionEngine.animateScaleSpring(v, 1.0f, live.motionScheme)
                }
            }
            false
        }
    }

    private inner class SnapHorizontalPager(context: Context) : HorizontalScrollView(context) {
        var pageCount: Int = 1
        var pageWidth: Int = 1000
        var onPageSelected: ((Int) -> Unit)? = null

        private var startX = 0f
        private var startY = 0f
        private var dragStartPage = 0
        private var isHorizontalDrag = false
        private var velocityTracker: VelocityTracker? = null
        private val minFlingVelocityPx = 300f * resources.displayMetrics.density
        private val maxFlingVelocityPx = ViewConfiguration.get(context).scaledMaximumFlingVelocity.toFloat()

        private var snapSpring: SpringAnimation? = null

        // Disable HorizontalScrollView's built-in OverScroller fling so it NEVER fights our spring snap
        override fun fling(velocityX: Int) {
            // Handled cleanly by SpringAnimation in onTouchEvent
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 100 && w != pageWidth) {
                pageWidth = w
                for (i in 0 until pagerPagesRow.childCount) {
                    val child = pagerPagesRow.getChildAt(i)
                    val lp = child.layoutParams
                    if (lp != null && lp.width != w) {
                        lp.width = w
                        child.layoutParams = lp
                    }
                }
                post { scrollTo(currentPage * pageWidth, 0) }
            }
        }

        private fun cancelSnapSpring() {
            snapSpring?.let { if (it.isRunning) it.cancel() }
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (pageCount <= 1) return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelSnapSpring()
                    startX = ev.x
                    startY = ev.y
                    dragStartPage = currentPage
                    isHorizontalDrag = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = abs(ev.x - startX)
                    val dy = abs(ev.y - startY)
                    if (dx > touchSlop && dx > dy * 1.15f) {
                        isHorizontalDrag = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return super.onInterceptTouchEvent(ev) || true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isHorizontalDrag = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
            }
            return super.onInterceptTouchEvent(ev)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (pageCount <= 1) return false
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain()
            }
            velocityTracker?.addMovement(ev)

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cancelSnapSpring()
                    startX = ev.x
                    dragStartPage = currentPage
                }
                MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }

            val handled = super.onTouchEvent(ev)

            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                parent?.requestDisallowInterceptTouchEvent(false)
                var vx = 0f
                velocityTracker?.let { vt ->
                    vt.computeCurrentVelocity(1000, maxFlingVelocityPx)
                    vx = vt.xVelocity
                    vt.recycle()
                }
                velocityTracker = null
                isHorizontalDrag = false

                if (pageWidth > 0 && pageCount > 1) {
                    val targetPage = when {
                        abs(vx) > minFlingVelocityPx -> {
                            val dir = if (vx < 0f) 1 else -1
                            (dragStartPage + dir).coerceIn(0, pageCount - 1)
                        }
                        else -> {
                            (scrollX.toFloat() / pageWidth.toFloat()).roundToInt()
                                .coerceIn(0, pageCount - 1)
                        }
                    }
                    snapToPage(targetPage, vx)
                    onPageSelected?.invoke(targetPage)
                }
            }
            return handled
        }

        fun snapToPage(page: Int, flingVelocityX: Float = 0f) {
            if (pageWidth <= 0) return
            val targetX = (page.coerceIn(0, (pageCount - 1).coerceAtLeast(0)) * pageWidth).toFloat()
            val anim = snapSpring ?: SpringAnimation(this, SCROLL_X_PROP, targetX).apply {
                spring = SpringForce(targetX).apply {
                    stiffness = M3DesignTokens.PAGER_SPRING_STIFFNESS
                    dampingRatio = M3DesignTokens.PAGER_SPRING_DAMPING
                }
                minimumVisibleChange = 1f
                snapSpring = this
            }
            anim.cancel()
            anim.setStartValue(scrollX.toFloat())
            anim.setStartVelocity((-flingVelocityX).coerceIn(-4500f, 4500f))
            anim.animateToFinalPosition(targetX)
        }
    }

    private class ExpressivePageIndicatorView(context: Context) : View(context) {
        private val d = resources.displayMetrics.density
        private var count = 1
        private var activeIndex = 0
        private var activeColor = 0xFFFFFFFF.toInt()
        private var inactiveColor = 0x55FFFFFF
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pillRect = RectF()

        fun update(count: Int, activeIndex: Int, activeColor: Int, inactiveColor: Int) {
            val changed = this.count != count || this.activeIndex != activeIndex ||
                this.activeColor != activeColor || this.inactiveColor != inactiveColor
            if (!changed) return
            val sizeChanged = this.count != count
            this.count = count.coerceAtLeast(1)
            this.activeIndex = activeIndex.coerceIn(0, this.count - 1)
            this.activeColor = activeColor
            this.inactiveColor = inactiveColor
            if (sizeChanged) requestLayout() else invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val activeW = 16f * d
            val dotW = 6f * d
            val gap = 6f * d
            val hPad = 24f * d
            val totalW = if (count <= 1) (dotW + hPad * 2f)
            else (activeW + (count - 1) * dotW + (count - 1) * gap + hPad * 2f)
            val desiredH = (36f * d).toInt()
            setMeasuredDimension(
                resolveSize(totalW.toInt(), widthMeasureSpec),
                resolveSize(desiredH, heightMeasureSpec)
            )
        }

        override fun onDraw(canvas: Canvas) {
            if (count <= 0) return
            val activeW = 16f * d
            val dotW = 6f * d
            val dotH = 6f * d
            val gap = 6f * d
            val contentW = activeW + (count - 1) * dotW + (count - 1) * gap
            var x = (width - contentW) / 2f
            val cy = height / 2f
            val r = dotH / 2f
            for (i in 0 until count) {
                val w = if (i == activeIndex) activeW else dotW
                paint.color = if (i == activeIndex) activeColor else inactiveColor
                pillRect.set(x, cy - r, x + w, cy + r)
                canvas.drawRoundRect(pillRect, r, r, paint)
                x += w + gap
            }
        }
    }

    companion object {
        private const val TAG_ICON_HASH = 0x51A0E101
        private val SCROLL_X_PROP = object : FloatPropertyCompat<HorizontalScrollView>("scrollX") {
            override fun getValue(v: HorizontalScrollView): Float = v.scrollX.toFloat()
            override fun setValue(v: HorizontalScrollView, value: Float) {
                v.scrollTo(value.roundToInt(), 0)
            }
        }
    }
}
