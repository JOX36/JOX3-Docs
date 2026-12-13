package com.jox3.docs.data

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lo que se dibuja encima de una página. Las posiciones van de 0 a 1 sobre la
 * página tal como se ve (origen arriba a la izquierda).
 */
sealed class Mark {
    abstract val page: Int
}

/** Rectángulo: resaltador (semi transparente) o corrector (blanco). */
data class RectMark(
    override val page: Int,
    val l: Float, val t: Float, val r: Float, val b: Float,
    val color: Long,
    val alpha: Float,
) : Mark()

/** Trazo a mano alzada. width: relativo al ancho de la página. */
data class InkMark(
    override val page: Int,
    val points: List<Pair<Float, Float>>,
    val color: Long,
    val width: Float,
) : Mark()

/** Texto. size: tamaño de letra relativo al alto de la página. */
data class TextMark(
    override val page: Int,
    val x: Float, val y: Float,
    val text: String,
    val size: Float,
    val color: Long,
) : Mark()

/** Imagen (firma, sello o foto). */
data class ImageMark(
    override val page: Int,
    val x: Float, val y: Float, val w: Float, val h: Float,
    val file: File,
) : Mark()

/** Un campo de formulario del PDF. */
class FormField(
    val name: String,
    val label: String,
    val kind: Kind,
    val value: String,
    val options: List<String>,
) {
    enum class Kind { TEXT, CHECK, CHOICE }
}

object PdfEditor {

    private fun color(c: Long): PDColor {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        return PDColor(floatArrayOf(r, g, b), PDDeviceRGB.INSTANCE)
    }

