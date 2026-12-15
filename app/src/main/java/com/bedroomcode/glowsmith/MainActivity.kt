package com.bedroomcode.glowsmith

import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private class AppEntry(val pkg: String, val label: String) {
        var icon: Drawable? = null
    }

    private val allApps = ArrayList<AppEntry>()
    private val shown = ArrayList<AppEntry>()
    private lateinit var adapter: AppAdapter
    private lateinit var permBox: LinearLayout
    private lateinit var countText: TextView
    private var query = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val list = ListView(this).apply {
            divider = null
            dividerHeight = 0
            setBackgroundColor(Ui.BG)
            clipToPadding = false
            setPadding(0, 0, 0, Ui.dp(this@MainActivity, 24))
        }
        list.addHeaderView(buildHeader(), null, false)
        adapter = AppAdapter()
        list.adapter = adapter
        setContentView(list)

        loadApps()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        if (::adapter.isInitialized) adapter.notifyDataSetChanged()
    }

    // ------------------------------------------------------------------
    // Header: title, permissions, master switch, global look settings
    // ------------------------------------------------------------------

    private fun buildHeader(): View {
        val c = this
        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(c, 18), Ui.dp(c, 28), Ui.dp(c, 18), Ui.dp(c, 8))
        }

        col.addView(Ui.text(c, "Glowsmith", 30f, Ui.TEXT, true))
        col.addView(Ui.text(c, "Edge lighting that tells you who", 14f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 16))
        })

        permBox = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(permBox)

        // Master switch + test
        val masterCard = card()
        val masterRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val masterLabel = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        masterLabel.addView(Ui.text(c, "Edge lighting", 17f, Ui.TEXT, true))
        masterLabel.addView(Ui.text(c, "Glow when a chosen app notifies", 13f, Ui.MUTED))
        masterRow.addView(masterLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val master = Switch(c).apply {
            isChecked = Prefs.masterOn(c)
            setOnCheckedChangeListener { _, on -> Prefs.setMasterOn(c, on) }
        }
        masterRow.addView(master)
        masterCard.addView(masterRow)

        val test = Ui.pill(c, "Test the glow", Ui.ACCENT, Ui.BG)
        test.setOnClickListener { runDemo() }
        masterCard.addView(test, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = Ui.dp(c, 12) })
        col.addView(masterCard)

        // Look settings
        val look = card()
        look.addView(Ui.text(c, "Look", 17f, Ui.TEXT, true))
        look.addView(slider("Glow time", 2, 30, Prefs.durationSec(c), { "$it s" }) {
            Prefs.setDurationSec(c, it)
        })
        look.addView(slider("Pulse speed", 0, 2, Prefs.pulseSpeed(c), {
            when (it) { 0 -> "Slow"; 2 -> "Fast"; else -> "Medium" }
        }) { Prefs.setPulseSpeed(c, it) })
        look.addView(slider("Thickness", 6, 40, Prefs.thicknessDp(c), { "$it" }) {
            Prefs.setThicknessDp(c, it)
        })

        val peekRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(c, 16), 0, 0)
        }
        val peekText = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        peekText.addView(Ui.text(c, "Tap to peek", 14f, Ui.TEXT))
        peekText.addView(Ui.text(c, "Tap a glow to read the message. Swipe up or down along it to clear.", 12.5f, Ui.MUTED))
        peekRow.addView(peekText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        peekRow.addView(Switch(c).apply {
            isChecked = Prefs.peekOn(c)
            setOnCheckedChangeListener { _, on -> Prefs.setPeekOn(c, on) }
        })
        look.addView(peekRow)
        col.addView(look)
        col.addView(buildSoundCard())

        // Apps title + search
        val titleRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(Ui.dp(c, 2), Ui.dp(c, 18), Ui.dp(c, 2), Ui.dp(c, 8))
        }
        titleRow.addView(Ui.text(c, "Apps", 20f, Ui.TEXT, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countText = Ui.text(c, "Loading…", 13f, Ui.MUTED)
        titleRow.addView(countText)
        col.addView(titleRow)

        val search = EditText(c).apply {
            hint = "Search apps"
            setHintTextColor(Ui.MUTED)
            setTextColor(Ui.TEXT)
            textSize = 15f
            isSingleLine = true
            background = Ui.rounded(c, Ui.CARD, 14)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 12), Ui.dp(c, 14), Ui.dp(c, 12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim() ?: ""
                    applyFilter()
                }
            })
        }
        col.addView(search)
        return col
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(this@MainActivity, Ui.CARD, 18)
        setPadding(Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 14),
            Ui.dp(this@MainActivity, 16), Ui.dp(this@MainActivity, 14))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = Ui.dp(this@MainActivity, 12) }
    }

    private fun slider(
        label: String, min: Int, max: Int, value: Int,
        fmt: (Int) -> String, onChange: (Int) -> Unit
    ): View {
        val c = this
        val box = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(c, 10), 0, 0)
        }
        val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Ui.text(c, label, 14f, Ui.TEXT),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valueText = Ui.text(c, fmt(value), 14f, Ui.ACCENT, true)
        row.addView(valueText)
        box.addView(row)
        val bar = SeekBar(c).apply {
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + min
                    valueText.text = fmt(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        box.addView(bar)
        return box
    }

    // ------------------------------------------------------------------
    // Permissions
    // ------------------------------------------------------------------

    private fun hasNotificationAccess(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        return nm.isNotificationListenerAccessGranted(
            ComponentName(this, GlowListenerService::class.java)
        )
    }

    private fun ignoresBattery(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun refreshPermissions() {
        if (!::permBox.isInitialized) return
        permBox.removeAllViews()

        val notif = hasNotificationAccess()
        val overlay = GlowOverlay.canDraw(this)
        val battery = ignoresBattery()
        if (notif && overlay && battery) return

        val box = card()
        box.addView(Ui.text(this, "Finish setting up", 17f, Ui.TEXT, true))
        box.addView(Ui.text(this, "Glowsmith needs these to light your edge.", 13f, Ui.MUTED).apply {
            setPadding(0, 0, 0, Ui.dp(this@MainActivity, 6))
        })

        box.addView(permRow(
            "Notification access", notif,
            "Lets Glowsmith see which app just notified you. If Android says it's a " +
                "\"restricted setting\", tap App info, then ⋮ → Allow restricted settings, and try again.",
            "Allow"
        ) { openNotificationAccess() })

        if (!notif) {
            val info = Ui.pill(this, "App info", Ui.CARD_HI)
            info.setOnClickListener {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")))
            }
            box.addView(info, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = Ui.dp(this@MainActivity, 6) })
        }

        box.addView(permRow(
            "Draw over other apps", overlay,
            "Needed to draw the light on the edge of the screen.",
            "Allow"
        ) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")))
        })

        box.addView(permRow(
            "Keep running", battery,
            "Stops Samsung putting Glowsmith to sleep. Also add it to Settings → Battery → " +
                "Background usage limits → Never sleeping apps.",
            "Allow"
        ) {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        })
        permBox.addView(box)
    }

    private fun permRow(title: String, ok: Boolean, desc: String, action: String, onTap: () -> Unit): View {
        val c = this
        val row = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(c, 12), 0, 0)
        }
        val dot = DotView(c).apply { color = if (ok) Ui.GOOD else Ui.WARN }
        row.addView(dot, LinearLayout.LayoutParams(Ui.dp(c, 12), Ui.dp(c, 12)).apply {
            rightMargin = Ui.dp(c, 12)
        })
        val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.text(c, title, 15f, Ui.TEXT, true))
        if (!ok) texts.addView(Ui.text(c, desc, 12.5f, Ui.MUTED))
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (ok) {
            row.addView(Ui.text(c, "Done", 13f, Ui.GOOD, true))
        } else {
            val btn = Ui.pill(c, action, Ui.ACCENT, Ui.BG)
            btn.setOnClickListener { onTap() }
            row.addView(btn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = Ui.dp(c, 10) })
        }
        return row
    }

    private fun openNotificationAccess() {
        try {
            val i = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            i.putExtra(
                Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                ComponentName(this, GlowListenerService::class.java).flattenToString()
            )
            startActivity(i)
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }

    // ------------------------------------------------------------------
    // Sound
    // ------------------------------------------------------------------

    private val REQ_TONE = 41
    private var pendingTone: ((String) -> Unit)? = null

    private fun buildSoundCard(): View {
        val c = this
        val box = card()
        box.addView(Ui.text(c, "Sound", 17f, Ui.TEXT, true))

        val onRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(c, 10), 0, 0)
        }
        val onText = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        onText.addView(Ui.text(c, "Play a tone", 14f, Ui.TEXT))
        onText.addView(Ui.text(c, "A soft chime when a glowing app notifies", 12.5f, Ui.MUTED))
        onRow.addView(onText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        onRow.addView(Switch(c).apply {
            isChecked = Prefs.soundOn(c)
            setOnCheckedChangeListener { _, on -> Prefs.setSoundOn(c, on) }
        })
        box.addView(onRow)

        box.addView(slider("Tone volume", 5, 100, Prefs.toneVolume(c), { "$it%" }) {
            Prefs.setToneVolume(c, it)
        })

        val defRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(c, 14), 0, 0)
        }
        val defText = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        defText.addView(Ui.text(c, "Default tone", 14f, Ui.TEXT))
        val defLabel = Ui.text(c, Tones.label(c, Prefs.defaultTone(c)), 12.5f, Ui.ACCENT, true)
        defText.addView(defLabel)
        defRow.addView(defText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val play = Ui.pill(c, "▶", Ui.CARD_HI)
        play.setOnClickListener { previewTone("") }
        defRow.addView(play)
        val change = Ui.pill(c, "Change", Ui.ACCENT, Ui.BG)
        change.setOnClickListener {
            openTonePicker(Prefs.defaultTone(c), allowDefault = false) { t ->
                Prefs.setDefaultTone(c, t)
                defLabel.text = Tones.label(c, t)
            }
        }
        defRow.addView(change, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = Ui.dp(c, 6) })
        box.addView(defRow)

        val quietRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(c, 14), 0, 0)
        }
        quietRow.addView(Ui.text(c, "Quiet when the phone is on vibrate or silent", 14f, Ui.TEXT),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        quietRow.addView(Switch(c).apply {
            isChecked = Prefs.quietOnSilent(c)
            setOnCheckedChangeListener { _, on -> Prefs.setQuietOnSilent(c, on) }
        })
        box.addView(quietRow)

        box.addView(Ui.text(c,
            "Tip: to hear only Glowsmith's tone, set each app's own notification sound to " +
                "Silent in Settings → Notifications → App notifications.",
            12.5f, Ui.MUTED).apply { setPadding(0, Ui.dp(c, 12), 0, 0) })
        return box
    }

    private fun toneText(tone: String): String =
        if (tone.isEmpty()) "Default (${Tones.label(this, Prefs.defaultTone(this))})"
        else Tones.label(this, tone)

    private fun previewTone(tone: String) {
        val t = Tones.resolve(this, tone)
        if (t == Tones.NONE) {
            Toast.makeText(this, "No sound", Toast.LENGTH_SHORT).show()
            return
        }
        Tones.play(this, t, Prefs.toneVolume(this).coerceAtLeast(20) / 100f)
    }

    /** List of tones; tapping one plays it. "Phone's own sounds…" opens Android's sound picker. */
    private fun openTonePicker(current: String, allowDefault: Boolean, onPick: (String) -> Unit) {
        val ids = ArrayList<String>()
        val labels = ArrayList<String>()
        if (allowDefault) {
            ids.add("")
            labels.add("Use default (${Tones.label(this, Prefs.defaultTone(this))})")
        }
        ids.add(Tones.NONE)
        labels.add("No sound")
        for (b in Tones.BUILTIN) {
            ids.add("builtin:" + b.id)
            labels.add(b.label)
        }
        val isPhoneSound = current.isNotEmpty() && current != Tones.NONE && !current.startsWith("builtin:")
        if (isPhoneSound) {
            ids.add(current)
            labels.add(Tones.label(this, current))
        }
        ids.add("#pick")
        labels.add("Phone's own sounds…")

        var chosen = ids.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Choose a tone")
            .setSingleChoiceItems(labels.toTypedArray(), chosen) { d, which ->
                val id = ids[which]
                if (id == "#pick") {
                    d.dismiss()
                    launchPhoneSoundPicker(if (isPhoneSound) current else null, onPick)
                } else {
                    chosen = which
                    previewTone(id)
                }
            }
            .setPositiveButton("Choose") { _, _ -> onPick(ids[chosen]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun launchPhoneSoundPicker(existing: String?, onPick: (String) -> Unit) {
        pendingTone = onPick
        val i = Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, false)
        i.putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Choose a tone")
        if (existing != null) i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(existing))
        try {
            startActivityForResult(i, REQ_TONE)
        } catch (e: Exception) {
            pendingTone = null
            Toast.makeText(this, "Couldn't open the phone's sound list", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_TONE) return
        val cb = pendingTone
        pendingTone = null
        if (resultCode != RESULT_OK || cb == null) return
        val uri = data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI) ?: return
        cb(uri.toString())
    }

    private fun needOverlay(): Boolean {
        if (GlowOverlay.canDraw(this)) return false
        Toast.makeText(this, "Allow \"Draw over other apps\" first", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun runDemo() {
        if (needOverlay()) return
        val h = android.os.Handler(mainLooper)
        val sample = NotifInfo(
            pkg = packageName,
            key = null,
            appLabel = "Glowsmith",
            title = "This is a peek",
            text = "Tap a glow to read the message without leaving what you're doing. " +
                "Swipe up or down along the glow to clear it.",
            contentIntent = null,
            autoCancel = false
        )
        GlowOverlay.show(this, AppGlow(true, 0xFF25D366.toInt(), Zone.TOP, Side.RIGHT), sample)
        h.postDelayed({
            GlowOverlay.show(this, AppGlow(true, 0xFFEC4899.toInt(), Zone.MIDDLE, Side.LEFT), null)
        }, 500)
        h.postDelayed({
            GlowOverlay.show(this, AppGlow(true, 0xFFA78BFA.toInt(), Zone.BOTTOM, Side.BOTH), null)
        }, 1000)
    }

    // ------------------------------------------------------------------
    // App list
    // ------------------------------------------------------------------

    private fun loadApps() {
        Thread {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val found = pm.queryIntentActivities(intent, 0)
            val seen = HashSet<String>()
            val list = ArrayList<AppEntry>()
            for (ri in found) {
                val pkg = ri.activityInfo.packageName
                if (pkg == packageName || !seen.add(pkg)) continue
                list.add(AppEntry(pkg, ri.loadLabel(pm).toString()))
            }
            list.sortBy { it.label.lowercase() }
            runOnUiThread {
                allApps.clear()
                allApps.addAll(list)
                applyFilter()
            }
        }.start()
    }

    private fun applyFilter() {
        shown.clear()
        val q = query.lowercase()
        val matches = allApps.filter { q.isEmpty() || it.label.lowercase().contains(q) }
        // Apps you've switched on float to the top
        shown.addAll(matches.filter { Prefs.getApp(this, it.pkg)?.enabled == true })
        shown.addAll(matches.filter { Prefs.getApp(this, it.pkg)?.enabled != true })
        val on = allApps.count { Prefs.getApp(this, it.pkg)?.enabled == true }
        if (::countText.isInitialized) countText.text = "$on glowing"
        adapter.notifyDataSetChanged()
    }

    private inner class AppAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        private inner class Holder(
            val icon: ImageView, val name: TextView, val sub: TextView,
            val dot: DotView, val sw: Switch
        )

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val c = this@MainActivity
            val view: View
            val h: Holder
            if (convertView == null) {
                val wrap = LinearLayout(c).apply {
                    setPadding(Ui.dp(c, 14), Ui.dp(c, 4), Ui.dp(c, 14), Ui.dp(c, 4))
                }
                val row = LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = Ui.rounded(c, Ui.CARD, 16)
                    setPadding(Ui.dp(c, 12), Ui.dp(c, 10), Ui.dp(c, 12), Ui.dp(c, 10))
                }
                val icon = ImageView(c)
                row.addView(icon, LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)).apply {
                    rightMargin = Ui.dp(c, 12)
                })
                val texts = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
                val name = Ui.text(c, "", 15f, Ui.TEXT, true).apply { isSingleLine = true }
                val sub = Ui.text(c, "", 12.5f, Ui.MUTED).apply { isSingleLine = true }
                texts.addView(name)
                texts.addView(sub)
                row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val dot = DotView(c)
                row.addView(dot, LinearLayout.LayoutParams(Ui.dp(c, 22), Ui.dp(c, 22)).apply {
                    rightMargin = Ui.dp(c, 6)
                })
                val sw = Switch(c)
                row.addView(sw)
                wrap.addView(row, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                h = Holder(icon, name, sub, dot, sw)
                wrap.tag = h
                view = wrap
            } else {
                view = convertView
                h = convertView.tag as Holder
            }

            val e = shown[position]
            if (e.icon == null) {
                e.icon = try { packageManager.getApplicationIcon(e.pkg) } catch (x: Exception) { null }
            }
            h.icon.setImageDrawable(e.icon)
            h.name.text = e.label

            val g = Prefs.getOrDefault(c, e.pkg)
            h.dot.color = g.color
            h.dot.alpha = if (g.enabled) 1f else 0.25f
            h.sub.text = if (g.enabled) describe(g) else "Off · tap to set colour and position"
            h.sub.setTextColor(if (g.enabled) Ui.TEXT else Ui.MUTED)

            h.sw.setOnCheckedChangeListener(null)
            h.sw.isChecked = g.enabled
            h.sw.setOnCheckedChangeListener { _, on ->
                Prefs.setApp(c, e.pkg, g.copy(enabled = on))
                if (on) GlowOverlay.show(c, g.copy(enabled = true), null)
                applyFilter()
            }
            (h.name.parent.parent as View).setOnClickListener { openEditor(e) }
            return view
        }
    }

    private fun describe(g: AppGlow): String {
        val where = if (g.side == Side.BOTH) "Both edges" else "${g.side.label} edge"
        return "$where · ${g.zone.label.lowercase()} third"
    }

    // ------------------------------------------------------------------
    // Per-app editor
    // ------------------------------------------------------------------

    private fun openEditor(e: AppEntry) {
        val c = this
        var g = Prefs.getOrDefault(c, e.pkg)

        val col = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Ui.dp(c, 20), Ui.dp(c, 18), Ui.dp(c, 20), Ui.dp(c, 8))
            background = Ui.rounded(c, Ui.CARD, 24)
        }

        val head = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(ImageView(c).apply { setImageDrawable(e.icon) },
            LinearLayout.LayoutParams(Ui.dp(c, 36), Ui.dp(c, 36)).apply { rightMargin = Ui.dp(c, 12) })
        head.addView(Ui.text(c, e.label, 19f, Ui.TEXT, true))
        col.addView(head)

        // Phone picker
        val phone = PhonePickerView(c).apply {
            color = g.color; zone = g.zone; side = g.side
        }
        col.addView(Ui.text(c, "Where it glows — tap an edge", 13f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 6))
        })
        col.addView(phone)

        // Left / Right / Both
        val sideRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(c, 8), 0, 0)
        }
        val sideButtons = HashMap<Side, TextView>()
        fun paintSides() {
            for ((s, b) in sideButtons) {
                val on = s == g.side
                b.background = Ui.rounded(c, if (on) g.color else Ui.CARD_HI, 20)
                b.setTextColor(if (on) contrastText(g.color) else Ui.TEXT)
            }
        }
        for (s in Side.values()) {
            val b = Ui.pill(c, s.label, Ui.CARD_HI)
            b.setOnClickListener {
                g = g.copy(side = s)
                phone.side = s
                paintSides()
            }
            sideButtons[s] = b
            sideRow.addView(b, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = Ui.dp(c, 4); rightMargin = Ui.dp(c, 4) })
        }
        col.addView(sideRow)

        phone.onPick = { z, s ->
            g = g.copy(zone = z, side = s)
            paintSides()
        }

        // Colour swatches
        col.addView(Ui.text(c, "Colour", 13f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 6))
        })
        val grid = GridLayout(c).apply { columnCount = 6 }
        val dots = ArrayList<DotView>()
        val hueBar = SeekBar(c)
        fun selectColour(newColor: Int) {
            g = g.copy(color = newColor)
            phone.color = newColor
            dots.forEach { it.ring = it.color == newColor }
            paintSides()
        }
        for (pc in Prefs.PALETTE) {
            val d = DotView(c).apply {
                color = pc
                ring = pc == g.color
                setOnClickListener { selectColour(pc) }
            }
            dots.add(d)
            val size = Ui.dp(c, 38)
            grid.addView(d, GridLayout.LayoutParams().apply {
                width = size; height = size
                setMargins(Ui.dp(c, 3), Ui.dp(c, 3), Ui.dp(c, 3), Ui.dp(c, 3))
            })
        }
        col.addView(grid)

        // Custom hue
        col.addView(Ui.text(c, "Or slide for any colour", 13f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 12), 0, 0)
        })
        hueBar.max = 360
        val hsv = FloatArray(3)
        Color.colorToHSV(g.color, hsv)
        hueBar.progress = hsv[0].toInt()
        hueBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser) selectColour(Color.HSVToColor(floatArrayOf(p.toFloat(), 0.85f, 1f)))
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        col.addView(hueBar)

        // Tone
        col.addView(Ui.text(c, "Tone", 13f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 6))
        })
        val toneRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.rounded(c, Ui.CARD_HI, 14)
            setPadding(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 8))
        }
        val toneLabel = Ui.text(c, toneText(g.tone), 15f, Ui.TEXT)
        toneRow.addView(toneLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val tonePlay = Ui.pill(c, "▶", Ui.CARD)
        tonePlay.setOnClickListener { previewTone(g.tone) }
        toneRow.addView(tonePlay)
        val toneChange = Ui.pill(c, "Change", Ui.ACCENT, Ui.BG)
        toneChange.setOnClickListener {
            openTonePicker(g.tone, allowDefault = true) { t ->
                g = g.copy(tone = t)
                toneLabel.text = toneText(t)
            }
        }
        toneRow.addView(toneChange, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = Ui.dp(c, 6) })
        col.addView(toneRow)

        // Buttons
        val btnRow = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, Ui.dp(c, 16), 0, Ui.dp(c, 10))
        }
        val preview = Ui.pill(c, "Preview", Ui.CARD_HI)
        val cancel = Ui.pill(c, "Cancel", Ui.CARD_HI)
        val save = Ui.pill(c, "Save", Ui.ACCENT, Ui.BG)
        btnRow.addView(preview)
        btnRow.addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
        btnRow.addView(cancel)
        btnRow.addView(save, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = Ui.dp(c, 8) })
        col.addView(btnRow)

        paintSides()

        val scroll = ScrollView(c).apply { addView(col) }
        val dialog = AlertDialog.Builder(c).setView(scroll).create()
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        preview.setOnClickListener {
            if (!needOverlay()) GlowOverlay.show(c, g, null)
        }
        cancel.setOnClickListener { dialog.dismiss() }
        save.setOnClickListener {
            Prefs.setApp(c, e.pkg, g.copy(enabled = true))
            dialog.dismiss()
            applyFilter()
        }
        dialog.show()
    }

    private fun contrastText(color: Int): Int {
        val lum = 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)
        return if (lum > 150) Ui.BG else Color.WHITE
    }
}
