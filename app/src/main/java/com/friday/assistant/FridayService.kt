package com.friday.assistant

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** Always-on listener: say "Friday, ..." and it acts. Runs as a foreground service. */
class FridayService : Service(), TextToSpeech.OnInitListener {

    companion object {
        var inst: FridayService? = null
    }

    private val h = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var sr: SpeechRecognizer? = null
    private var ttsReady = false
    private var speaking = false
    var micOn = true
    private var awaitUntil = 0L
    private lateinit var cmds: Commands

    private val wake = Regex("""\b(friday|fri day|frida|fryday|fraidy)\b""")
    private val yes = Regex("""\b(confirm|yes|yeah|yep|send it|do it|go ahead|proceed)\b""")
    private val stop = setOf("stop", "stop talking", "be quiet", "quiet", "shut up")
    private val listenRun = Runnable { listen() }

    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, id: Int) = START_STICKY

    override fun onCreate() {
        super.onCreate()
        inst = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("f", "Friday", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "f")
            .setContentTitle("F.R.I.D.A.Y online")
            .setContentText("Say \"Friday\" followed by a command")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        else startForeground(1, n)
        cmds = Commands(this) { say(it) }
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            tts?.language = Locale("en", "IN")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { finished() }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { finished() }
            })
            say("Good day. All systems online. How may I help?")
        } else {
            Friday.add("SYSTEM › Text-to-speech unavailable; I'll reply on screen only.")
            later(300)
        }
    }

    private fun finished() {
        h.post {
            speaking = false
            Friday.set("ONLINE")
            later(300)
        }
    }

    private fun later(ms: Long) {
        h.removeCallbacks(listenRun)
        h.postDelayed(listenRun, ms)
    }

    fun say(text: String) {
        Friday.add("FRIDAY › $text")
        if (!ttsReady) {
            Friday.set("ONLINE")
            return
        }
        sr?.cancel()
        speaking = true
        Friday.set("SPEAKING")
        tts?.speak(text.replace("*", ""), TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime())
    }

    fun toggleMic() {
        micOn = !micOn
        Friday.add("SYSTEM › Microphone ${if (micOn) "on" else "off"}.")
        if (micOn) later(100) else sr?.cancel()
    }

    // ---------------- listening ----------------
    private fun listen() {
        if (speaking || !micOn) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Friday.add("SYSTEM › No speech recognizer found. Install or enable the Google app.")
            return
        }
        if (sr == null) {
            sr = SpeechRecognizer.createSpeechRecognizer(this)
            sr!!.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) {}
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {}
                override fun onEvent(t: Int, p: Bundle?) {}
                override fun onError(e: Int) {
                    later(if (e == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1500 else 400)
                }
                override fun onResults(r: Bundle?) {
                    val t = r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (!t.isNullOrBlank()) heard(t)
                    later(300)
                }
            })
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        try {
            sr!!.startListening(i)
        } catch (e: Exception) {
            later(2000)
        }
    }

    private fun heard(t: String) {
        val s = t.lowercase()
        val now = System.currentTimeMillis()
        val m = wake.find(s)
        val cmd: String = when {
            m != null -> s.substring(m.range.last + 1).trim(' ', ',', '.', '!', '?')
            now < awaitUntil -> s
            else -> return
        }
        awaitUntil = 0
        if (cmd.isEmpty()) {
            awaitUntil = now + 8000
            say("Yes?")
            return
        }
        Friday.add("YOU (voice) › $cmd")
        run(cmd)
    }

    /** Typed or spoken command (wake word already removed). */
    fun submit(text: String) {
        Friday.add("YOU › $text")
        run(text)
    }

    private fun run(text: String) {
        val l = text.lowercase().trim()
        if (l in stop) {
            tts?.stop()
            speaking = false
            Friday.set("ONLINE")
            later(200)
            return
        }
        if (cmds.pending != null && yes.containsMatchIn(l)) {
            cmds.confirm()
            return
        }
        cmds.pending = null
        Friday.set("THINKING")
        try {
            cmds.handle(text)
        } catch (e: Exception) {
            say("Something went wrong: ${e.message}")
        }
        if (cmds.pending != null) awaitUntil = System.currentTimeMillis() + 15000
    }

    override fun onDestroy() {
        h.removeCallbacks(listenRun)
        sr?.destroy()
        tts?.shutdown()
        inst = null
        super.onDestroy()
    }
}
