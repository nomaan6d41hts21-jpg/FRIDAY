package com.friday.assistant

import android.os.Handler
import android.os.Looper

/** Shared state between the service and the screen. */
object Friday {
    val log = ArrayList<String>()
    @Volatile var state = "ONLINE"
    var listener: (() -> Unit)? = null
    private val h = Handler(Looper.getMainLooper())

    fun add(s: String) {
        h.post {
            log.add(s)
            if (log.size > 150) log.removeAt(0)
            listener?.invoke()
        }
    }

    fun set(s: String) {
        state = s
        h.post { listener?.invoke() }
    }
}
