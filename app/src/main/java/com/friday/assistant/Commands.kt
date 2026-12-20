package com.friday.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

class Commands(private val ctx: Context, private val say: (String) -> Unit) {

    /** Risky actions (send message, call, install) wait here until the user confirms. */
    var pending: (() -> Unit)? = null

    fun confirm() {
        val p = pending
        pending = null
        p?.invoke()
    }

    private fun launch(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    private fun installed(pkg: String) = ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    // ---------------- main router ----------------
    fun handle(raw: String) {
        val t = raw.lowercase().trim().trimEnd('.', '!', '?', ',').trim()
        if (t.isEmpty()) return

        if (t in setOf("no", "nope", "cancel", "never mind", "nevermind")) return say("Okay.")

        // WhatsApp: "send a message to mom saying I'll be late" / "whatsapp mom hello"
        Regex("""^(?:send|whatsapp|message|text|tell)\s+(?:a\s+)?(?:whatsapp\s+)?(?:message\s+)?(?:to\s+)?(.+?)\s+(?:saying|say|that says|that)\s+(.+)$""")
            .find(t)?.let { return sendMsg(it.groupValues[1], it.groupValues[2]) }
        Regex("""^(?:whatsapp|message|text)\s+(\w+)\s+(.+)$""")
            .find(t)?.let { return sendMsg(it.groupValues[1], it.groupValues[2]) }

        // Calls
        Regex("""^(?:call|phone|dial|ring)\s+(.+)$""").find(t)?.let { return call(it.groupValues[1]) }

        // Install from Play Store
        Regex("""^(?:install|download)\s+(.+?)(?:\s+app)?(?:\s+(?:from|on)\s+(?:the\s+)?play\s*store)?$""")
            .find(t)?.let { return install(it.groupValues[1]) }

        // Music / video
        Regex("""^play\s+(.+?)(?:\s+(?:on|in|from)\s+(spotify|youtube|you tube))?$""").find(t)?.let {
            return play(it.groupValues[1], it.groupValues[2])
        }

        // Search
        Regex("""^(?:google|search(?: for| google for)?|look up|search the web for)\s+(.+)$""").find(t)?.let {
            val ok = launch(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, it.groupValues[1]))
            return say(if (ok) "Searching for ${it.groupValues[1]}." else "I couldn't open a browser.")
        }

        // Maths
        Regex("""^(?:calculate|what is|what's|how much is|solve)\s+(.+)$""").find(t)?.let {
            val v = calc(it.groupValues[1])
            if (v != null) return say("That's ${fmt(v)}.")
        }

        // Alarm / timer
        Regex("""(?:set (?:an )?alarm (?:for|at)|wake me (?:up )?at)\s+(\d{1,2})(?::(\d{2}))?\s*(a m|p m|am|pm|a\.m\.|p\.m\.)?""")
            .find(t.replace(".", ""))?.let { return alarm(it.groupValues[1], it.groupValues[2], it.groupValues[3]) }
        Regex("""timer (?:for )?(\d+)\s*(second|minute|hour)""").find(t)?.let {
            val n = it.groupValues[1].toInt()
            val secs = when (it.groupValues[2]) { "hour" -> n * 3600; "minute" -> n * 60; else -> n }
            val ok = launch(Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_SKIP_UI, true))
            return say(if (ok) "Timer set." else "I couldn't set a timer.")
        }

