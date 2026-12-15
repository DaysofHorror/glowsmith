package com.bedroomcode.glowsmith

import android.animation.ValueAnimator
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

/** What we know about the notification behind a glow (for the peek card). */
data class NotifInfo(
    val pkg: String,
    val key: String?,          // null = demo / preview, nothing to clear
    val appLabel: String,
    val title: String,
    val text: String,
    val contentIntent: PendingIntent?,
    val autoCancel: Boolean
)

/**
 * Draws the edge light. Each glow is its own small window stuck to the left or
 * right edge, one third of the screen tall. Tap it to peek, swipe along it to clear.
 */
object GlowOverlay {

    private class Active(
        val view: GlowView,
        val animator: ValueAnimator,
        val info: NotifInfo?,
        val color: Int,
        val zone: Zone,
        val side: Side
    )

    private class Peek(val root: View, val glowKey: String)

    private val main = Handler(Looper.getMainLooper())
    private val active = HashMap<String, Active>()
    private var windowContext: Context? = null
    private var peek: Peek? = null
    private var peekClosedAt = 0L
    private var peekClosedKey: String? = null

    fun canDraw(c: Context): Boolean = Settings.canDrawOverlays(c)

    /** Light up the edge. Safe to call from any thread. */
    fun show(c: Context, glow: AppGlow, info: NotifInfo?) {
        val app = c.applicationContext
        main.post {
            when (glow.side) {
                Side.LEFT -> showOne(app, glow, Side.LEFT, info)
                Side.RIGHT -> showOne(app, glow, Side.RIGHT, info)
                Side.BOTH -> {
                    showOne(app, glow, Side.LEFT, info)
                    showOne(app, glow, Side.RIGHT, info)
                }
            }
        }
    }

    /** Turn off any glow (and peek) that belongs to this app. */
    fun hidePackage(pkg: String) {
        main.post {
            active.filterValues { it.info?.pkg == pkg }.keys.toList().forEach { remove(it) }
        }
    }

    /** Turn off glows for one exact notification. */
    fun hideKey(notifKey: String) {
        main.post {
            active.filterValues { it.info?.key == notifKey }.keys.toList().forEach { remove(it) }
        }
    }

    fun hideAll() {
        main.post {
            active.keys.toList().forEach { remove(it) }
            closePeek()
        }
    }

    private fun wmContext(app: Context): Context {
        windowContext?.let { return it }
        val dm = app.getSystemService(DisplayManager::class.java)
        val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val ctx = app.createWindowContext(
            display,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            null
        )
        windowContext = ctx
        return ctx
    }

