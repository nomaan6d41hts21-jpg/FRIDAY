package com.friday.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Optional chat brain (free Gemini key). Used only when no built-in command matches. */
object Brain {
    private const val SYS =
        "You are F.R.I.D.A.Y., a witty, concise voice assistant on the user's Android phone. " +
        "Answer in one or two short spoken sentences, no markdown."

    fun ask(ctx: Context, q: String, cb: (String) -> Unit) {
        val key = ctx.getSharedPreferences("f", 0).getString("key", "") ?: ""
        if (key.isBlank()) {
            cb("I don't know that command yet. Add a free Gemini key with the AI KEY button and I can chat about anything.")
            return
        }
        Thread {
            val r = try {
                val c = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent")
                    .openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("x-goog-api-key", key)
                c.doOutput = true
                c.connectTimeout = 10000
                c.readTimeout = 20000
                val body = JSONObject().put(
                    "contents", JSONArray().put(
                        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "$SYS\n\nUser: $q")))
                    )
                )
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val ok = c.responseCode in 200..299
                val txt = (if (ok) c.inputStream else c.errorStream).bufferedReader().readText()
                if (!ok) "The AI service returned error ${c.responseCode}."
                else JSONObject(txt).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0)
                    .getString("text").trim()
            } catch (e: Exception) {
                "I couldn't reach the AI: ${e.message}"
            }
            Handler(Looper.getMainLooper()).post { cb(r) }
        }.start()
    }
}
