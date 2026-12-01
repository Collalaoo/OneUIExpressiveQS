package ua.oneui.expressiveqs.design

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import ua.oneui.expressiveqs.xposed.Api102Runtime
import kotlin.math.abs

/**
 * Event-driven, zero-lag Pixel M3 Expressive Media Player (v4.1):
 * - Uses MediaSessionManager.OnActiveSessionsChangedListener + MediaController.Callback (ZERO 800ms polling).
 * - Decodes & scales album art ONCE per trackKey on bgExecutor (ZERO repeated Binder Bitmap unparceling).
 * - Extrapolates live timeline with pure local math (ZERO Binder IPC on the main UI thread).
 * - Caches Bezier wave Path and immediately halts tick timer when shade is hidden.
 */
class PixelMediaPlayerView(context: Context) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sansMedium = Typeface.create(Typeface.SANS_SERIF, 500, false)
    private val sansRegular = Typeface.create(Typeface.SANS_SERIF, 400, false)

    private val outputChip = TextView(context)
    private val titleView = TextView(context)
    private val artistView = TextView(context)
    private val playPauseBtn = ImageView(context)
    private val prevBtn = ImageView(context)
    private val nextBtn = ImageView(context)
    private val squigglyBar = SquigglySeekBar(context)

    private val scrimDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x99121418.toInt(), 0xCC121418.toInt())
    )
    private val playPauseBg = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE }
    private val playDrawable = MaterialSymbolsDrawable(M3Symbol.PLAY_ARROW, Color.WHITE)
    private val pauseDrawable = MaterialSymbolsDrawable(M3Symbol.PAUSE, Color.WHITE)

    private val mediaSessionManager: MediaSessionManager? = runCatching {
        context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
    }.getOrNull()

    private var activeController: MediaController? = null
    private var sessionsListenerRegistered = false
    private var showEnabled = true
    private var currentPalette = M3DynamicPalette.resolve(context, ua.oneui.expressiveqs.config.ExpressiveConfig.current().themeMode)

    // Cached playback primitives — ZERO Binder IPC during ticks!
    private var cachedBasePosMs: Long = 0L
    private var cachedUpdateTimeMs: Long = 0L
    private var cachedSpeed: Float = 1f
    private var cachedDurationMs: Long = 1L
    private var cachedIsPlaying: Boolean = false
    private var lastIsPlayingUi: Boolean? = null
    private var lastTrackKey: String = ""
    private var isTicking: Boolean = false

    var onRequestCollapseShade: (() -> Unit)? = null

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            applyPlaybackStateUi(state)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            applyMetadataUi(metadata)
        }

        override fun onSessionDestroyed() {
            detachController()
            refreshActiveSessionAsync()
        }
    }

    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        mainHandler.post {
            if (!isAttachedToWindow) return@post
            bindBestController(controllers)
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || windowVisibility != View.VISIBLE || !cachedIsPlaying) {
                isTicking = false
                return
            }
            if (!squigglyBar.isDragging && cachedDurationMs > 1L) {
                val livePos = computeLocalPositionMs()
                squigglyBar.updateState(livePos.toFloat() / cachedDurationMs.toFloat(), true)
            }
            mainHandler.postDelayed(this, 500L)
        }
    }

    init {
        clipToOutline = true
        visibility = View.GONE
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, M3DesignTokens.CORNER_EXTRA_LARGE * dp)
            }
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = (16 * dp).toInt()
            val vPad = (12 * dp).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (4 * dp).toInt() }
        }
        outputChip.apply {
            text = "Динамік"
            textSize = 11.5f
            typeface = sansMedium
            setTextColor(Color.WHITE)
            setPadding((10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * dp
                setColor(0x44FFFFFF)
            }
            setOnClickListener {
                onRequestCollapseShade?.invoke()
                val intent = Intent(Settings.ACTION_SOUND_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                runCatching {
                    PendingIntent.getActivity(context, 103, intent, PendingIntent.FLAG_IMMUTABLE).send()
                }.onFailure {
                    runCatching { context.startActivity(intent) }
                }
            }
        }
        topRow.addView(outputChip)
        root.addView(topRow)

        val midRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val textCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (12 * dp).toInt()
            }
        }
        titleView.apply {
            textSize = 15.5f
            typeface = sansMedium
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        artistView.apply {
            textSize = 13f
            typeface = sansRegular
            setTextColor(0xD9FFFFFF.toInt())
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        textCol.addView(titleView)
        textCol.addView(artistView)

        playPauseBtn.apply {
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            val s = (48 * dp).toInt()
            val padPx = (11 * dp).toInt()
            setPadding(padPx, padPx, padPx, padPx)
            layoutParams = LinearLayout.LayoutParams(s, s)
            background = playPauseBg
            setOnClickListener {
                val c = activeController ?: return@setOnClickListener
                if (cachedIsPlaying) {
                    c.transportControls.pause()
                } else {
                    c.transportControls.play()
                }
            }
        }
        midRow.addView(textCol)
        midRow.addView(playPauseBtn)
        root.addView(midRow)

        val bottomRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (34 * dp).toInt()
            ).apply { topMargin = (6 * dp).toInt() }
        }
        prevBtn.apply {
            val pad = (6 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setImageDrawable(MaterialSymbolsDrawable(M3Symbol.SKIP_PREVIOUS, Color.WHITE))
            layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt())
            setOnClickListener { activeController?.transportControls?.skipToPrevious() }
        }
        squigglyBar.apply {
            layoutParams = LinearLayout.LayoutParams(0, (24 * dp).toInt(), 1f).apply {
                marginStart = (8 * dp).toInt()
                marginEnd = (8 * dp).toInt()
            }
            onSeek = { fraction ->
                val c = activeController
                if (c != null && cachedDurationMs > 1L) {
                    val targetMs = (cachedDurationMs * fraction).toLong()
                    cachedBasePosMs = targetMs
                    cachedUpdateTimeMs = SystemClock.elapsedRealtime()
                    c.transportControls.seekTo(targetMs)
                }
            }
        }
        nextBtn.apply {
            val pad = (6 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            setImageDrawable(MaterialSymbolsDrawable(M3Symbol.SKIP_NEXT, Color.WHITE))
            layoutParams = LinearLayout.LayoutParams((34 * dp).toInt(), (34 * dp).toInt())
            setOnClickListener { activeController?.transportControls?.skipToNext() }
        }
        bottomRow.addView(prevBtn)
        bottomRow.addView(squigglyBar)
        bottomRow.addView(nextBtn)
        root.addView(bottomRow)

        addView(root)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerSessionsListener()
        refreshActiveSessionAsync()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != View.VISIBLE) {
            stopTicking()
        } else {
            if (activeController == null && showEnabled) {
                refreshActiveSessionAsync()
            } else if (cachedIsPlaying) {
                startTicking()
            }
        }
    }

    override fun onDetachedFromWindow() {
        stopTicking()
        unregisterSessionsListener()
        detachController()
        super.onDetachedFromWindow()
    }

    private fun registerSessionsListener() {
        if (sessionsListenerRegistered) return
        val msm = mediaSessionManager ?: return
        runCatching {
            msm.addOnActiveSessionsChangedListener(sessionsChangedListener, null, mainHandler)
            sessionsListenerRegistered = true
        }
    }

    private fun unregisterSessionsListener() {
        if (!sessionsListenerRegistered) return
        val msm = mediaSessionManager ?: return
        runCatching { msm.removeOnActiveSessionsChangedListener(sessionsChangedListener) }
        sessionsListenerRegistered = false
    }

    private fun detachController() {
        activeController?.let { c ->
            runCatching { c.unregisterCallback(controllerCallback) }
        }
        activeController = null
    }

    private fun refreshActiveSessionAsync() {
        if (!showEnabled) return
        Api102Runtime.bgExecutor.execute {
            val sessions = runCatching { mediaSessionManager?.getActiveSessions(null) }.getOrNull()
            mainHandler.post {
                if (!isAttachedToWindow) return@post
                bindBestController(sessions)
            }
        }
    }

    private fun bindBestController(sessions: List<MediaController>?) {
        if (!showEnabled || sessions.isNullOrEmpty()) {
            detachController()
            visibility = View.GONE
            stopTicking()
            return
        }
        val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.metadata != null }
            ?: sessions.first()

        if (activeController?.sessionToken != best.sessionToken) {
            detachController()
            activeController = best
            runCatching { best.registerCallback(controllerCallback, mainHandler) }
            Api102Runtime.bgExecutor.execute {
                val meta = runCatching { best.metadata }.getOrNull()
                val pb = runCatching { best.playbackState }.getOrNull()
                mainHandler.post {
                    if (!isAttachedToWindow || activeController?.sessionToken != best.sessionToken) return@post
                    applyMetadataUi(meta)
                    applyPlaybackStateUi(pb)
                }
            }
        }
    }

    fun update(show: Boolean, palette: M3DynamicPalette) {
        val paletteChanged = currentPalette != palette
        currentPalette = palette
        if (showEnabled != show) {
            showEnabled = show
            if (!show) {
                visibility = View.GONE
                stopTicking()
                return
            } else {
                refreshActiveSessionAsync()
            }
        }
        if (paletteChanged) {
            updatePlayPauseButtonStyle(cachedIsPlaying, force = true)
            if (lastTrackKey.isEmpty() || background !is LayerDrawable) {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = M3DesignTokens.CORNER_EXTRA_LARGE * dp
                    setColor(currentPalette.mediaCardBg)
                }
            }
        }
    }

    private fun applyMetadataUi(meta: MediaMetadata?) {
        if (!showEnabled || meta == null) {
            if (activeController == null) {
                visibility = View.GONE
                stopTicking()
            }
            return
        }
        val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        if (title.isNullOrBlank()) {
            visibility = View.GONE
            stopTicking()
            return
        }
        val artist = meta.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""
        cachedDurationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(1L)

        visibility = View.VISIBLE
        if (titleView.text != title) titleView.text = title
        if (artistView.text != artist) artistView.text = artist

        val trackKey = "$title|$artist"
        if (trackKey != lastTrackKey) {
            lastTrackKey = trackKey
            // Decode & downscale album art ONCE per track on bgExecutor (zero repeated Binder bitmap copies!)
            Api102Runtime.bgExecutor.execute {
                val rawArt: Bitmap? = runCatching {
                    meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                        ?: meta.getBitmap(MediaMetadata.METADATA_KEY_ART)
                }.getOrNull()
                val scaled = if (rawArt != null) {
                    runCatching { Bitmap.createScaledBitmap(rawArt, 128, 128, true) }.getOrNull()
                } else {
                    null
                }
                mainHandler.post {
                    if (!isAttachedToWindow || lastTrackKey != trackKey) return@post
                    if (scaled != null) {
                        val bmpDrawable = BitmapDrawable(resources, scaled).apply { gravity = Gravity.FILL }
                        background = LayerDrawable(arrayOf(bmpDrawable, scrimDrawable))
                    } else {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = M3DesignTokens.CORNER_EXTRA_LARGE * dp
                            setColor(currentPalette.mediaCardBg)
                        }
                    }
                }
            }
        }
    }

    private fun applyPlaybackStateUi(pb: PlaybackState?) {
        if (pb == null) {
            cachedIsPlaying = false
            updatePlayPauseButtonStyle(false, force = false)
            stopTicking()
            return
        }
        cachedIsPlaying = pb.state == PlaybackState.STATE_PLAYING
        cachedBasePosMs = pb.position.coerceAtLeast(0L)
        cachedUpdateTimeMs = if (pb.lastPositionUpdateTime > 0L) pb.lastPositionUpdateTime else SystemClock.elapsedRealtime()
        cachedSpeed = if (pb.playbackSpeed > 0f) pb.playbackSpeed else 1f

        updatePlayPauseButtonStyle(cachedIsPlaying, force = false)
        if (!squigglyBar.isDragging && cachedDurationMs > 1L) {
            val pos = computeLocalPositionMs()
            squigglyBar.updateState(pos.toFloat() / cachedDurationMs.toFloat(), cachedIsPlaying)
        }
        if (cachedIsPlaying && windowVisibility == View.VISIBLE) {
            startTicking()
        } else {
            stopTicking()
        }
    }

    private fun updatePlayPauseButtonStyle(playing: Boolean, force: Boolean) {
        if (!force && lastIsPlayingUi == playing) return
        lastIsPlayingUi = playing
        playDrawable.setIconColor(currentPalette.onPrimary)
        pauseDrawable.setIconColor(currentPalette.onPrimary)
        playPauseBtn.setImageDrawable(if (playing) pauseDrawable else playDrawable)
        playPauseBg.cornerRadius = (if (playing) M3DesignTokens.CORNER_LARGE else 24f) * dp
        playPauseBg.setColor(currentPalette.primary)
        playPauseBtn.invalidate()
    }

    private fun computeLocalPositionMs(): Long {
        var pos = cachedBasePosMs
        if (cachedIsPlaying && cachedUpdateTimeMs > 0L) {
            val elapsed = (SystemClock.elapsedRealtime() - cachedUpdateTimeMs).coerceAtLeast(0L)
            pos += (elapsed * cachedSpeed).toLong()
        }
        return pos.coerceIn(0L, cachedDurationMs)
    }

    private fun startTicking() {
        if (!isTicking && isAttachedToWindow && windowVisibility == View.VISIBLE) {
            isTicking = true
            mainHandler.postDelayed(tickRunnable, 500L)
        }
    }

    private fun stopTicking() {
        if (isTicking) {
            mainHandler.removeCallbacks(tickRunnable)
            isTicking = false
        }
    }

    /**
     * Smooth quadratic Bezier wave seekbar with cached Path (rebuilt only when progress/state/width changes).
     */
    private class SquigglySeekBar(context: Context) : View(context) {
        private val dp = resources.displayMetrics.density
        private var progress = 0.0f
        private var playing = false
        private var pathDirty = true
        var isDragging = false
            private set
        var onSeek: ((Float) -> Unit)? = null

        private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.6f * dp
        }
        private val inactivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x66FFFFFF; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeWidth = 2.6f * dp
        }
        private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val wavePath = Path()
        private val thumbRect = RectF()

        fun updateState(fraction: Float, isPlaying: Boolean) {
            val f = fraction.coerceIn(0f, 1f)
            if (abs(f - progress) < 0.002f && playing == isPlaying) return
            progress = f
            playing = isPlaying
            pathDirty = true
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            pathDirty = true
        }

        private fun rebuildWavePath(w: Float, h: Float, splitX: Float) {
            val cy = h / 2f
            wavePath.reset()
            wavePath.moveTo(0f, cy)
            if (playing && splitX > 12f * dp) {
                val halfWave = 9f * dp
                val amp = 3.2f * dp
                var x = 0f
                var up = true
                while (x + halfWave <= splitX) {
                    val midX = x + halfWave / 2f
                    val ctrlY = if (up) cy - amp else cy + amp
                    wavePath.quadTo(midX, ctrlY, x + halfWave, cy)
                    x += halfWave
                    up = !up
                }
                if (x < splitX) {
                    wavePath.lineTo(splitX, cy)
                }
            } else {
                wavePath.lineTo(splitX, cy)
            }
            pathDirty = false
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h / 2f
            val splitX = (w * progress).coerceIn(4f * dp, w - 4f * dp)

            if (pathDirty) {
                rebuildWavePath(w, h, splitX)
            }
            canvas.drawPath(wavePath, activePaint)

            if (splitX + 6f * dp < w) {
                canvas.drawLine(splitX + 6f * dp, cy, w, cy, inactivePaint)
            }

            val tw = 3.2f * dp; val th = 13f * dp
            thumbRect.set(splitX - tw / 2f, cy - th / 2f, splitX + tw / 2f, cy + th / 2f)
            canvas.drawRoundRect(thumbRect, tw / 2f, tw / 2f, thumbPaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    if (width > 0) {
                        progress = (event.x / width.toFloat()).coerceIn(0f, 1f)
                        pathDirty = true
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (width > 0) {
                        progress = (event.x / width.toFloat()).coerceIn(0f, 1f)
                        pathDirty = true
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (width > 0) {
                        progress = (event.x / width.toFloat()).coerceIn(0f, 1f)
                        pathDirty = true
                        onSeek?.invoke(progress)
                        invalidate()
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