    private fun showOne(app: Context, glow: AppGlow, side: Side, info: NotifInfo?) {
        if (!canDraw(app)) return
        val key = "${side.name}-${glow.zone.name}"
        remove(key) // newest notification wins this spot

        val ctx = wmContext(app)
        val wm = ctx.getSystemService(WindowManager::class.java)
        val bounds = wm.maximumWindowMetrics.bounds
        val screenH = bounds.height()
        val density = ctx.resources.displayMetrics.density

        val thickPx = (Prefs.thicknessDp(app) * density)
        val winW = (thickPx * 3.2f).toInt().coerceAtLeast((24 * density).toInt())
        val winH = screenH / 3

        val touchable = info != null && Prefs.peekOn(app)

        val view = GlowView(ctx, glow.color, side == Side.LEFT, thickPx)
        view.alpha = 0f
        if (touchable) {
            view.onTap = { onGlowTapped(app, key) }
            view.onSwipe = { onGlowSwiped(key) }
        }

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        if (!touchable) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

        val lp = WindowManager.LayoutParams(
            winW,
            winH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or (if (side == Side.LEFT) Gravity.LEFT else Gravity.RIGHT)
        lp.x = 0
        lp.y = glow.zone.ordinal * winH
        lp.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.fitInsetsTypes = 0 // measure from the true top of the screen
        lp.title = "Glowsmith edge"

        try {
            wm.addView(view, lp)
        } catch (e: Exception) {
            return
        }

        val totalMs = Prefs.durationSec(app) * 1000L
        val period = Prefs.pulsePeriodMs(app).toDouble()
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = totalMs
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { a ->
            val t = a.currentPlayTime.toDouble()
            val fadeIn = min(1.0, t / 220.0)
            val fadeOut = min(1.0, (totalMs - t) / 450.0).coerceAtLeast(0.0)
            val pulse = 0.5 + 0.5 * cos(2.0 * PI * t / period) // starts bright
            val level = fadeIn * fadeOut * (0.30 + 0.70 * pulse)
            view.alpha = level.toFloat()
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                val cur = active[key]
                // Keep the glow alive while its peek card is open
                if (cur != null && cur.animator === animation && peek?.glowKey != key) remove(key)
            }
        })
        active[key] = Active(view, anim, info, glow.color, glow.zone, side)
        anim.start()
    }

    private fun remove(key: String) {
        val a = active.remove(key) ?: return
        a.animator.removeAllListeners()
        a.animator.cancel()
        try {
            val wm = a.view.context.getSystemService(WindowManager::class.java)
            wm.removeViewImmediate(a.view)
        } catch (_: Exception) {
        }
        if (peek?.glowKey == key) closePeek()
    }

    // ------------------------------------------------------------------
    // Gestures
    // ------------------------------------------------------------------

    private fun onGlowTapped(app: Context, key: String) {
        // Tapping the glow while its card is open closes it (the outside-touch
        // already closed it a moment ago, so don't immediately reopen).
        if (peekClosedKey == key && SystemClock.uptimeMillis() - peekClosedAt < 350) return
        if (peek?.glowKey == key) {
            closePeek()
            return
        }
        val a = active[key] ?: return
        val info = a.info ?: return
        openPeek(app, key, a, info)
    }

    private fun onGlowSwiped(key: String) {
        val a = active[key] ?: return
        clearNotification(a.info)
    }

    /** Dismiss the real notification (if any) and every glow that belongs to it. */
    private fun clearNotification(info: NotifInfo?) {
        if (info == null) return
        val nk = info.key
        if (nk != null) {
            try {
                GlowListenerService.instance?.cancelNotification(nk)
            } catch (_: Exception) {
            }
            active.filterValues { it.info?.key == nk }.keys.toList().forEach { remove(it) }
        } else {
            // demo glow: just turn off glows showing this demo
            active.filterValues { it.info === info }.keys.toList().forEach { remove(it) }
        }
        closePeek()
    }

    // ------------------------------------------------------------------
    // Peek card
    // ------------------------------------------------------------------

    private fun openPeek(app: Context, glowKey: String, a: Active, info: NotifInfo) {
        closePeek()
        val ctx = wmContext(app)
        val wm = ctx.getSystemService(WindowManager::class.java)
        val bounds = wm.maximumWindowMetrics.bounds
        val screenW = bounds.width()
        val screenH = bounds.height()
        val margin = Ui.dp(ctx, 16)
        val cardW = screenW - margin * 2

        val card = buildCard(ctx, a.color, info,
            onOpen = { openNotification(ctx, info) },
            onClear = { clearNotification(info) },
            onClose = { closePeek() }
        )

        // Measure to centre the card on its third of the screen
        card.measure(
            View.MeasureSpec.makeMeasureSpec(cardW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val cardH = card.measuredHeight
        val third = screenH / 3
        val centreY = a.zone.ordinal * third + third / 2
        val minY = Ui.dp(ctx, 48)
        val maxY = (screenH - cardH - Ui.dp(ctx, 48)).coerceAtLeast(minY)
        val y = (centreY - cardH / 2).coerceIn(minY, maxY)

        val lp = WindowManager.LayoutParams(
            cardW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        lp.y = y
        lp.fitInsetsTypes = 0
        lp.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.title = "Glowsmith peek"

        // Touch anywhere else closes the card
        card.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                closePeek()
                true
            } else false
        }

        try {
            wm.addView(card, lp)
        } catch (e: Exception) {
            return
        }
        peek = Peek(card, glowKey)

        // Slide in from the glowing edge
        val fromLeft = a.side == Side.LEFT
        card.alpha = 0f
        card.translationX = (if (fromLeft) -1 else 1) * cardW * 0.25f
        card.animate().alpha(1f).translationX(0f).setDuration(220)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    private fun closePeek() {
        val p = peek ?: return
        peek = null
        peekClosedAt = SystemClock.uptimeMillis()
        peekClosedKey = p.glowKey
        try {
            val wm = p.root.context.getSystemService(WindowManager::class.java)
            wm.removeViewImmediate(p.root)
        } catch (_: Exception) {
        }
        // If the glow already finished while the card was open, tidy it up now
        val a = active[p.glowKey]
        if (a != null && !a.animator.isRunning) remove(p.glowKey)
    }

    private fun openNotification(ctx: Context, info: NotifInfo) {
        var opened = false
        val pi = info.contentIntent
        if (pi != null) {
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val opts = ActivityOptions.makeBasic()
                    opts.setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    pi.send(ctx, 0, null, null, null, null, opts.toBundle())
                } else {
                    pi.send()
                }
                opened = true
            } catch (_: Exception) {
            }
        }
        if (!opened) {
            try {
                val launch = ctx.packageManager.getLaunchIntentForPackage(info.pkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launch)
                }
            } catch (_: Exception) {
            }
        }
        if (info.autoCancel) {
            clearNotification(info)
        } else {
            val k = info.key
            if (k != null) active.filterValues { it.info?.key == k }.keys.toList().forEach { remove(it) }
            else active.filterValues { it.info === info }.keys.toList().forEach { remove(it) }
            closePeek()
        }
    }

    private fun buildCard(
        ctx: Context, color: Int, info: NotifInfo,
        onOpen: () -> Unit, onClear: () -> Unit, onClose: () -> Unit
    ): LinearLayout {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(ctx, 0xF2141419.toInt(), 22, Prefs.withAlpha(color, 150), 2)
            setPadding(Ui.dp(ctx, 16), Ui.dp(ctx, 14), Ui.dp(ctx, 16), Ui.dp(ctx, 12))
            elevation = Ui.dp(ctx, 8).toFloat()
        }

        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val icon = ImageView(ctx)
        try {
            icon.setImageDrawable(ctx.packageManager.getApplicationIcon(info.pkg))
        } catch (_: Exception) {
        }
        head.addView(icon, LinearLayout.LayoutParams(Ui.dp(ctx, 22), Ui.dp(ctx, 22)).apply {
            rightMargin = Ui.dp(ctx, 8)
        })
        head.addView(Ui.text(ctx, info.appLabel, 13f, Ui.MUTED),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val dot = DotView(ctx).apply { this.color = color }
        head.addView(dot, LinearLayout.LayoutParams(Ui.dp(ctx, 10), Ui.dp(ctx, 10)))
        card.addView(head)

        if (info.title.isNotBlank()) {
            card.addView(Ui.text(ctx, info.title, 16f, Ui.TEXT, true).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, Ui.dp(ctx, 10), 0, 0)
            })
        }
        if (info.text.isNotBlank()) {
            card.addView(Ui.text(ctx, info.text, 14.5f, 0xFFD6D6E0.toInt()).apply {
                maxLines = 6
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, Ui.dp(ctx, 4), 0, 0)
                setLineSpacing(0f, 1.12f)
            })
        }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(ctx, 14), 0, 0)
        }
        val clear = Ui.pill(ctx, "Clear", Ui.CARD_HI)
        val close = Ui.pill(ctx, "Close", Ui.CARD_HI)
        val open = Ui.pill(ctx, "Open", color, contrast(color))
        clear.setOnClickListener { onClear() }
        close.setOnClickListener { onClose() }
        open.setOnClickListener { onOpen() }
        row.addView(clear)
        row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(close)
        row.addView(open, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = Ui.dp(ctx, 8) })
        card.addView(row)
        return card
    }

    private fun contrast(color: Int): Int {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return if (lum > 150) Ui.BG else Color.WHITE
    }
}

