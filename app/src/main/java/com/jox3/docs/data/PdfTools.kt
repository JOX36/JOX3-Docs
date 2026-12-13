package com.jox3.docs.data

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max

class WrongPasswordException : IOException("Contraseña incorrecta")
class PasswordNeededException(val fileName: String) : IOException("\"$fileName\" tiene contraseña")

/** Una página en el resultado: cuál del original y cuánto girarla. */
data class PageOp(val index: Int, val rotate: Int = 0)

enum class CompressLevel(val label: String, val quality: Float, val maxSide: Int) {
    LOW("Baja (mejor calidad)", 0.85f, 2600),
    MEDIUM("Media (recomendada)", 0.70f, 1900),
    HIGH("Alta (archivo más liviano)", 0.50f, 1400),
}

/** Herramientas de PDF con PdfBox: unir, dividir, organizar, comprimir, contraseñas. */
object PdfTools {

    @Volatile
    private var ready = false

    fun init(ctx: Context) {
        if (!ready) {
            PDFBoxResourceLoader.init(ctx.applicationContext)
            ready = true
        }
    }

    private fun memory(ctx: Context): MemoryUsageSetting =
        MemoryUsageSetting.setupMixed(48L * 1024 * 1024).setTempDir(ctx.cacheDir)

    /** Abre un PDF. Lanza PasswordNeededException o WrongPasswordException si aplica. */
    fun load(ctx: Context, uri: Uri, name: String, password: String? = null): PDDocument {
        init(ctx)
        val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("No se pudo leer \"$name\"")
        return input.use {
            try {
                PDDocument.load(it, password ?: "", memory(ctx))
            } catch (e: InvalidPasswordException) {
                if (password.isNullOrEmpty()) throw PasswordNeededException(name) else throw WrongPasswordException()
            }
        }
    }

    suspend fun pageCount(ctx: Context, uri: Uri, name: String): Int = withContext(Dispatchers.IO) {
        load(ctx, uri, name).use { it.numberOfPages }
    }

    /** Crea un PDF nuevo con las páginas indicadas (en ese orden y con ese giro). */
    suspend fun rebuild(ctx: Context, uri: Uri, name: String, ops: List<PageOp>, out: File) =
        withContext(Dispatchers.IO) {
            require(ops.isNotEmpty()) { "No quedó ninguna página" }
            load(ctx, uri, name).use { src ->
                PDDocument(memory(ctx)).use { dst ->
                    for (op in ops) {
                        val page = src.getPage(op.index)
                        val imported = dst.importPage(page)
                        imported.rotation = ((page.rotation + op.rotate) % 360 + 360) % 360
                    }
                    dst.save(out)
                }
            }
        }

    /** Guarda cada página como un PDF aparte. */
    suspend fun splitEach(ctx: Context, uri: Uri, name: String, outDir: File, baseName: String): List<File> =
        withContext(Dispatchers.IO) {
            load(ctx, uri, name).use { src ->
                (0 until src.numberOfPages).map { i ->
                    PDDocument(memory(ctx)).use { dst ->
                        dst.importPage(src.getPage(i))
                        val f = uniqueFile(outDir, "$baseName - página ${i + 1}.pdf")
                        dst.save(f)
                        f
                    }
                }
            }
        }

    suspend fun merge(ctx: Context, sources: List<Pair<Uri, String>>, out: File) = withContext(Dispatchers.IO) {
        require(sources.size >= 2) { "Elige al menos 2 PDF" }
        val opened = ArrayList<PDDocument>()
        try {
            PDDocument(memory(ctx)).use { dst ->
                for ((uri, name) in sources) {
                    val src = load(ctx, uri, name)
                    opened.add(src)
                    for (page in src.pages) dst.importPage(page)
                }
                dst.save(out)
            }
        } finally {
            opened.forEach { runCatching { it.close() } }
        }
    }

