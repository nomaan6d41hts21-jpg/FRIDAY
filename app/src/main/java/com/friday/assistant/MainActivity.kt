package com.friday.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var hud: HudView
    private lateinit var logTv: TextView
    private lateinit var scroll: ScrollView
    private val cyan = Color.parseColor("#00D9FF")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        textSize = 11f
        typeface = Typeface.MONOSPACE
        setTextColor(cyan)
        setBackgroundColor(Color.parseColor("#2200D9FF"))
        setPadding(dp(6), 0, dp(6), 0)
        minHeight = 0
        minimumHeight = dp(40)
        setOnClickListener { onClick() }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        hud = HudView(this)
        root.addView(hud, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun add(label: String, f: () -> Unit) {
            row.addView(btn(label, f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            })
        }
        add("ACCESS") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        add("OVERLAY") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        add("AI KEY") { askKey() }
        add("MIC") { FridayService.inst?.toggleMic() }
        add("QUIT") {
            stopService(Intent(this, FridayService::class.java))
            Friday.add("SYSTEM › Friday stopped. Open the app to start again.")
        }
        col.addView(row)

        col.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        logTv = TextView(this).apply {
            setTextColor(cyan)
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            addView(logTv)
        }
        col.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.27f).toInt()))

        val input = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6600D9FF"))
            hint = "Type a command…"
            typeface = Typeface.MONOSPACE
            textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEND
            setSingleLine()
        }
        val sendIt = {
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) {
                input.setText("")
                FridayService.inst?.submit(t) ?: Friday.add("SYSTEM › Service not running. Grant microphone permission and reopen.")
            }
        }
        input.setOnEditorActionListener { _, _, _ -> sendIt(); true }
        val inRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        inRow.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inRow.addView(btn("SEND") { sendIt() })
        col.addView(inRow)

        root.addView(col, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setContentView(root)

        val need = mutableListOf(
            Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 33) need.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(need.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        startFriday()
    }

    private fun startFriday() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Friday.add("SYSTEM › I need the microphone permission to hear you.")
            return
        }
        if (FridayService.inst == null) startForegroundService(Intent(this, FridayService::class.java))
    }

    override fun onResume() {
        super.onResume()
        Friday.listener = { refresh() }
        refresh()
        if (FridayService.inst == null) startFriday()
    }

    override fun onPause() {
        Friday.listener = null
        super.onPause()
    }

    private fun refresh() {
        logTv.text = Friday.log.joinToString("\n\n")
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun askKey() {
        val e = EditText(this).apply { hint = "Paste key (aistudio.google.com)" }
        AlertDialog.Builder(this)
            .setTitle("Optional free Gemini API key")
            .setMessage("Lets Friday chat and answer questions it has no built-in command for.")
            .setView(e)
            .setPositiveButton("Save") { _, _ ->
                getSharedPreferences("f", 0).edit().putString("key", e.text.toString().trim()).apply()
                Friday.add("SYSTEM › AI key saved.")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