/** The light itself: bright at the very edge, fading inward and at both ends. */
class GlowView(
    context: Context,
    private val color: Int,
    private val leftEdge: Boolean,
    private val thickPx: Float
) : View(context) {

    var onTap: (() -> Unit)? = null
    var onSwipe: (() -> Unit)? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val rect = RectF()
    private var downX = 0f
    private var downY = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val edgeX = if (leftEdge) 0f else wf
        val innerX = if (leftEdge) wf else 0f

        glowPaint.shader = LinearGradient(
            edgeX, 0f, innerX, 0f,
            intArrayOf(
                Prefs.withAlpha(color, 255),
                Prefs.withAlpha(color, 190),
                Prefs.withAlpha(color, 70),
                Prefs.withAlpha(color, 0)
            ),
            floatArrayOf(0f, 0.16f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )

        val core = blendToWhite(color, 0.45f)
        val coreW = thickPx * 0.55f
        corePaint.shader = LinearGradient(
            edgeX, 0f, if (leftEdge) coreW else wf - coreW, 0f,
            intArrayOf(Prefs.withAlpha(core, 255), Prefs.withAlpha(core, 0)),
            null,
            Shader.TileMode.CLAMP
        )

        maskPaint.shader = LinearGradient(
            0f, 0f, 0f, hf,
            intArrayOf(0x00000000, 0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
            floatArrayOf(0f, 0.22f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        val save = canvas.saveLayer(rect, null)
        canvas.drawRect(rect, glowPaint)
        canvas.drawRect(rect, corePaint)
        canvas.drawRect(rect, maskPaint)
        canvas.restoreToCount(save)
    }

    /** Tap = peek. Swipe up or down along the edge = clear. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (onTap == null && onSwipe == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                val d = resources.displayMetrics.density
                if (abs(dy) > 48 * d && abs(dy) > abs(dx)) {
                    onSwipe?.invoke()
                } else if (hypot(dx, dy) < 14 * d) {
                    performClick()
                    onTap?.invoke()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun blendToWhite(c: Int, amount: Float): Int {
        val r = Color.red(c)
        val g = Color.green(c)
        val b = Color.blue(c)
        return Color.rgb(
            (r + (255 - r) * amount).toInt(),
            (g + (255 - g) * amount).toInt(),
            (b + (255 - b) * amount).toInt()
        )
    }
}