        // Device
        if (Regex("""(flashlight|torch)""").containsMatchIn(t)) {
            return torch(!Regex("""\boff\b|turn off|disable""").containsMatchIn(t))
        }
        if (Regex("""volume""").containsMatchIn(t)) return volume(t)
        if (Regex("""\bbattery\b""").containsMatchIn(t)) {
            val b = (ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return say("Battery is at $b percent.")
        }
        if (Regex("""\b(what('s| is) the )?time\b""").containsMatchIn(t) && t.length < 30) {
            return say(SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date()))
        }
        if (Regex("""\b(date|day is it|today)\b""").containsMatchIn(t) && t.length < 30) {
            return say(SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault()).format(Date()))
        }
        if (Regex("""wi-?fi settings|open wi-?fi""").containsMatchIn(t)) return settings(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi settings")
        if (Regex("""bluetooth settings|open bluetooth""").containsMatchIn(t)) return settings(Settings.ACTION_BLUETOOTH_SETTINGS, "Bluetooth settings")
        if (t == "open settings" || t == "settings") return settings(Settings.ACTION_SETTINGS, "Settings")

        // Global actions (need accessibility)
        val g = when {
            "screenshot" in t -> AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT
            t in setOf("go home", "home", "go to home screen") -> AccessibilityService.GLOBAL_ACTION_HOME
            t in setOf("go back", "back") -> AccessibilityService.GLOBAL_ACTION_BACK
            "recent apps" in t || t == "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" in t && "open" in t -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "lock" in t && "screen" in t -> AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN
            else -> -1
        }
        if (g != -1) {
            val a = FridayAccess.inst ?: return say("Turn on my accessibility permission first, using the ACCESS button.")
            a.performGlobalAction(g)
            return say("Done.")
        }

        // Open apps
        Regex("""^(?:open|launch|start)\s+(.+)$""").find(t)?.let { return openApp(it.groupValues[1]) }

        // Nothing matched -> chat brain
        Brain.ask(ctx, raw, say)
    }

    // ---------------- actions ----------------
    private fun sendMsg(name: String, msg: String) {
        val num = lookup(name) ?: return say("I couldn't find $name in your contacts.")
        pending = { doSend(num, msg) }
        say("Sending to $name on WhatsApp: $msg. Say confirm to send.")
    }

    private fun doSend(num: String, msg: String) {
        FridayAccess.expect("wa_send", 15000)
        val ok = launch(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$num?text=" + Uri.encode(msg)))
                .setPackage("com.whatsapp")
        )
        when {
            !ok -> say("I couldn't open WhatsApp. If the screen is off or I'm in the background, allow display over other apps.")
            FridayAccess.inst == null -> say("The message is typed in WhatsApp. Turn on my accessibility permission so I can press send.")
            else -> say("Sending.")
        }
    }

    private fun call(name: String) {
        val num = lookup(name) ?: return say("I couldn't find $name in your contacts.")
        pending = {
            val granted = ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val i = Intent(if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:+$num"))
            say(if (launch(i)) "Calling $name." else "I couldn't place the call.")
        }
        say("Call $name? Say confirm.")
    }

    private fun install(app: String) {
        pending = {
            FridayAccess.expect("install", 25000)
            val ok = launch(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=${Uri.encode(app)}&c=apps")))
            say(
                if (!ok) "I couldn't open the Play Store."
                else if (FridayAccess.inst == null) "Play Store is open. Tap Install yourself, or enable my accessibility permission."
                else "Searching the Play Store and tapping Install."
            )
        }
        say("Install $app from the Play Store? Say confirm.")
    }

    private fun play(q: String, appWord: String) {
        val yt = appWord.startsWith("you") || (appWord.isEmpty() && !installed("com.spotify.music"))
        val pkg = if (yt) "com.google.android.youtube" else "com.spotify.music"
        val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(SearchManager.QUERY, q)
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            .setPackage(pkg)
        if (launch(i)) return say("Playing $q on ${if (yt) "YouTube" else "Spotify"}.")
        val fb = if (yt) Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(q))
        else Uri.parse("spotify:search:" + Uri.encode(q))
        say(if (launch(Intent(Intent.ACTION_VIEW, fb))) "Opening $q." else "I couldn't open that app.")
    }

    private fun openApp(name: String) {
        if (name.contains("calculator")) {
            val ok = launch(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR))
            if (ok) return say("Opening calculator.")
        }
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val hit = apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == name }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(name) }
            ?: apps.firstOrNull { name.contains(it.loadLabel(pm).toString().lowercase()) && it.loadLabel(pm).length > 2 }
        val i = hit?.let { pm.getLaunchIntentForPackage(it.activityInfo.packageName) }
        if (i != null && launch(i)) say("Opening ${hit?.loadLabel(pm)}.")
        else say("I couldn't find an app called $name.")
    }

    private fun settings(action: String, label: String) =
        say(if (launch(Intent(action))) "Opening $label." else "I couldn't open $label.")

    private fun torch(on: Boolean) {
        try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            cm.setTorchMode(cm.cameraIdList[0], on)
            say(if (on) "Flashlight on." else "Flashlight off.")
        } catch (e: Exception) {
            say("I couldn't control the flashlight.")
        }
    }

    private fun volume(t: String) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val n = Regex("""(\d{1,3})""").find(t)?.groupValues?.get(1)?.toInt()
        when {
            n != null -> am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * n.coerceIn(0, 100)) / 100, AudioManager.FLAG_SHOW_UI)
            "up" in t || "increase" in t || "raise" in t || "louder" in t ->
                repeat(3) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            "mute" in t -> am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
            else -> repeat(3) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
        }
        say("Done.")
    }

    private fun alarm(h: String, m: String, ap: String) {
        var hour = h.toInt()
        val a = ap.replace(" ", "")
        if (a.startsWith("p") && hour < 12) hour += 12
        if (a.startsWith("a") && hour == 12) hour = 0
        val min = if (m.isEmpty()) 0 else m.toInt()
        val ok = launch(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, min).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        )
        say(if (ok) "Alarm set for %d:%02d.".format(hour, min) else "I couldn't set the alarm.")
    }

    // ---------------- helpers ----------------
    private fun norm(n: String): String {
        val d = n.filter { it.isDigit() }.trimStart('0')
        return if (d.length == 10) "91$d" else d
    }

    private fun lookup(name: String): String? {
        val digits = name.filter { it.isDigit() }
        if (digits.length >= 8) return norm(digits)
        if (ctx.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
                ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%$name%"), null
        )?.use { c -> if (c.moveToFirst()) return norm(c.getString(0)) }
        return null
    }

    private fun fmt(v: Double): String =
        if (v == floor(v) && abs(v) < 1e15) v.toLong().toString()
        else "%.4f".format(v).trimEnd('0').trimEnd('.')

    private fun calc(e: String): Double? {
        var s = e
        for ((a, b) in listOf(
            "multiplied by" to "*", "times" to "*", " into " to "*", " x " to "*",
            "divided by" to "/", " over " to "/", "plus" to "+", "minus" to "-"
        )) s = s.replace(a, b)
        s = s.filter { it.isDigit() || it in ".+-*/() " }
        if (!s.any { it.isDigit() } || !s.any { it in "+-*/" }) return null
        return try { P(s).expr() } catch (ex: Exception) { null }
    }

    private class P(val s: String) {
        var i = 0
        fun peek(): Char = if (i < s.length) s[i] else '\u0000'
        fun ws() { while (peek() == ' ') i++ }
        fun expr(): Double {
            var v = term()
            while (true) {
                ws()
                when (peek()) {
                    '+' -> { i++; v += term() }
                    '-' -> { i++; v -= term() }
                    else -> return v
                }
            }
        }
        fun term(): Double {
            var v = fac()
            while (true) {
                ws()
                when (peek()) {
                    '*' -> { i++; v *= fac() }
                    '/' -> { i++; v /= fac() }
                    else -> return v
                }
            }
        }
        fun fac(): Double {
            ws()
            if (peek() == '-') { i++; return -fac() }
            if (peek() == '(') {
                i++
                val v = expr()
                ws()
                if (peek() == ')') i++
                return v
            }
            val st = i
            while (peek().isDigit() || peek() == '.') i++
            return s.substring(st, i).toDouble()
        }
    }
}
