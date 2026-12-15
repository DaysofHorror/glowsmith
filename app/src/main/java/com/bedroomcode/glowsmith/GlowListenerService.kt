package com.bedroomcode.glowsmith

import android.app.Notification
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Android hands every new notification to this service (once the user grants
 * Notification access). If the app is switched on in Glowsmith, we light its edge.
 */
class GlowListenerService : NotificationListenerService() {

    private val alerted = HashSet<String>()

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

        // v1 lights the edge while the screen is on
        val pm = getSystemService(PowerManager::class.java)
        if (pm != null && !pm.isInteractive) return

        GlowOverlay.show(this, glow, sbn.packageName)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        alerted.remove(sbn.key)
        GlowOverlay.hidePackage(sbn.packageName)
    }

    override fun onListenerDisconnected() {
        GlowOverlay.hideAll()
        super.onListenerDisconnected()
    }
}
