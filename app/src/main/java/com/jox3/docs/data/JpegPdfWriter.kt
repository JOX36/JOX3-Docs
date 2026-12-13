package com.jox3.docs.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.Locale

/**
 * Escribe un PDF donde cada página es una foto JPEG, sin volver a comprimirla.
 * Así los escaneos pesan poco y se comparten rápido por WhatsApp.
 *
 * Si la página trae texto reconocido (OCR), se escribe invisible encima de la
 * foto en su misma posición: así se puede buscar, seleccionar y copiar.
 */
object JpegPdfWriter {

    class Page(
        val jpeg: ByteArray,
        val width: Int,
        val height: Int,
        val lines: List<OcrLine> = emptyList(),
    )

    /** Resolución mínima con la que se calcula el tamaño de la hoja. */
    const val DPI = 200

    /**
     * Tamaño de la hoja en puntos. Las fotos muy grandes (alta calidad) no se
     * convierten en hojas gigantes: se limitan al ancho de una hoja A4.
     */
    fun pageSizePt(width: Int, height: Int): Pair<Float, Float> {
        val dpi = maxOf(DPI.toFloat(), width / 8.27f)
        return width * 72f / dpi to height * 72f / dpi
    }

    /** Un renglón invisible listo para el PDF: posición, tamaño de letra y escala horizontal. */
    class TextRun(val text: String, val x: Float, val y: Float, val size: Float, val scale: Float)

    /** Convierte los renglones (en píxeles) a coordenadas del PDF (puntos, origen abajo). */
    fun textRuns(p: Page): List<TextRun> {
        val (wPt, hPt) = pageSizePt(p.width, p.height)
        val k = wPt / p.width
        return p.lines.mapNotNull { l ->
            val t = Ocr.pdfSafe(l.text)
            if (t.isEmpty()) return@mapNotNull null
            val boxH = (l.bottom - l.top) * k
            val boxW = (l.right - l.left) * k
            val size = (boxH * 0.85f).coerceIn(2f, 200f)
            val natural = Ocr.approxWidth(t) * size / 1000f
            val scale = if (natural > 0) (boxW / natural * 100f).coerceIn(10f, 500f) else 100f
            TextRun(t, l.left * k, hPt - l.bottom * k + boxH * 0.15f, size, scale)
        }
    }

    fun write(pages: List<Page>, out: File) {
        require(pages.isNotEmpty())
        val hasText = pages.any { it.lines.isNotEmpty() }
        val fontObj = 3 + pages.size * 3
        out.outputStream().buffered().use { raw ->
            val os = CountingStream(raw)
            val offsets = ArrayList<Long>()
            fun obj(num: Int, body: () -> Unit) {
                while (offsets.size < num) offsets.add(0)
                offsets[num - 1] = os.count
                os.text("$num 0 obj\n")
                body()
                os.text("\nendobj\n")
            }

            os.text("%PDF-1.4\n")
            os.write(byteArrayOf('%'.code.toByte(), 0xE2.toByte(), 0xE3.toByte(), 0xCF.toByte(), 0xD3.toByte(), '\n'.code.toByte()))

            val kids = pages.indices.joinToString(" ") { "${3 + it * 3} 0 R" }
            obj(1) { os.text("<< /Type /Catalog /Pages 2 0 R >>") }
            obj(2) { os.text("<< /Type /Pages /Kids [$kids] /Count ${pages.size} >>") }

            pages.forEachIndexed { i, p ->
                val base = 3 + i * 3
                val (wF, hF) = pageSizePt(p.width, p.height)
                val wPt = fmt(wF)
                val hPt = fmt(hF)
                val font = if (hasText) " /Font << /F1 $fontObj 0 R >>" else ""
                obj(base) {
                    os.text(
                        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 $wPt $hPt] " +
                            "/Resources << /XObject << /Im0 ${base + 2} 0 R >>$font >> /Contents ${base + 1} 0 R >>"
                    )
                }
                val content = ByteArrayOutputStream()
                fun add(s: String) = content.write(s.toByteArray(Charsets.ISO_8859_1))
                add("q $wPt 0 0 $hPt 0 0 cm /Im0 Do Q\n")
                for (run in textRuns(p)) {
                    add("BT 3 Tr /F1 ${fmt(run.size)} Tf ${fmt(run.scale)} Tz 1 0 0 1 ${fmt(run.x)} ${fmt(run.y)} Tm (")
                    content.write(escape(Ocr.winAnsiBytes(run.text)))
                    add(") Tj ET\n")
                }
                val bytes = content.toByteArray()
                obj(base + 1) {
                    os.text("<< /Length ${bytes.size} >>\nstream\n")
                    os.write(bytes)
                    os.text("\nendstream")
                }
                obj(base + 2) {
                    os.text(
                        "<< /Type /XObject /Subtype /Image /Width ${p.width} /Height ${p.height} " +
                            "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length ${p.jpeg.size} >>\nstream\n"
                    )
                    os.write(p.jpeg)
                    os.text("\nendstream")
                }
            }
            if (hasText) {
                obj(fontObj) {
                    os.text("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
                }
            }

            val xref = os.count
            val size = offsets.size + 1
            val sb = StringBuilder()
            sb.append("xref\n0 $size\n0000000000 65535 f \n")
            for (o in offsets) sb.append(String.format(Locale.US, "%010d 00000 n \n", o))
            sb.append("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
            os.text(sb.toString())
            os.flush()
        }
    }

    private fun escape(b: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(b.size + 8)
        for (x in b) {
            val c = x.toInt() and 0xFF
            if (c == '('.code || c == ')'.code || c == '\\'.code) out.write('\\'.code)
            out.write(c)
        }
        return out.toByteArray()
    }

    private fun fmt(v: Float) = String.format(Locale.US, "%.2f", v)

    private class CountingStream(private val inner: OutputStream) : OutputStream() {
        var count = 0L
            private set

        override fun write(b: Int) {
            inner.write(b); count++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            inner.write(b, off, len); count += len
        }

        override fun flush() = inner.flush()

        fun text(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
    }
}
