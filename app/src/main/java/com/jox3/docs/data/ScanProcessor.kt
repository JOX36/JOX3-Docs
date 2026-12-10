package com.jox3.docs.data

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * Endereza el texto de una página escaneada.
 *
 * El papel no siempre está torcido parejo (un tiquete o una hoja doblada se
 * curva), así que la página se divide en franjas horizontales, se mide la
 * inclinación de cada una y se corrige fila por fila con un desplazamiento
 * suave. Así se arregla tanto la inclinación general como la curvatura.
 */
object ScanProcessor {

    private const val ANALYSIS_SIDE = 1000
    private const val BANDS = 8
    private const val MAX_ANGLE = 6.0
    private const val MIN_DARK = 300
    private const val MAX_DARK = 60_000

    fun straighten(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 50 || h < 50) return src

        // 1) Análisis en una copia pequeña en gris
        val scale = min(1f, ANALYSIS_SIDE.toFloat() / max(w, h))
        val aw = max(1, (w * scale).toInt())
        val ah = max(1, (h * scale).toInt())
        val small = if (scale < 1f) Bitmap.createScaledBitmap(src, aw, ah, true) else src
        val px = IntArray(aw * ah)
        small.getPixels(px, 0, aw, 0, 0, aw, ah)
        if (small !== src) small.recycle()
        val gray = IntArray(px.size) { i ->
            val c = px[i]
            ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }

        val step = max(1, ah / BANDS)
        val bandH = (ah / BANDS.toFloat() * 1.5f).toInt().coerceAtLeast(10)
        val centers = ArrayList<Float>()
        val angles = ArrayList<Double>()
        var y0 = 0
        while (y0 < ah - step / 2) {
            val y1 = min(ah, y0 + bandH)
            bandAngle(gray, aw, y0, y1)?.let {
                centers.add((y0 + y1) / 2f / scale)
                angles.add(it)
            }
            y0 += step
        }
        if (angles.isEmpty()) return src

        // Quitar mediciones raras (franjas con dibujos, sellos, etc.)
        val median = angles.sorted()[angles.size / 2]
        val keepC = ArrayList<Float>()
        val keepA = ArrayList<Double>()
        for (i in angles.indices) {
            if (abs(angles[i] - median) <= 2.5) {
                keepC.add(centers[i]); keepA.add(angles[i])
            }
        }
        if (keepA.isEmpty() || keepA.all { abs(it) < 0.2 }) return src

        // 2) Ángulo de cada fila (interpolado entre franjas)
        val rowTan = DoubleArray(h) { y -> tan(Math.toRadians(interp(y.toFloat(), keepC, keepA))) }

        // 3) Corrección fila por fila en tamaño completo
        val srcPx = IntArray(w * h)
        src.getPixels(srcPx, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        val white = -0x1 // 0xFFFFFFFF
        val cx = w / 2.0
        for (y in 0 until h) {
            val t = rowTan[y]
            val row = y * w
            for (x in 0 until w) {
                val ys = (y + (x - cx) * t).roundToInt()
                out[row + x] = if (ys in 0 until h) srcPx[ys * w + x] else white
            }
        }
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(out, 0, w, 0, 0, w, h)
        return result
    }

    private fun interp(y: Float, cs: List<Float>, ts: List<Double>): Double {
        if (y <= cs.first()) return ts.first()
        if (y >= cs.last()) return ts.last()
        for (i in 1 until cs.size) {
            if (y <= cs[i]) {
                val f = (y - cs[i - 1]) / (cs[i] - cs[i - 1])
                return ts[i - 1] + (ts[i] - ts[i - 1]) * f
            }
        }
        return ts.last()
    }

    /** Inclinación (grados) que deja los renglones de la franja más "alineados". */
    private fun bandAngle(gray: IntArray, w: Int, y0: Int, y1: Int): Double? {
        val bh = y1 - y0
        if (bh < 5) return null
        var sum = 0L
        for (y in y0 until y1) for (x in 0 until w) sum += gray[y * w + x]
        val mean = sum.toDouble() / (bh * w)
        val thr = min(128.0, mean - 40)

        var count = 0
        for (y in y0 until y1) for (x in 0 until w) if (gray[y * w + x] < thr) count++
        if (count < MIN_DARK) return null
        val every = max(1, count / MAX_DARK)
        val n = count / every + 1
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        var k = 0
        var seen = 0
        val cx = w / 2f
        val cy = bh / 2f
        for (y in y0 until y1) for (x in 0 until w) {
            if (gray[y * w + x] < thr) {
                if (seen % every == 0 && k < n) {
                    xs[k] = x - cx; ys[k] = (y - y0) - cy; k++
                }
                seen++
            }
        }

        val span = (bh + w * sin(Math.toRadians(MAX_ANGLE)) + 4).toInt() + 2
        val hist = IntArray(span)
        val off = span / 2.0

        fun score(deg: Double): Double {
            java.util.Arrays.fill(hist, 0)
            val r = Math.toRadians(deg)
            val s = sin(r)
            val c = cos(r)
            for (i in 0 until k) {
                val yy = (-xs[i] * s + ys[i] * c + off).toInt()
                if (yy in 0 until span) hist[yy]++
            }
            var total = 0.0
            for (v in hist) total += v.toDouble() * v
            return total
        }

        var best = 0.0
        var bestScore = -1.0
        var a = -MAX_ANGLE
        while (a <= MAX_ANGLE + 1e-9) {
            val sc = score(a)
            if (sc > bestScore) { bestScore = sc; best = a }
            a += 0.25
        }
        val coarse = best
        a = coarse - 0.25
        while (a <= coarse + 0.25 + 1e-9) {
            val sc = score(a)
            if (sc > bestScore) { bestScore = sc; best = a }
            a += 0.05
        }
        return best
    }
}
