package com.jox3.docs.data

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import java.nio.charset.Charset

/** Un renglón leído, con su posición en píxeles de la imagen. */
class OcrLine(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/** Lectura de texto con ML Kit (en el celular, sin internet). */
object Ocr {

    private val client by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    suspend fun lines(bmp: Bitmap): List<OcrLine> = try {
        val result = client.process(InputImage.fromBitmap(bmp, 0)).await()
        result.textBlocks.flatMap { block ->
            block.lines.mapNotNull { line ->
                val b = line.boundingBox ?: return@mapNotNull null
                val t = line.text.trim()
                if (t.isEmpty()) null else OcrLine(t, b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            }
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Texto plano en orden de lectura (de arriba abajo). */
    fun plainText(lines: List<OcrLine>): String =
        lines.sortedWith(compareBy({ (it.top / 12).toInt() }, { it.left }))
            .joinToString("\n") { it.text }

    /**
     * Propone un nombre con el título del documento: el renglón más grande
     * de la parte de arriba que tenga palabras de verdad.
     */
    fun suggestName(lines: List<OcrLine>, imageHeight: Int): String? {
        if (lines.isEmpty()) return null
        val candidates = lines.filter { l ->
            val letters = l.text.count { it.isLetter() }
            l.top < imageHeight * 0.45f && letters >= 4 && letters >= l.text.length * 0.5
        }
        val best = candidates.maxByOrNull { it.bottom - it.top } ?: return null
        var name = best.text
            .replace(Regex("[\\\\/:*?\"<>|]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (name.length > 45) name = name.take(45).substringBeforeLast(' ').ifBlank { name.take(45) }
        // Si viene TODO EN MAYÚSCULAS, se pasa a formato título
        if (name == name.uppercase() && name.any { it.isLetter() }) {
            name = name.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.titlecase() } }
        }
        return name.ifBlank { null }
    }

    private val winAnsi: Charset = Charset.forName("windows-1252")

    /** Deja solo caracteres que la fuente estándar del PDF sabe escribir. */
    fun pdfSafe(text: String): String {
        val enc = winAnsi.newEncoder()
        return buildString {
            for (ch in text) append(if (ch.code in 32..126 || (ch.code > 127 && enc.canEncode(ch))) ch else ' ')
        }.trim()
    }

    fun winAnsiBytes(text: String): ByteArray = text.toByteArray(winAnsi)

    /** Ancho aproximado en Helvetica (unidades por 1000). */
    fun approxWidth(text: String): Float {
        var w = 0f
        for (ch in text) {
            w += when {
                ch == ' ' || ch in ".,;:'!|ijlIt" -> 278f
                ch in "frJ" -> 333f
                ch in "mwMW" -> 833f
                ch.isUpperCase() -> 667f
                ch.isDigit() -> 556f
                else -> 556f
            }
        }
        return w
    }
}
