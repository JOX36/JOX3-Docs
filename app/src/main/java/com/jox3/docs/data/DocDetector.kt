package com.jox3.docs.data

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Encuentra las 4 esquinas de un documento en una imagen pequeña en gris.
 *
 * Prueba dos ideas y se queda con la que mejor coincide con bordes reales:
 *  1) el papel suele ser más claro (u oscuro) que el fondo → la mancha más grande;
 *  2) el contorno del papel es la línea de bordes más grande de la imagen.
 * Si ninguna tiene bordes claros alrededor, responde null (mejor no adivinar).
 *
 * Resultado: 8 números (x,y) en orden superior-izquierda, superior-derecha,
 * inferior-derecha, inferior-izquierda, normalizados de 0 a 1.
 */
object DocDetector {

    class Result(val corners: FloatArray, val score: Float)

    /** Para fotos ya tomadas: reduce y busca el documento. */
    fun detect(bitmap: Bitmap): Result? {
        val side = 480
        val f = min(1f, side.toFloat() / max(bitmap.width, bitmap.height))
        val w = max(8, (bitmap.width * f).toInt())
        val h = max(8, (bitmap.height * f).toInt())
        val small = Bitmap.createScaledBitmap(bitmap, w, h, true)
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        if (small !== bitmap) small.recycle()
        val gray = IntArray(w * h) { i ->
            val c = px[i]
            ((c shr 16 and 0xFF) * 299 + (c shr 8 and 0xFF) * 587 + (c and 0xFF) * 114) / 1000
        }
        return detect(gray, w, h)
    }

    fun detect(gray: IntArray, w: Int, h: Int): Result? {
        if (w < 16 || h < 16) return null
        val g = blur(blur(gray, w, h, 2), w, h, 2)
        val mag = sobel(g, w, h)
        val candidates = ArrayList<IntArray>() // quads en píxeles

        val t = otsu(g)
        for (invert in booleanArrayOf(false, true)) {
            var m = BooleanArray(w * h) { if (invert) g[it] < t else g[it] > t }
            m = dilate(erode(m, w, h, 2), w, h, 2)
            val comp = largest(m, w, h) ?: continue
            val n = comp.count { it }
            if (n < 0.12 * w * h) continue
            val inner = erode(comp, w, h, 1)
            val pts = ArrayList<Long>()
            for (i in comp.indices) if (comp[i] && !inner[i]) pts.add(pack(i % w, i / w))
            val hull = hull(pts)
            if (hull.size < 4) continue
            val q = quadFromHull(hull)
            val a = area(q)
            if (a < 0.15 * w * h || n / a < 0.85) continue
            candidates.add(q)
        }

        // Método por bordes
        val thr = percentile(mag, 0.88)
        var edges = BooleanArray(w * h) { mag[it] > thr }
        edges = dilate(edges, w, h, 1)
        largest(edges, w, h)?.let { comp ->
            val pts = ArrayList<Long>()
            for (i in comp.indices) if (comp[i]) pts.add(pack(i % w, i / w))
            val hull = hull(pts)
            if (hull.size >= 4) {
                val q = quadFromHull(hull)
                if (area(q) >= 0.15 * w * h) candidates.add(q)
            }
        }

        val p90 = percentile(mag, 0.90)
        var best: IntArray? = null
        var bestScore = 0f
        for (q in candidates) {
            val s = borderScore(mag, w, h, q, p90)
            if (s > bestScore) { bestScore = s; best = q }
        }
        val q = best ?: return null
        if (bestScore < 0.6f) return null
        val out = FloatArray(8)
        for (i in 0 until 4) {
            out[i * 2] = q[i * 2].toFloat() / (w - 1)
            out[i * 2 + 1] = q[i * 2 + 1].toFloat() / (h - 1)
        }
        return Result(out, bestScore)
    }

    // ---------- utilidades ----------

    private fun pack(x: Int, y: Int): Long = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
    private fun px(p: Long) = (p shr 32).toInt()
    private fun py(p: Long) = p.toInt()

