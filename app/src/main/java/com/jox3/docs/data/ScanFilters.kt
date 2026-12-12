package com.jox3.docs.data

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    ENHANCED("Mejorado"),
    DOCUMENT("Documento"),
    BW("Blanco y negro"),
    GRAY("Grises"),
}

enum class ScanQuality(val label: String, val maxSide: Int, val jpeg: Int) {
    NORMAL("Normal", 2600, 85),
    HIGH("Alta", 4000, 92),
    MAX("Máxima", 8000, 95),
}

/**
 * Filtros tipo "escáner profesional".
 *
 * La base es quitar la iluminación: se calcula cómo se ve el papel sin texto
 * (una versión muy reducida y suavizada) y se divide cada píxel por ese fondo.
 * Así desaparecen sombras, manchas de luz y el tono amarillo del papel, y el
 * texto queda oscuro sobre blanco.
 */
object ScanFilters {

    fun apply(src: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return src
        val w = src.width
        val h = src.height
        val bg = Background(src)

        val lutColor = levels(40, 240, 1.0)
        val lutDoc = levels(70, 230, 1.2)
        val lutGray = levels(20, 245, 1.0)

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        for (y in 0 until h) {
            src.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                val bgc = bg.at(x, y)
                val r = norm(c shr 16 and 0xFF, bgc shr 16 and 0xFF)
                val g = norm(c shr 8 and 0xFF, bgc shr 8 and 0xFF)
                val b = norm(c and 0xFF, bgc and 0xFF)
                row[x] = when (filter) {
                    ScanFilter.ENHANCED -> rgb(lutColor[r], lutColor[g], lutColor[b])
                    ScanFilter.DOCUMENT -> {
                        val l = lutDoc[(r * 299 + g * 587 + b * 114) / 1000]
                        rgb(l, l, l)
                    }
                    ScanFilter.BW -> {
                        val l = (r * 299 + g * 587 + b * 114) / 1000
                        if (l < 170) 0xFF000000.toInt() else -1
                    }
                    ScanFilter.GRAY -> {
                        val l = lutGray[(r * 299 + g * 587 + b * 114) / 1000]
                        rgb(l, l, l)
                    }
                    ScanFilter.ORIGINAL -> c
                }
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }

    private fun norm(v: Int, bg: Int): Int = min(255, v * 255 / max(bg, 1))

    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun levels(black: Int, white: Int, gamma: Double): IntArray = IntArray(256) { v ->
        val t = ((v - black).toDouble() / (white - black)).coerceIn(0.0, 1.0)
        (t.pow(gamma) * 255).toInt().coerceIn(0, 255)
    }

    /** Fondo del papel: reducido 8 veces, sin texto (máximo local) y suavizado. */
    private class Background(src: Bitmap) {
        private val sw = max(1, src.width / 8)
        private val sh = max(1, src.height / 8)
        private val fx = sw.toFloat() / src.width
        private val fy = sh.toFloat() / src.height
        private val px: IntArray

        init {
            val small = Bitmap.createScaledBitmap(src, sw, sh, true)
            val a = IntArray(sw * sh)
            small.getPixels(a, 0, sw, 0, 0, sw, sh)
            if (small !== src) small.recycle()
            var r = IntArray(a.size) { a[it] shr 16 and 0xFF }
            var g = IntArray(a.size) { a[it] shr 8 and 0xFF }
            var b = IntArray(a.size) { a[it] and 0xFF }
            r = box(maxFilter(r, 2), 3); g = box(maxFilter(g, 2), 3); b = box(maxFilter(b, 2), 3)
            px = IntArray(a.size) { (0xFF shl 24) or (r[it] shl 16) or (g[it] shl 8) or b[it] }
        }

        /** Color del fondo en (x, y) de la imagen completa, con interpolación. */
        fun at(x: Int, y: Int): Int {
            val sx = (x * fx - 0.5f).coerceIn(0f, (sw - 1).toFloat())
            val sy = (y * fy - 0.5f).coerceIn(0f, (sh - 1).toFloat())
            val x0 = sx.toInt(); val y0 = sy.toInt()
            val x1 = min(x0 + 1, sw - 1); val y1 = min(y0 + 1, sh - 1)
            val ax = sx - x0; val ay = sy - y0
            val c00 = px[y0 * sw + x0]; val c10 = px[y0 * sw + x1]
            val c01 = px[y1 * sw + x0]; val c11 = px[y1 * sw + x1]
            fun ch(shift: Int): Int {
                val v00 = c00 shr shift and 0xFF; val v10 = c10 shr shift and 0xFF
                val v01 = c01 shr shift and 0xFF; val v11 = c11 shr shift and 0xFF
                val top = v00 + (v10 - v00) * ax
                val bot = v01 + (v11 - v01) * ax
                return (top + (bot - top) * ay).toInt()
            }
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        private fun maxFilter(a: IntArray, rad: Int): IntArray {
            val tmp = IntArray(a.size)
            for (y in 0 until sh) for (x in 0 until sw) {
                var m = 0
                for (k in max(0, x - rad)..min(sw - 1, x + rad)) m = max(m, a[y * sw + k])
                tmp[y * sw + x] = m
            }
            val out = IntArray(a.size)
            for (y in 0 until sh) for (x in 0 until sw) {
                var m = 0
                for (k in max(0, y - rad)..min(sh - 1, y + rad)) m = max(m, tmp[k * sw + x])
                out[y * sw + x] = m
            }
            return out
        }

        private fun box(a: IntArray, rad: Int): IntArray {
            val tmp = IntArray(a.size)
            for (y in 0 until sh) for (x in 0 until sw) {
                var s = 0; var n = 0
                for (k in max(0, x - rad)..min(sw - 1, x + rad)) { s += a[y * sw + k]; n++ }
                tmp[y * sw + x] = s / n
            }
            val out = IntArray(a.size)
            for (y in 0 until sh) for (x in 0 until sw) {
                var s = 0; var n = 0
                for (k in max(0, y - rad)..min(sh - 1, y + rad)) { s += tmp[k * sw + x]; n++ }
                out[y * sw + x] = s / n
            }
            return out
        }
    }
}
