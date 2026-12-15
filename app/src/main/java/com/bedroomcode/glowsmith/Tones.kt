package com.bedroomcode.glowsmith

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * Notification tones.
 *  ""                = use the default tone
 *  "none"            = silent
 *  "builtin:<id>"    = one of Glowsmith's own soft chimes (made in code, no sound files)
 *  anything else     = a sound already on the phone (content:// URI)
 */
object Tones {

    class Builtin(val id: String, val label: String)

    val BUILTIN = listOf(
        Builtin("soft_ping", "Soft ping"),
        Builtin("glass", "Glass"),
        Builtin("twin", "Twin chime"),
        Builtin("rise", "Rise"),
        Builtin("drop", "Drop"),
        Builtin("bubble", "Bubble"),
        Builtin("pebble", "Pebble"),
        Builtin("whisper", "Whisper")
    )

    const val NONE = "none"
    private const val PREFIX = "builtin:"
    private const val RATE = 44100

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private var current: Ringtone? = null

    fun label(c: Context, tone: String): String = when {
        tone.isEmpty() -> "Default"
        tone == NONE -> "No sound"
        tone.startsWith(PREFIX) -> BUILTIN.firstOrNull { PREFIX + it.id == tone }?.label ?: "Soft ping"
        else -> try {
            RingtoneManager.getRingtone(c, Uri.parse(tone))?.getTitle(c) ?: "Phone sound"
        } catch (e: Exception) {
            "Phone sound"
        }
    }

    /** Turn "" (use default) into the actual default tone. */
    fun resolve(c: Context, tone: String): String =
        if (tone.isEmpty()) Prefs.defaultTone(c) else tone

    /** Play a tone at 0..1 volume. Safe from any thread. */
    fun play(c: Context, tone: String, volume: Float) {
        if (tone == NONE || tone.isEmpty() || volume <= 0f) return
        val app = c.applicationContext
        if (tone.startsWith(PREFIX)) {
            val id = tone.removePrefix(PREFIX)
            Thread { playBuiltin(id, volume) }.start()
        } else {
            try {
                current?.stop()
                val r = RingtoneManager.getRingtone(app, Uri.parse(tone)) ?: return
                r.audioAttributes = attrs
                r.volume = volume
                r.play()
                current = r
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Built-in chimes, synthesised as soft decaying sine tones
    // ------------------------------------------------------------------

    private class Note(
        val freq: Double,
        val startMs: Int,
        val durMs: Int,
        val endFreq: Double = freq,
        val decay: Double = 6.0,     // higher = dies away faster
        val attackMs: Int = 6,
        val gain: Double = 1.0
    )

    private fun recipe(id: String): List<Note> = when (id) {
        "glass" -> listOf(
            Note(1568.0, 0, 900, decay = 4.5),
            Note(2349.3, 0, 700, decay = 6.5, gain = 0.45)
        )
        "twin" -> listOf(
            Note(659.3, 0, 450, decay = 7.0),
            Note(987.8, 170, 650, decay = 5.5)
        )
        "rise" -> listOf(
            Note(1046.5, 0, 380, decay = 9.0),
            Note(1318.5, 110, 380, decay = 9.0),
            Note(1568.0, 220, 600, decay = 6.0)
        )
        "drop" -> listOf(
            Note(1568.0, 0, 380, decay = 9.0),
            Note(1318.5, 110, 380, decay = 9.0),
            Note(1046.5, 220, 600, decay = 6.0)
        )
        "bubble" -> listOf(
            Note(420.0, 0, 180, endFreq = 980.0, decay = 13.0)
        )
        "pebble" -> listOf(
            Note(1760.0, 0, 130, endFreq = 1320.0, decay = 22.0),
            Note(1760.0, 150, 160, endFreq = 1320.0, decay = 20.0, gain = 0.7)
        )
        "whisper" -> listOf(
            Note(523.25, 0, 800, decay = 4.0, attackMs = 70),
            Note(784.0, 0, 800, decay = 4.5, attackMs = 70, gain = 0.35)
        )
        else -> listOf( // soft_ping
            Note(1318.5, 0, 650, decay = 6.5)
        )
    }

    private fun render(notes: List<Note>, volume: Float): ShortArray {
        val totalMs = notes.maxOf { it.startMs + it.durMs } + 20
        val n = RATE * totalMs / 1000
        val buf = DoubleArray(n)
        for (note in notes) {
            val start = RATE * note.startMs / 1000
            val len = RATE * note.durMs / 1000
            val attack = (RATE * note.attackMs / 1000).coerceAtLeast(1)
            val fadeTail = min(len, RATE * 15 / 1000)
            var phase = 0.0
            for (i in 0 until len) {
                val idx = start + i
                if (idx >= n) break
                val t = i.toDouble() / RATE
                val frac = i.toDouble() / len
                val f = note.freq + (note.endFreq - note.freq) * frac
                phase += 2.0 * PI * f / RATE
                var env = exp(-note.decay * t)
                if (i < attack) env *= i.toDouble() / attack
                if (i > len - fadeTail) env *= (len - i).toDouble() / fadeTail
                // a touch of second harmonic for warmth
                val s = sin(phase) + 0.12 * sin(2.0 * phase)
                buf[idx] += s * env * note.gain
            }
        }
        var peak = 0.0
        for (v in buf) if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
        if (peak <= 0.0) peak = 1.0
        // kept deliberately quiet: "subtle" at full volume
        val scale = 0.55 * volume / peak * Short.MAX_VALUE
        return ShortArray(n) { i -> (buf[i] * scale).toInt().coerceIn(-32767, 32767).toShort() }
    }

    private fun playBuiltin(id: String, volume: Float) {
        try {
            val pcm = render(recipe(id), volume)
            val fmt = AudioFormat.Builder()
                .setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(pcm.size * 1000L / RATE + 150)
            track.stop()
            track.release()
        } catch (_: Exception) {
        }
    }
}
