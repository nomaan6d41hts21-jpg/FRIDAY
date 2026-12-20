package com.friday.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Animated black + cyan/orange 3D orbital core, ported from the laptop HUD. */
class HudView(c: Context) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val rnd = Random(7)
    private val A = intArrayOf(0x00, 0xD9, 0xFF)
    private val B = intArrayOf(0xFF, 0x8A, 0x00)

    private fun unit(): FloatArray {
        val x = rnd.nextGaussian().toFloat()
        val y = rnd.nextGaussian().toFloat()
        val z = rnd.nextGaussian().toFloat()
        val n = sqrt(x * x + y * y + z * z) + 1e-6f
        return floatArrayOf(x / n, y / n, z / n)
    }

    private val pts = Array(170) {
        val u = unit()
        val r = .45f + rnd.nextFloat() * .8f
        floatArrayOf(u[0] * r, u[1] * r, u[2] * r, if (rnd.nextFloat() < .35f) 1f else 0f)
    }
    private val spokes = Array(60) {
        val u = unit()
        floatArrayOf(u[0], u[1], u[2], .3f + rnd.nextFloat() * .2f, .8f + rnd.nextFloat() * .5f, rnd.nextFloat() * 6.28f)
    }
    // radius, tilt, azimuth, tilt speed, spin speed, arc length, secondary-colour flag
    private val rings = Array(8) { i ->
        floatArrayOf(
            .55f + rnd.nextFloat() * .45f, rnd.nextFloat() * 1.5f, rnd.nextFloat() * 6.28f,
            .2f + rnd.nextFloat() * .5f,
            (if (rnd.nextBoolean()) 1f else -1f) * (.15f + rnd.nextFloat() * .35f),
            .25f + rnd.nextFloat() * .25f, if (i % 3 == 2) 1f else 0f
        )
    }

    private var phase = 0f
    private var last = System.nanoTime()

    private fun col(c: IntArray, a: Float) =
        Color.argb((a.coerceIn(0f, 1f) * 255).toInt(), c[0], c[1], c[2])

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val now = System.nanoTime()
        val dt = min(0.1f, (now - last) / 1e9f)
        last = now
        val st = Friday.state
        val busy = st == "THINKING" || st == "SPEAKING"
        phase += dt * (if (busy) 2.6f else 1f)
        val ph = phase
        cv.drawColor(Color.BLACK)

        // grid + scan line
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1f
        p.color = col(A, .10f)
        var gx = 0f
        while (gx < w) { cv.drawLine(gx, 0f, gx, h, p); gx += 48f }
        var gy = -48f + (ph * 15) % 48
        while (gy < h) { cv.drawLine(0f, gy, w, gy, p); gy += 48f }
        val sy = (ph * 140) % h
        p.style = Paint.Style.FILL
        p.color = col(A, .35f)
        cv.drawRect(0f, sy, w, sy + 2f, p)

        // core geometry
        val cx = w / 2
        val cy = h * 0.34f
        val R = min(w * 0.36f, h * 0.18f)
        val ax = 0.55f + 0.15f * sin(ph * 0.21f)
        val ay = ph * 0.22f
        fun P(x0: Float, y0: Float, z0: Float): FloatArray {
            val c1 = cos(ay); val s1 = sin(ay)
            val x1 = x0 * c1 + z0 * s1
            val z1 = -x0 * s1 + z0 * c1
            val c2 = cos(ax); val s2 = sin(ax)
            val y2 = y0 * c2 - z1 * s2
            val z2 = y0 * s2 + z1 * c2
            val s = 1 + z2 * 0.12f
            return floatArrayOf(cx + x1 * R * s, cy + y2 * R * s, (z2 + 1) / 2)
        }

        // spokes
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.2f
        for ((i, s) in spokes.withIndex()) {
            val pulse = 1 + if (busy) 0.18f * sin(ph * 5 + s[5]) else 0.06f * sin(ph * 1.5f + s[5])
            val a = P(s[0] * s[3], s[1] * s[3], s[2] * s[3])
            val b = P(s[0] * s[4] * pulse, s[1] * s[4] * pulse, s[2] * s[4] * pulse)
            p.color = col(if (i % 3 == 0) B else A, .2f + .6f * b[2])
            cv.drawLine(a[0], a[1], b[0], b[1], p)
        }

        // particle shell
        p.style = Paint.Style.FILL
        for (q in pts) {
            val a = P(q[0], q[1], q[2])
            p.color = col(if (q[3] > 0) B else A, .3f + .7f * a[2])
            cv.drawCircle(a[0], a[1], 1.8f, p)
        }

        // rings with bright moving arcs
        val n = 40
        p.style = Paint.Style.STROKE
        for (r in rings) {
            val colr = if (r[6] > 0) B else A
            val tl = r[1] + 0.5f * sin(ph * r[3])
            val az = r[2] + ph * r[4]
            val ct = cos(tl); val stt = sin(tl); val ca = cos(az); val sa = sin(az)
            val v = Array(n + 1) { i ->
                val a = 2 * Math.PI.toFloat() * i / n
                var x = r[0] * cos(a)
                var y = r[0] * sin(a)
                val z = y * stt
                y *= ct
                val xr = x * ca - y * sa
                val yr = x * sa + y * ca
                P(xr, yr, z)
            }
            p.strokeWidth = 1.2f
            for (j in 0 until n) {
                p.color = col(colr, .15f + .4f * (v[j][2] + v[j + 1][2]) / 2)
                cv.drawLine(v[j][0], v[j][1], v[j + 1][0], v[j + 1][1], p)
            }
            val start = ((ph * 6 * (if (r[4] > 0) 1 else -1)) % n + n).toInt() % n
            p.strokeWidth = 4f
            for (j in 0 until (n * r[5]).toInt()) {
                val a = v[(start + j) % n]
                val b = v[(start + j) % n + 1]
                p.color = col(colr, .45f + .55f * (a[2] + b[2]) / 2)
                cv.drawLine(a[0], a[1], b[0], b[1], p)
            }
        }

        // centre
        val cr = R * 0.30f * (1 + 0.05f * sin(ph * 3) * (if (busy) 2 else 1))
        p.strokeWidth = 1.5f
        p.color = col(A, .35f)
        cv.drawCircle(cx, cy, cr * 1.55f, p)
        p.style = Paint.Style.FILL
        p.color = Color.BLACK
        cv.drawCircle(cx, cy, cr, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = col(A, 1f)
        cv.drawCircle(cx, cy, cr, p)
        p.strokeWidth = 5f
        cv.drawArc(cx - cr * 1.15f, cy - cr * 1.15f, cx + cr * 1.15f, cy + cr * 1.15f,
            (-ph * 90) % 360, 70f, false, p)

        p.style = Paint.Style.FILL
        p.typeface = Typeface.MONOSPACE
        p.textAlign = Paint.Align.CENTER
        p.color = col(A, 1f)
        p.textSize = R * 0.13f
        p.isFakeBoldText = true
        cv.drawText("F.R.I.D.A.Y", cx, cy - 4f, p)
        p.isFakeBoldText = false
        p.textSize = R * 0.09f
        p.color = col(A, .7f)
        cv.drawText(st, cx, cy + R * 0.12f, p)

        // waveform
        val wy = cy + R * 1.5f
        val bars = 36
        val step = (w * 0.8f) / bars
        p.strokeWidth = 5f
        p.style = Paint.Style.STROKE
        p.color = col(A, 1f)
        for (i in 0 until bars) {
            val hh = if (busy) 6 + 34 * abs(sin(ph * 4 + i * 0.5f)) * (0.4f + 0.6f * rnd.nextFloat())
            else 4 + 8 * abs(sin(ph * 1.5f + i * 0.3f))
            val x = w * 0.1f + i * step
            cv.drawLine(x, wy - hh, x, wy + hh, p)
        }

        postInvalidateOnAnimation()
    }
}
