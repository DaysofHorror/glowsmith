package com.bedroomcode.glowsmith

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import org.json.JSONObject

enum class Zone(val label: String) { TOP("Top"), MIDDLE("Middle"), BOTTOM("Bottom") }

enum class Side(val label: String) { LEFT("Left"), RIGHT("Right"), BOTH("Both") }

/** How one app glows. */
data class AppGlow(
    val enabled: Boolean,
    val color: Int,
    val zone: Zone,
    val side: Side,
    val tone: String = ""   // "" = default tone, see Tones
)

object Prefs {
    private const val FILE = "glowsmith"
    private const val APP_PREFIX = "app:"

    private fun sp(c: Context): SharedPreferences =
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---- global settings ----

    fun masterOn(c: Context): Boolean = sp(c).getBoolean("master", true)
    fun setMasterOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("master", v).apply()

    /** How long a glow lasts, in seconds (2..30). */
    fun durationSec(c: Context): Int = sp(c).getInt("duration", 6)
    fun setDurationSec(c: Context, v: Int) = sp(c).edit().putInt("duration", v).apply()

    /** 0 = slow, 1 = medium, 2 = fast. */
    fun pulseSpeed(c: Context): Int = sp(c).getInt("pulse", 1)
    fun setPulseSpeed(c: Context, v: Int) = sp(c).edit().putInt("pulse", v).apply()

    fun pulsePeriodMs(c: Context): Long = when (pulseSpeed(c)) {
        0 -> 1900L
        2 -> 650L
        else -> 1200L
    }

    /** Thickness of the light strip in dp (6..40). */
    fun thicknessDp(c: Context): Int = sp(c).getInt("thickness", 14)
    fun setThicknessDp(c: Context, v: Int) = sp(c).edit().putInt("thickness", v).apply()

    /** Tap a glow to peek at the message, swipe along it to clear. */
    fun peekOn(c: Context): Boolean = sp(c).getBoolean("peek", true)
    fun setPeekOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("peek", v).apply()

    // ---- sound ----

    fun soundOn(c: Context): Boolean = sp(c).getBoolean("sound", true)
    fun setSoundOn(c: Context, v: Boolean) = sp(c).edit().putBoolean("sound", v).apply()

    /** 0..100 */
    fun toneVolume(c: Context): Int = sp(c).getInt("tone_volume", 60)
    fun setToneVolume(c: Context, v: Int) = sp(c).edit().putInt("tone_volume", v).apply()

    fun defaultTone(c: Context): String = sp(c).getString("default_tone", null) ?: "builtin:soft_ping"
    fun setDefaultTone(c: Context, v: String) = sp(c).edit().putString("default_tone", v).apply()

    /** Stay quiet when the phone is on vibrate or silent. */
    fun quietOnSilent(c: Context): Boolean = sp(c).getBoolean("quiet_silent", true)
    fun setQuietOnSilent(c: Context, v: Boolean) = sp(c).edit().putBoolean("quiet_silent", v).apply()

    // ---- per-app settings ----

    fun getApp(c: Context, pkg: String): AppGlow? {
        val raw = sp(c).getString(APP_PREFIX + pkg, null) ?: return null
        return try {
            val o = JSONObject(raw)
            AppGlow(
                enabled = o.optBoolean("enabled", false),
                color = o.optInt("color", defaultColor(pkg)),
                zone = Zone.values().getOrElse(o.optInt("zone", 1)) { Zone.MIDDLE },
                side = Side.values().getOrElse(o.optInt("side", 1)) { Side.RIGHT },
                tone = o.optString("tone", "")
            )
        } catch (e: Exception) {
            null
        }
    }

    fun setApp(c: Context, pkg: String, g: AppGlow) {
        val o = JSONObject()
        o.put("enabled", g.enabled)
        o.put("color", g.color)
        o.put("zone", g.zone.ordinal)
        o.put("side", g.side.ordinal)
        o.put("tone", g.tone)
        sp(c).edit().putString(APP_PREFIX + pkg, o.toString()).apply()
    }

    fun getOrDefault(c: Context, pkg: String): AppGlow =
        getApp(c, pkg) ?: AppGlow(false, defaultColor(pkg), Zone.MIDDLE, Side.RIGHT)

    // ---- sensible starting colours ----

    val PALETTE = intArrayOf(
        0xFFEF4444.toInt(), // red
        0xFFF97316.toInt(), // orange
        0xFFF59E0B.toInt(), // amber
        0xFFFACC15.toInt(), // yellow
        0xFF84CC16.toInt(), // lime
        0xFF22C55E.toInt(), // green
        0xFF14B8A6.toInt(), // teal
        0xFF06B6D4.toInt(), // cyan
        0xFF3B82F6.toInt(), // blue
        0xFF6366F1.toInt(), // indigo
        0xFFA78BFA.toInt(), // violet
        0xFFD946EF.toInt(), // magenta
        0xFFEC4899.toInt(), // pink
        0xFFF43F5E.toInt(), // rose
        0xFFFFFFFF.toInt(), // white
        0xFFFDE68A.toInt(), // warm white
        0xFF93C5FD.toInt(), // ice blue
        0xFF86EFAC.toInt()  // mint
    )

    private val KNOWN = mapOf(
        "com.whatsapp" to 0xFF25D366.toInt(),
        "com.whatsapp.w4b" to 0xFF25D366.toInt(),
        "com.google.android.gm" to 0xFFEA4335.toInt(),
        "com.samsung.android.messaging" to 0xFF3B82F6.toInt(),
        "com.google.android.apps.messaging" to 0xFF3B82F6.toInt(),
        "com.facebook.katana" to 0xFF1877F2.toInt(),
        "com.facebook.orca" to 0xFF0A7CFF.toInt(),
        "com.instagram.android" to 0xFFE1306C.toInt(),
        "org.telegram.messenger" to 0xFF2AABEE.toInt(),
        "com.discord" to 0xFF5865F2.toInt(),
        "com.snapchat.android" to 0xFFFFFC00.toInt(),
        "com.microsoft.office.outlook" to 0xFF0078D4.toInt(),
        "com.google.android.youtube" to 0xFFFF0000.toInt(),
        "com.twitter.android" to 0xFFFFFFFF.toInt(),
        "com.google.android.calendar" to 0xFF4285F4.toInt(),
        "com.samsung.android.calendar" to 0xFF4285F4.toInt()
    )

    fun defaultColor(pkg: String): Int =
        KNOWN[pkg] ?: PALETTE[Math.floorMod(pkg.hashCode(), PALETTE.size - 4)]

    fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
}
