package com.bedroomcode.glowsmith

import android.app.Notification
import android.media.AudioManager
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Android hands every new notification to this service (once the user grants
 * Notification access). If the app is switched on in Glowsmith, we light its edge.
 */
class GlowListenerService : NotificationListenerService() {

    companion object {
        /** The running listener, so the peek card can clear notifications. */
        @Volatile
        var instance: GlowListenerService? = null
            private set
    }

    private val alerted = HashSet<String>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
        GlowOverlay.hideAll()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!Prefs.masterOn(this)) return
        if (sbn.packageName == packageName) return
        if (sbn.isOngoing) return // music players, navigation, downloads etc.

        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        // Silent updates to a notification we've already lit up
        if (n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 && alerted.contains(sbn.key)) return

        val glow = Prefs.getApp(this, sbn.packageName) ?: return
        if (!glow.enabled) return

        // Respect Do Not Disturb: skip anything DND would hide
        try {
            val ranking = Ranking()
            if (currentRanking.getRanking(sbn.key, ranking) && !ranking.matchesInterruptionFilter()) return
        } catch (_: Exception) {
        }

        alerted.add(sbn.key)

        // Tone plays whether or not the screen is on
        playTone(sbn.packageName, glow)

        // v1.1 lights the edge while the screen is on
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return

        GlowOverlay.show(this, glow, buildInfo(sbn, n))
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        alerted.remove(sbn.key)
        GlowOverlay.hideKey(sbn.key)
    }

    private val lastTone = HashMap<String, Long>()

    private fun playTone(pkg: String, glow: AppGlow) {
        if (!Prefs.soundOn(this)) return
        if (Prefs.quietOnSilent(this)) {
            val am = getSystemService(AudioManager::class.java)
            if (am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        }
        val tone = Tones.resolve(this, glow.tone)
        if (tone == Tones.NONE) return
        // Don't chime over and over when a chat sends a burst of messages
        val now = SystemClock.elapsedRealtime()
        if (now - (lastTone[pkg] ?: 0L) < 2500L) return
        lastTone[pkg] = now
        Tones.play(this, tone, Prefs.toneVolume(this) / 100f)
    }

    private fun buildInfo(sbn: StatusBarNotification, n: Notification): NotifInfo {
        val ex = n.extras
        val title = ex?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: ex?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            ?: ""
        val text = (ex?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: ex?.getCharSequence(Notification.EXTRA_TEXT))?.toString() ?: ""
        val label = try {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(sbn.packageName, 0)
            ).toString()
        } catch (_: Exception) {
            sbn.packageName
        }
        return NotifInfo(
            pkg = sbn.packageName,
            key = sbn.key,
            appLabel = label,
            title = title,
            text = text,
            contentIntent = n.contentIntent,
            autoCancel = n.flags and Notification.FLAG_AUTO_CANCEL != 0
        )
    }
}