    /** Guarda una copia del PDF con todas las marcas dibujadas. */
    suspend fun save(ctx: Context, uri: Uri, name: String, marks: List<Mark>, out: File) = withContext(Dispatchers.IO) {
        PdfTools.load(ctx, uri, name).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            val images = HashMap<File, PDImageXObject>()
            marks.groupBy { it.page }.forEach { (pageIndex, pageMarks) ->
                if (pageIndex !in 0 until doc.numberOfPages) return@forEach
                val page = doc.getPage(pageIndex)
                val box = page.cropBox
                val rot = ((page.rotation % 360) + 360) % 360
                val llx = box.lowerLeftX
                val lly = box.lowerLeftY
                val w = box.width
                val h = box.height
                // Tamaño de la página tal como se ve en pantalla
                val dispW = if (rot == 90 || rot == 270) h else w
                val dispH = if (rot == 90 || rot == 270) w else h
                // Pasa de "como se ve" (y hacia arriba) a coordenadas reales del PDF
                val m = when (rot) {
                    90 -> Matrix(0f, 1f, -1f, 0f, llx + w, lly)
                    180 -> Matrix(-1f, 0f, 0f, -1f, llx + w, lly + h)
                    270 -> Matrix(0f, -1f, 1f, 0f, llx, lly + h)
                    else -> Matrix(1f, 0f, 0f, 1f, llx, lly)
                }
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { cs ->
                    cs.saveGraphicsState()
                    cs.transform(m)
                    for (mark in pageMarks) {
                        when (mark) {
                            is RectMark -> {
                                cs.saveGraphicsState()
                                if (mark.alpha < 1f) {
                                    val gs = PDExtendedGraphicsState()
                                    gs.nonStrokingAlphaConstant = mark.alpha
                                    cs.setGraphicsStateParameters(gs)
                                }
                                cs.setNonStrokingColor(color(mark.color))
                                val x = minOf(mark.l, mark.r) * dispW
                                val top = minOf(mark.t, mark.b)
                                val bottom = maxOf(mark.t, mark.b)
                                cs.addRect(x, (1 - bottom) * dispH, kotlin.math.abs(mark.r - mark.l) * dispW, (bottom - top) * dispH)
                                cs.fill()
                                cs.restoreGraphicsState()
                            }

                            is InkMark -> {
                                if (mark.points.size < 2) continue
                                cs.saveGraphicsState()
                                cs.setStrokingColor(color(mark.color))
                                cs.setLineWidth(mark.width * dispW)
                                cs.setLineCapStyle(1)
                                cs.setLineJoinStyle(1)
                                val p0 = mark.points[0]
                                cs.moveTo(p0.first * dispW, (1 - p0.second) * dispH)
                                for (k in 1 until mark.points.size) {
                                    val p = mark.points[k]
                                    cs.lineTo(p.first * dispW, (1 - p.second) * dispH)
                                }
                                cs.stroke()
                                cs.restoreGraphicsState()
                            }

                            is TextMark -> {
                                val size = mark.size * dispH
                                val lines = mark.text.split('\n')
                                cs.setNonStrokingColor(color(mark.color))
                                lines.forEachIndexed { i, line ->
                                    val safe = Ocr.pdfSafe(line)
                                    if (safe.isEmpty()) return@forEachIndexed
                                    cs.beginText()
                                    cs.setFont(PDType1Font.HELVETICA, size)
                                    val baseline = (1 - mark.y) * dispH - size * 0.8f - i * size * 1.2f
                                    cs.newLineAtOffset(mark.x * dispW, baseline)
                                    cs.showText(safe)
                                    cs.endText()
                                }
                            }

                            is ImageMark -> {
                                val img = images.getOrPut(mark.file) {
                                    val bmp = BitmapFactory.decodeFile(mark.file.absolutePath)
                                        ?: throw IllegalStateException("No se pudo leer la imagen")
                                    val x = if (mark.file.extension.equals("png", true)) {
                                        LosslessFactory.createFromImage(doc, bmp)
                                    } else {
                                        JPEGFactory.createFromImage(doc, bmp, 0.9f)
                                    }
                                    bmp.recycle()
                                    x
                                }
                                cs.drawImage(img, mark.x * dispW, (1 - mark.y - mark.h) * dispH, mark.w * dispW, mark.h * dispH)
                            }
                        }
                    }
                    cs.restoreGraphicsState()
                }
            }
            doc.save(out)
        }
    }

    // ---------- Formularios ----------

    suspend fun readForm(ctx: Context, uri: Uri, name: String): List<FormField> = withContext(Dispatchers.IO) {
        PdfTools.load(ctx, uri, name).use { doc ->
            val form = doc.documentCatalog.acroForm ?: return@use emptyList()
            form.fieldTree.mapNotNull { f ->
                val label = (f.alternateFieldName ?: f.partialName ?: f.fullyQualifiedName ?: "Campo").trim()
                when (f) {
                    is PDCheckBox -> FormField(f.fullyQualifiedName, label, FormField.Kind.CHECK, if (f.isChecked) "1" else "", emptyList())
                    is PDRadioButton -> FormField(f.fullyQualifiedName, label, FormField.Kind.CHOICE, f.valueAsString ?: "", f.onValues.toList())
                    is PDChoice -> FormField(f.fullyQualifiedName, label, FormField.Kind.CHOICE, f.value.firstOrNull() ?: "", f.optionsDisplayValues)
                    is PDTextField -> FormField(f.fullyQualifiedName, label, FormField.Kind.TEXT, f.value ?: "", emptyList())
                    else -> null
                }
            }
        }
    }

    suspend fun fillForm(ctx: Context, uri: Uri, name: String, values: Map<String, String>, out: File) = withContext(Dispatchers.IO) {
        PdfTools.load(ctx, uri, name).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            val form = doc.documentCatalog.acroForm ?: throw IllegalStateException("Este PDF no tiene formulario")
            var needAppearances = false
            for ((key, value) in values) {
                val f = form.getField(key) ?: continue
                try {
                    when (f) {
                        is PDCheckBox -> if (value.isNotEmpty()) f.check() else f.unCheck()
                        is PDRadioButton -> if (value.isNotEmpty()) f.setValue(value)
                        is PDChoice -> if (value.isNotEmpty()) f.setValue(value)
                        is PDTextField -> f.setValue(value)
                        else -> {}
                    }
                } catch (_: Exception) {
                    // Sin fuente para dibujar el campo: se guarda el valor y el lector lo dibuja
                    f.cosObject.setString(COSName.V, value)
                    needAppearances = true
                }
            }
            if (needAppearances) form.needAppearances = true
            doc.save(out)
        }
    }
}