    /** Suma de una caja de (2r+1)² con bordes recortados, usando imagen integral. */
    private fun integral(a: IntArray, w: Int, h: Int): LongArray {
        val s = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) {
            var row = 0L
            for (x in 0 until w) {
                row += a[y * w + x]
                s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + row
            }
        }
        return s
    }

    private inline fun boxEach(s: LongArray, w: Int, h: Int, r: Int, f: (i: Int, sum: Long, count: Int) -> Unit) {
        for (y in 0 until h) {
            val y0 = max(0, y - r); val y1 = min(h - 1, y + r)
            for (x in 0 until w) {
                val x0 = max(0, x - r); val x1 = min(w - 1, x + r)
                val sum = s[(y1 + 1) * (w + 1) + x1 + 1] - s[y0 * (w + 1) + x1 + 1] -
                    s[(y1 + 1) * (w + 1) + x0] + s[y0 * (w + 1) + x0]
                f(y * w + x, sum, (y1 - y0 + 1) * (x1 - x0 + 1))
            }
        }
    }

    private fun blur(a: IntArray, w: Int, h: Int, r: Int): IntArray {
        val s = integral(a, w, h)
        val out = IntArray(a.size)
        boxEach(s, w, h, r) { i, sum, n -> out[i] = (sum / n).toInt() }
        return out
    }

    private fun erode(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val s = integral(IntArray(m.size) { if (m[it]) 1 else 0 }, w, h)
        val out = BooleanArray(m.size)
        boxEach(s, w, h, r) { i, sum, n -> out[i] = sum.toInt() == n }
        return out
    }

    private fun dilate(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val s = integral(IntArray(m.size) { if (m[it]) 1 else 0 }, w, h)
        val out = BooleanArray(m.size)
        boxEach(s, w, h, r) { i, sum, _ -> out[i] = sum > 0 }
        return out
    }

    private fun otsu(a: IntArray): Int {
        val hist = DoubleArray(256)
        for (v in a) hist[v.coerceIn(0, 255)]++
        val total = a.size.toDouble()
        var mt = 0.0
        for (i in 0..255) mt += i * hist[i] / total
        var w0 = 0.0; var m0 = 0.0; var best = 0.0; var bt = 128
        for (t in 0..255) {
            val p = hist[t] / total
            w0 += p; m0 += t * p
            if (w0 <= 0 || w0 >= 1) continue
            val mb = m0 / w0; val mf = (mt - m0) / (1 - w0)
            val v = w0 * (1 - w0) * (mb - mf) * (mb - mf)
            if (v > best) { best = v; bt = t }
        }
        return bt
    }

    private fun largest(m: BooleanArray, w: Int, h: Int): BooleanArray? {
        val label = IntArray(m.size)
        val stack = IntArray(m.size)
        var cur = 0; var bestLabel = 0; var bestN = 0
        for (start in m.indices) {
            if (!m[start] || label[start] != 0) continue
            cur++
            var sp = 0; stack[sp++] = start; label[start] = cur; var n = 0
            while (sp > 0) {
                val i = stack[--sp]; n++
                val x = i % w; val y = i / w
                if (x > 0 && m[i - 1] && label[i - 1] == 0) { label[i - 1] = cur; stack[sp++] = i - 1 }
                if (x < w - 1 && m[i + 1] && label[i + 1] == 0) { label[i + 1] = cur; stack[sp++] = i + 1 }
                if (y > 0 && m[i - w] && label[i - w] == 0) { label[i - w] = cur; stack[sp++] = i - w }
                if (y < h - 1 && m[i + w] && label[i + w] == 0) { label[i + w] = cur; stack[sp++] = i + w }
            }
            if (n > bestN) { bestN = n; bestLabel = cur }
        }
        if (bestLabel == 0) return null
        return BooleanArray(m.size) { label[it] == bestLabel }
    }

    private fun hull(points: List<Long>): List<Long> {
        val pts = points.distinct().sortedWith(compareBy({ px(it) }, { py(it) }))
        if (pts.size < 3) return pts
        fun cross(o: Long, a: Long, b: Long): Long =
            (px(a) - px(o)).toLong() * (py(b) - py(o)) - (py(a) - py(o)).toLong() * (px(b) - px(o))
        val lower = ArrayList<Long>()
        for (p in pts) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower[lower.size - 1], p) <= 0) lower.removeAt(lower.size - 1)
            lower.add(p)
        }
        val upper = ArrayList<Long>()
        for (p in pts.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper[upper.size - 1], p) <= 0) upper.removeAt(upper.size - 1)
            upper.add(p)
        }
        lower.removeAt(lower.size - 1); upper.removeAt(upper.size - 1)
        return lower + upper
    }

    private fun area(q: IntArray): Double {
        var s = 0.0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            s += q[i * 2].toDouble() * q[j * 2 + 1] - q[j * 2].toDouble() * q[i * 2 + 1]
        }
        return abs(s) / 2
    }

    /** Cuadrilátero de mayor área con vértices en la envolvente. */
    private fun quadFromHull(hull: List<Long>): IntArray {
        val tl = hull.minBy { px(it) + py(it) }
        val br = hull.maxBy { px(it) + py(it) }
        val tr = hull.maxBy { px(it) - py(it) }
        val bl = hull.minBy { px(it) - py(it) }
        val q = intArrayOf(px(tl), py(tl), px(tr), py(tr), px(br), py(br), px(bl), py(bl))
        var current = area(q)
        repeat(10) {
            var improved = false
            for (i in 0 until 4) {
                for (p in hull) {
                    val ox = q[i * 2]; val oy = q[i * 2 + 1]
                    q[i * 2] = px(p); q[i * 2 + 1] = py(p)
                    val a = area(q)
                    if (a > current + 0.5) { current = a; improved = true } else { q[i * 2] = ox; q[i * 2 + 1] = oy }
                }
            }
            if (!improved) return q
        }
        return q
    }

    private fun sobel(g: IntArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(g.size)
        fun at(x: Int, y: Int) = g[min(h - 1, max(0, y)) * w + min(w - 1, max(0, x))]
        for (y in 0 until h) for (x in 0 until w) {
            val gx = (at(x + 1, y - 1) + 2 * at(x + 1, y) + at(x + 1, y + 1)) - (at(x - 1, y - 1) + 2 * at(x - 1, y) + at(x - 1, y + 1))
            val gy = (at(x - 1, y + 1) + 2 * at(x, y + 1) + at(x + 1, y + 1)) - (at(x - 1, y - 1) + 2 * at(x, y - 1) + at(x + 1, y - 1))
            out[y * w + x] = sqrt((gx * gx + gy * gy).toFloat())
        }
        return out
    }

    private fun percentile(a: FloatArray, q: Double): Float {
        val sorted = a.copyOf()
        sorted.sort()
        return sorted[((sorted.size - 1) * q).roundToInt()]
    }

    /** Qué fracción de los 4 lados cae sobre bordes fuertes. */
    private fun borderScore(mag: FloatArray, w: Int, h: Int, q: IntArray, strong: Float): Float {
        var total = 0; var good = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val ax = q[i * 2].toFloat(); val ay = q[i * 2 + 1].toFloat()
            val bx = q[j * 2].toFloat(); val by = q[j * 2 + 1].toFloat()
            val n = hypot(bx - ax, by - ay).toInt()
            for (k in 0 until n) {
                val x = (ax + (bx - ax) * k / n).roundToInt()
                val y = (ay + (by - ay) * k / n).roundToInt()
                if (x < 1 || y < 1 || x >= w - 1 || y >= h - 1) continue
                var m = 0f
                for (dy in -1..1) for (dx in -1..1) m = max(m, mag[(y + dy) * w + x + dx])
                total++
                if (m > strong) good++
            }
        }
        return if (total == 0) 0f else good.toFloat() / total
    }
}