    /** Vuelve a guardar las imágenes en JPEG más liviano. Devuelve (antes, después) en bytes. */
    suspend fun compress(
        ctx: Context,
        uri: Uri,
        name: String,
        level: CompressLevel,
        out: File,
        onProgress: (String) -> Unit,
    ): Pair<Long, Long> = withContext(Dispatchers.IO) {
        val before = sizeOf(ctx, uri)
        load(ctx, uri, name).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            val total = doc.numberOfPages
            doc.pages.forEachIndexed { i, page ->
                onProgress("Comprimiendo página ${i + 1} de $total…")
                val res = page.resources ?: return@forEachIndexed
                for (xName in res.xObjectNames.toList()) {
                    val xo = try {
                        res.getXObject(xName)
                    } catch (_: Exception) {
                        null
                    }
                    if (xo !is PDImageXObject || xo.isStencil) continue
                    try {
                        val oldLen = xo.cosObject.length
                        var bmp: Bitmap = xo.image ?: continue
                        val side = max(bmp.width, bmp.height)
                        if (side > level.maxSide) {
                            val f = level.maxSide.toFloat() / side
                            val scaled = Bitmap.createScaledBitmap(
                                bmp,
                                (bmp.width * f).toInt().coerceAtLeast(1),
                                (bmp.height * f).toInt().coerceAtLeast(1),
                                true,
                            )
                            if (scaled !== bmp) bmp.recycle()
                            bmp = scaled
                        }
                        val jpg = JPEGFactory.createFromImage(doc, bmp, level.quality)
                        bmp.recycle()
                        if (jpg.cosObject.length < oldLen) res.put(xName, jpg)
                    } catch (_: Throwable) {
                        // Imagen que no se puede convertir: se deja igual
                    }
                }
            }
            onProgress("Guardando…")
            doc.save(out)
        }
        before to out.length()
    }

    suspend fun protect(ctx: Context, uri: Uri, name: String, password: String, out: File) =
        withContext(Dispatchers.IO) {
            load(ctx, uri, name).use { doc ->
                if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
                val policy = StandardProtectionPolicy(password, password, AccessPermission())
                policy.encryptionKeyLength = 128
                doc.protect(policy)
                doc.save(out)
            }
        }

    suspend fun unlock(ctx: Context, uri: Uri, name: String, password: String, out: File) =
        withContext(Dispatchers.IO) {
            load(ctx, uri, name, password).use { doc ->
                doc.isAllSecurityToBeRemoved = true
                doc.save(out)
            }
        }

    suspend fun isEncrypted(ctx: Context, uri: Uri, name: String): Boolean = withContext(Dispatchers.IO) {
        try {
            load(ctx, uri, name).use { it.isEncrypted }
        } catch (_: PasswordNeededException) {
            true
        }
    }

    /** Agrega páginas-foto (JPEG) al final de un PDF, sin tocar las que ya tiene. */
    fun appendJpegPages(ctx: Context, file: File, pages: List<JpegPdfWriter.Page>, out: File) {
        init(ctx)
        PDDocument.load(file, memory(ctx)).use { doc ->
            if (doc.isEncrypted) doc.isAllSecurityToBeRemoved = true
            for (p in pages) {
                val (w, h) = JpegPdfWriter.pageSizePt(p.width, p.height)
                val page = PDPage(PDRectangle(w, h))
                doc.addPage(page)
                val img = JPEGFactory.createFromByteArray(doc, p.jpeg)
                PDPageContentStream(doc, page).use { cs ->
                    cs.drawImage(img, 0f, 0f, w, h)
                    // Texto invisible (OCR) para poder buscar y copiar
                    for (run in JpegPdfWriter.textRuns(p)) {
                        try {
                            cs.beginText()
                            cs.setFont(PDType1Font.HELVETICA, run.size)
                            cs.setRenderingMode(RenderingMode.NEITHER)
                            cs.setHorizontalScaling(run.scale)
                            cs.newLineAtOffset(run.x, run.y)
                            cs.showText(run.text)
                            cs.endText()
                        } catch (_: Exception) {
                            runCatching { cs.endText() }
                        }
                    }
                }
            }
            doc.save(out)
        }
    }

    /** Texto de cada página (vacío si la página es solo imagen). */
    suspend fun extractText(ctx: Context, uri: Uri, name: String, password: String? = null): List<String> =
        withContext(Dispatchers.IO) {
            load(ctx, uri, name, password).use { doc ->
                val stripper = PDFTextStripper()
                (1..doc.numberOfPages).map { n ->
                    stripper.startPage = n
                    stripper.endPage = n
                    try {
                        stripper.getText(doc).trim()
                    } catch (_: Exception) {
                        ""
                    }
                }
            }
        }

    fun sizeOf(ctx: Context, uri: Uri): Long = try {
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
    } catch (_: Exception) {
        -1
    }

    fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        var i = 2
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "")
        while (f.exists()) {
            f = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        return f
    }

    /** "1-3, 5, 8-" → índices 0-based. Devuelve null si el texto no es válido. */
    fun parseRanges(text: String, total: Int): List<Int>? {
        val result = ArrayList<Int>()
        val parts = text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        for (p in parts) {
            val m = Regex("^(\\d*)\\s*-\\s*(\\d*)$").find(p)
            if (m != null) {
                val a = m.groupValues[1].toIntOrNull() ?: 1
                val b = m.groupValues[2].toIntOrNull() ?: total
                if (a < 1 || b > total || a > b) return null
                for (i in a..b) result.add(i - 1)
            } else {
                val n = p.toIntOrNull() ?: return null
                if (n < 1 || n > total) return null
                result.add(n - 1)
            }
        }
        return result
    }
}
