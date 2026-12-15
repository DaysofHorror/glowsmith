package com.bedroomcode.glowsmith

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.widget.TextView

/** Shared colours and little helpers for the hand-built UI. */
object Ui {
    const val BG = 0xFF0B0B10.toInt()
    const val CARD = 0xFF16161E.toInt()
    const val CARD_HI = 0xFF20202B.toInt()
    const val LINE = 0xFF2C2C38.toInt()
    const val TEXT = 0xFFF4F4F8.toInt()
    const val MUTED = 0xFF9A9AAE.toInt()
    const val ACCENT = 0xFFA78BFA.toInt()
    const val GOOD = 0xFF22C55E.toInt()
    const val WARN = 0xFFF59E0B.toInt()

    fun dp(c: Context, v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    fun dp(c: Context, v: Int): Int = dp(c, v.toFloat())

    fun rounded(c: Context, fill: Int, radiusDp: Int, stroke: Int = 0, strokeDp: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(c, radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(c, strokeDp), stroke)
        }

    fun text(c: Context, s: String, sizeSp: Float, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    /** A pill-shaped button. */
    fun pill(c: Context, label: String, fill: Int, textColor: Int = TEXT): TextView =
        text(c, label, 14f, textColor, true).apply {
            background = rounded(c, fill, 20)
            setPadding(dp(c, 16), dp(c, 9), dp(c, 16), dp(c, 9))
            isClickable = true
            isFocusable = true
        }
}

/** Small round colour dot. */
class DotView(c: Context) : View(c) {
    var color: Int = Color.GRAY
        set(v) { field = v; invalidate() }
    var ring: Boolean = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f
        if (ring) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = r * 0.14f
            p.color = Color.WHITE
            canvas.drawCircle(cx, cy, r * 0.92f, p)
        }
        p.style = Paint.Style.FILL
        p.color = color
        canvas.drawCircle(cx, cy, if (ring) r * 0.68f else r * 0.9f, p)
    }
}

/**
 * A little phone you can tap: left or right edge, top / middle / bottom third.
 * Shows the chosen section lit in the app's colour.
 */
class PhonePickerView(c: Context) : View(c) {
    var color: Int = Ui.ACCENT
        set(v) { field = v; invalidate() }
    var zone: Zone = Zone.MIDDLE
        set(v) { field = v; invalidate() }
    var side: Side = Side.RIGHT
        set(v) { field = v; invalidate() }

    var onPick: ((Zone, Side) -> Unit)? = null

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val seg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val phone = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = Ui.dp(context, 210)
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val pw = h * 0.47f
        val left = (width - pw) / 2f
        phone.set(left, h * 0.03f, left + pw, h * 0.97f)
        val rad = pw * 0.16f

        body.style = Paint.Style.FILL
        body.color = 0xFF101018.toInt()
        canvas.drawRoundRect(phone, rad, rad, body)
        body.style = Paint.Style.STROKE
        body.strokeWidth = Ui.dp(context, 2).toFloat()
        body.color = 0xFF3A3A4A.toInt()
        canvas.drawRoundRect(phone, rad, rad, body)
        // camera dot
        body.style = Paint.Style.FILL
        canvas.drawCircle(phone.centerX(), phone.top + rad * 0.55f, rad * 0.12f, body)

        val third = phone.height() / 3f
        val segW = Ui.dp(context, 5).toFloat()
        for (s in listOf(Side.LEFT, Side.RIGHT)) {
            for (z in Zone.values()) {
                val top = phone.top + third * z.ordinal + third * 0.14f
                val bottom = phone.top + third * (z.ordinal + 1) - third * 0.14f
                val x = if (s == Side.LEFT) phone.left else phone.right
                r.set(x - segW / 2, top, x + segW / 2, bottom)
                val lit = z == zone && (side == Side.BOTH || side == s)
                if (lit) {
                    halo.color = Prefs.withAlpha(color, 70)
                    val hw = segW * 3.2f
                    val hr = RectF(
                        if (s == Side.LEFT) x - hw else x - hw * 0.4f, top - 4,
                        if (s == Side.LEFT) x + hw * 0.4f else x + hw, bottom + 4
                    )
                    canvas.drawRoundRect(hr, hw, hw, halo)
                    seg.color = color
                } else {
                    seg.color = 0xFF2A2A36.toInt()
                }
                canvas.drawRoundRect(r, segW, segW, seg)
            }
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            if (phone.height() <= 0f) return true
            val rel = ((e.y - phone.top) / phone.height()).coerceIn(0f, 0.999f)
            val z = Zone.values()[(rel * 3).toInt()]
            val tappedSide = if (e.x < width / 2f) Side.LEFT else Side.RIGHT
            val newSide = if (side == Side.BOTH) Side.BOTH else tappedSide
            zone = z
            side = newSide
            onPick?.invoke(z, newSide)
            performClick()
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
