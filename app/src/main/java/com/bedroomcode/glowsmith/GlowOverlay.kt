package com.bedroomcode.glowsmith

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Draws the edge light. Each glow is its own small, untouchable window
 * stuck to the left or right edge, one third of the screen tall.
 */
object GlowOverlay {

    private class Active(val view: GlowView, val animator: ValueAnimator, val pkg: String?)

    private val main = Handler(Looper.getMainLooper())
    private val active = HashMap<String, Active>()
    private var windowContext: Context? = null

    fun canDraw(c: Context): Boolean = Settings.canDrawOverlays(c)

    /** Light up the edge for an app's settings. Safe to call from any thread. */
    fun show(c: Context, glow: AppGlow, pkg: String?) {
        val app = c.applicationContext
        main.post {
            when (glow.side) {
                Side.LEFT -> showOne(app, glow.color, glow.zone, Side.LEFT, pkg)
                Side.RIGHT -> showOne(app, glow.color, glow.zone, Side.RIGHT, pkg)
                Side.BOTH -> {
                    showOne(app, glow.color, glow.zone, Side.LEFT, pkg)
                    showOne(app, glow.color, glow.zone, Side.RIGHT, pkg)
                }
            }
        }
    }

    /** Turn off any glow that belongs to this app (e.g. notification cleared). */
    fun hidePackage(pkg: String) {
        main.post {
            val keys = active.filterValues { it.pkg == pkg }.keys.toList()
            keys.forEach { remove(it) }
        }
    }

    fun hideAll() {
        main.post { active.keys.toList().forEach { remove(it) } }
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

    private fun showOne(app: Context, color: Int, zone: Zone, side: Side, pkg: String?) {
        if (!canDraw(app)) return
        val key = "${side.name}-${zone.name}"
        remove(key) // newest notification wins this spot

        val ctx = wmContext(app)
        val wm = ctx.getSystemService(WindowManager::class.java)
        val bounds = wm.maximumWindowMetrics.bounds
        val screenH = bounds.height()
        val density = ctx.resources.displayMetrics.density

        val thickPx = (Prefs.thicknessDp(app) * density)
        val winW = (thickPx * 3.2f).toInt().coerceAtLeast((24 * density).toInt())
        val winH = screenH / 3

        val view = GlowView(ctx, color, side == Side.LEFT, thickPx)
        view.alpha = 0f

        val lp = WindowManager.LayoutParams(
            winW,
            winH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or (if (side == Side.LEFT) Gravity.LEFT else Gravity.RIGHT)
        lp.x = 0
        lp.y = zone.ordinal * winH
        lp.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        lp.fitInsetsTypes = 0 // measure from the true top of the screen, not below the status bar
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
                if (cur != null && cur.animator === animation) remove(key)
            }
        })
        active[key] = Active(view, anim, pkg)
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
    }
}

/** The light itself: bright at the very edge, fading inward and at both ends. */
class GlowView(
    context: Context,
    private val color: Int,
    private val leftEdge: Boolean,
    private val thickPx: Float
) : View(context) {

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }
    private val rect = RectF()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val wf = w.toFloat()
        val hf = h.toFloat()
        val edgeX = if (leftEdge) 0f else wf
        val innerX = if (leftEdge) wf else 0f

        // Wide soft halo fading towards the middle of the screen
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

        // Thin bright core right on the edge, slightly whitened
        val core = blendToWhite(color, 0.45f)
        val coreW = thickPx * 0.55f
        corePaint.shader = LinearGradient(
            edgeX, 0f, if (leftEdge) coreW else wf - coreW, 0f,
            intArrayOf(Prefs.withAlpha(core, 255), Prefs.withAlpha(core, 0)),
            null,
            Shader.TileMode.CLAMP
        )

        // Soft fade at the top and bottom of the section
        maskPaint.shader = LinearGradient(
            0f, 0f, 0f, hf,
            intArrayOf(0x00000000, 0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
            floatArrayOf(0f, 0.22f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        rect.set(0f, 0f, w, h)
        val save = canvas.saveLayer(rect, null)
        canvas.drawRect(rect, glowPaint)
        canvas.drawRect(rect, corePaint)
        canvas.drawRect(rect, maskPaint)
        canvas.restoreToCount(save)
    }

    private fun blendToWhite(c: Int, amount: Float): Int {
        val r = android.graphics.Color.red(c)
        val g = android.graphics.Color.green(c)
        val b = android.graphics.Color.blue(c)
        return android.graphics.Color.rgb(
            (r + (255 - r) * amount).toInt(),
            (g + (255 - g) * amount).toInt(),
            (b + (255 - b) * amount).toInt()
        )
    }
}
