package com.friday.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lets Friday press buttons in other apps (WhatsApp Send, Play Store Install)
 * and do global actions (home, back, screenshot). Only acts when a command asked for it.
 */
class FridayAccess : AccessibilityService() {
    companion object {
        var inst: FridayAccess? = null
        @Volatile var want: String? = null
        @Volatile var wantUntil = 0L

        fun expect(what: String, ms: Long = 20000) {
            want = what
            wantUntil = System.currentTimeMillis() + ms
        }
    }

    override fun onServiceConnected() {
        inst = this
        Friday.add("SYSTEM › Accessibility control online.")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        inst = null
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val w = want ?: return
        if (System.currentTimeMillis() > wantUntil) {
            want = null
            return
        }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        val done = when (w) {
            "wa_send" -> pkg == "com.whatsapp" &&
                (clickId(root, "com.whatsapp:id/send") || clickDesc(root, "Send"))
            "install" -> pkg == "com.android.vending" && clickText(root, "Install")
            else -> false
        }
        if (done) {
            want = null
            Friday.add("SYSTEM › Done ($w).")
        }
    }

    private fun click(n: AccessibilityNodeInfo?): Boolean {
        var x = n
        while (x != null && !x.isClickable) x = x.parent
        return x?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    private fun clickId(root: AccessibilityNodeInfo, id: String): Boolean =
        root.findAccessibilityNodeInfosByViewId(id).firstOrNull()?.let { click(it) } ?: false

    private fun clickText(root: AccessibilityNodeInfo, t: String): Boolean =
        root.findAccessibilityNodeInfosByText(t).firstOrNull {
            it.text?.toString().equals(t, ignoreCase = true)
        }?.let { click(it) } ?: false

    private fun clickDesc(root: AccessibilityNodeInfo, d: String): Boolean {
        fun walk(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (n == null) return null
            if (n.contentDescription?.toString().equals(d, ignoreCase = true)) return n
            for (i in 0 until n.childCount) walk(n.getChild(i))?.let { return it }
            return null
        }
        return click(walk(root))
    }
}
