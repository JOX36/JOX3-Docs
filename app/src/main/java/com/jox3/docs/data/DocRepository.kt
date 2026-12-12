package com.jox3.docs.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Guarda la lista de recientes, los documentos escaneados y se encarga de
 * dejar accesible cualquier archivo que llegue desde otra app.
 */
class DocRepository(private val ctx: Context) {

    private val prefs = ctx.getSharedPreferences("docs", Context.MODE_PRIVATE)
    val scansDir: File = File(ctx.filesDir, "escaneos").apply { mkdirs() }
    private val receivedDir: File = File(ctx.filesDir, "recibidos").apply { mkdirs() }

    // ---------- Recientes ----------

    fun recents(): List<DocItem> {
        val raw = prefs.getString(KEY_RECENTS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                val item = DocItem(
                    uri = o.getString("uri"),
                    name = o.getString("name"),
                    mime = o.optString("mime"),
                    size = o.optLong("size", -1),
                    time = o.optLong("time", 0),
                )
                // Si era un archivo interno que ya no existe, no se muestra
                val u = Uri.parse(item.uri)
                if (u.scheme == "file" && !File(u.path ?: "").exists()) null else item
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addRecent(item: DocItem) {
        val list = recents().filterNot { it.uri == item.uri }.toMutableList()
        list.add(0, item.copy(time = System.currentTimeMillis()))
        saveRecents(list.take(MAX_RECENTS))
    }

    fun removeRecent(uri: String) {
        saveRecents(recents().filterNot { it.uri == uri })
    }

    private fun saveRecents(list: List<DocItem>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("uri", it.uri)
                    .put("name", it.name)
                    .put("mime", it.mime)
                    .put("size", it.size)
                    .put("time", it.time)
            )
        }
        prefs.edit().putString(KEY_RECENTS, arr.toString()).apply()
    }

    // ---------- Escaneos ----------

    fun scans(): List<DocItem> =
        (scansDir.listFiles { f -> f.isFile && f.extension.equals("pdf", true) } ?: emptyArray())
            .sortedByDescending { it.lastModified() }
            .map { itemForFile(it) }

    fun itemForFile(f: File): DocItem = DocItem(
        uri = Uri.fromFile(f).toString(),
        name = f.name,
        mime = guessMime(f.name),
        size = f.length(),
        time = f.lastModified(),
    )

    fun defaultScanName(): String =
        "Escaneo " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date())

    fun isScan(item: DocItem): Boolean {
        val u = Uri.parse(item.uri)
        return u.scheme == "file" && (u.path ?: "").startsWith(scansDir.absolutePath)
    }

    var straightenByDefault: Boolean
        get() = prefs.getBoolean("straighten", true)
        set(v) = prefs.edit().putBoolean("straighten", v).apply()

    var lastFilter: ScanFilter
        get() = runCatching { ScanFilter.valueOf(prefs.getString("filter", null) ?: "") }.getOrDefault(ScanFilter.ENHANCED)
        set(v) = prefs.edit().putString("filter", v.name).apply()

    var lastQuality: ScanQuality
        get() = runCatching { ScanQuality.valueOf(prefs.getString("quality", null) ?: "") }.getOrDefault(ScanQuality.HIGH)
        set(v) = prefs.edit().putString("quality", v.name).apply()

    /** Vista previa de una página con el filtro elegido (tamaño reducido). */
    suspend fun preview(uri: Uri, straighten: Boolean, filter: ScanFilter, maxSide: Int): android.graphics.Bitmap? =
        withContext(Dispatchers.Default) {
            try {
                var bmp = decodeScaled(uri, maxSide) ?: return@withContext null
                if (straighten) {
                    val f = ScanProcessor.straighten(bmp)
                    if (f !== bmp) { bmp.recycle(); bmp = f }
                }
                val out = ScanFilters.apply(bmp, filter)
                if (out !== bmp) bmp.recycle()
                out
            } catch (e: Throwable) {
                null
            }
        }

    /** Crea un PDF nuevo con las fotos del escáner. */
    suspend fun createScan(
        name: String,
        images: List<Uri>,
        straighten: Boolean,
        filter: ScanFilter,
        quality: ScanQuality,
        onProgress: (String) -> Unit,
    ): File = withContext(Dispatchers.Default) {
        val pages = images.mapIndexed { i, uri ->
            onProgress("Procesando página ${i + 1} de ${images.size}…")
            preparePage(uri, straighten, filter, quality)
        }
        val out = uniqueFile(scansDir, cleanFileName(name).ifEmpty { defaultScanName() } + ".pdf")
        JpegPdfWriter.write(pages, out)
        out
    }

    /** Agrega páginas nuevas al final de un escaneo existente. */
    suspend fun appendToScan(
        item: DocItem,
        images: List<Uri>,
        straighten: Boolean,
        filter: ScanFilter,
        quality: ScanQuality,
        onProgress: (String) -> Unit,
    ): DocItem = withContext(Dispatchers.Default) {
        val file = File(Uri.parse(item.uri).path ?: throw IOException("Archivo no válido"))
        val added = images.mapIndexed { i, uri ->
            onProgress("Procesando página nueva ${i + 1} de ${images.size}…")
            preparePage(uri, straighten, filter, quality)
        }
        onProgress("Guardando…")
        val tmp = File(file.parentFile, ".tmp-${System.currentTimeMillis()}.pdf")
        try {
            // Las páginas que ya tenía se conservan tal cual (sin perder calidad)
            PdfTools.appendJpegPages(ctx, file, added, tmp)
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
        if (!file.delete() || !tmp.renameTo(file)) {
            tmp.delete()
            throw IOException("No se pudo guardar el documento")
        }
        removeRecent(item.uri)
        itemForFile(file)
    }

    /** Convierte fotos (de la galería o de archivos) en un PDF nuevo. */
    suspend fun imagesToPdf(
        name: String,
        images: List<Uri>,
        onProgress: (String) -> Unit,
    ): File = withContext(Dispatchers.Default) {
        val pages = images.mapIndexed { i, uri ->
            onProgress("Agregando imagen ${i + 1} de ${images.size}…")
            preparePage(uri, false, ScanFilter.ORIGINAL, ScanQuality.HIGH)
        }
        val out = uniqueFile(scansDir, cleanFileName(name).ifEmpty { "Imágenes" } + ".pdf")
        JpegPdfWriter.write(pages, out)
        out
    }

    /** Archivo nuevo (sin repetir nombre) dentro de "Mis archivos". */
    fun newOutputFile(name: String): File =
        uniqueFile(scansDir, cleanFileName(name).ifEmpty { "Documento" } + ".pdf")

    private fun preparePage(uri: Uri, straighten: Boolean, filter: ScanFilter, quality: ScanQuality): JpegPdfWriter.Page {
        var bmp = decodeScaled(uri, quality.maxSide) ?: throw IOException("No se pudo leer una página")
        if (straighten) {
            val fixed = try {
                ScanProcessor.straighten(bmp)
            } catch (e: OutOfMemoryError) {
                bmp
            }
            if (fixed !== bmp) {
                bmp.recycle(); bmp = fixed
            }
        }
        if (filter != ScanFilter.ORIGINAL) {
            val filtered = try {
                ScanFilters.apply(bmp, filter)
            } catch (e: OutOfMemoryError) {
                bmp
            }
            if (filtered !== bmp) {
                bmp.recycle(); bmp = filtered
            }
        }
        val bytes = java.io.ByteArrayOutputStream()
        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality.jpeg, bytes)
        val page = JpegPdfWriter.Page(bytes.toByteArray(), bmp.width, bmp.height)
        bmp.recycle()
        return page
    }

    private fun decodeScaled(uri: Uri, maxSide: Int): android.graphics.Bitmap? {
        // En Android 9+ ImageDecoder respeta la orientación de la foto (EXIF)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val decoded = try {
                val src = android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)
                android.graphics.ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    val side = maxOf(info.size.width, info.size.height)
                    var sample = 1
                    while (side / (sample * 2) >= maxSide) sample *= 2
                    decoder.setTargetSampleSize(sample)
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: Exception) {
                null
            }
            if (decoded != null) return fitInside(decoded, maxSide)
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val decoded = ctx.contentResolver.openInputStream(uri)?.use {
            android.graphics.BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        return fitInside(decoded, maxSide)
    }

    private fun fitInside(decoded: android.graphics.Bitmap, maxSide: Int): android.graphics.Bitmap {
        val scaled = fitScaled(decoded, maxSide)
        // Fondo blanco (las imágenes PNG transparentes quedarían negras en JPEG)
        val out = android.graphics.Bitmap.createBitmap(scaled.width, scaled.height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.drawBitmap(scaled, 0f, 0f, null)
        scaled.recycle()
        return out
    }

    private fun fitScaled(decoded: android.graphics.Bitmap, maxSide: Int): android.graphics.Bitmap {
        val side = maxOf(decoded.width, decoded.height)
        if (side <= maxSide) return decoded
        val f = maxSide.toFloat() / side
        val scaled = android.graphics.Bitmap.createScaledBitmap(
            decoded, (decoded.width * f).toInt().coerceAtLeast(1), (decoded.height * f).toInt().coerceAtLeast(1), true
        )
        if (scaled !== decoded) decoded.recycle()
        return scaled
    }

    private fun cleanFileName(n: String) =
        n.trim().removeSuffix(".pdf").replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()

    fun renameScan(item: DocItem, newName: String): DocItem? {
        val f = File(Uri.parse(item.uri).path ?: return null)
        var clean = newName.trim().replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()
        if (clean.isEmpty()) return null
        if (!clean.endsWith(".pdf", true)) clean += ".pdf"
        val target = File(f.parentFile, clean)
        if (target.exists() && target != f) return null
        if (!f.renameTo(target)) return null
        removeRecent(item.uri)
        return itemForFile(target)
    }

    fun deleteScan(item: DocItem) {
        File(Uri.parse(item.uri).path ?: return).delete()
        removeRecent(item.uri)
    }

    // ---------- Abrir archivos de otras apps ----------

    /**
     * Prepara un archivo para abrirlo. Si Android nos deja conservar el permiso,
     * se usa directo; si no (por ejemplo, desde WhatsApp), se copia a la app
     * para que siga funcionando en "Recientes".
     */
    suspend fun import(uri: Uri): DocItem = withContext(Dispatchers.IO) {
        var name: String? = null
        var size = -1L
        if (uri.scheme == "content") {
            try {
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (n >= 0) name = c.getString(n)
                        if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                    }
                }
            } catch (_: Exception) {
            }
        } else if (uri.scheme == "file") {
            val f = File(uri.path ?: "")
            name = f.name
            size = f.length()
        }

        var mime = ctx.contentResolver.getType(uri)
        var finalName = name?.takeIf { it.isNotBlank() } ?: (uri.lastPathSegment ?: "documento")
        if (!finalName.contains('.') && mime != null) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { finalName = "$finalName.$it" }
        }
        if (mime.isNullOrBlank() || mime == "application/octet-stream") mime = guessMime(finalName)

        // ¿Es un archivo propio de la app?
        if (uri.scheme == "file" && (uri.path ?: "").startsWith(ctx.filesDir.absolutePath)) {
            return@withContext DocItem(uri.toString(), finalName, mime, size, System.currentTimeMillis())
        }

        val persisted = uri.scheme == "content" && try {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: Exception) {
            false
        }

        if (persisted) {
            DocItem(uri.toString(), finalName, mime, size, System.currentTimeMillis())
        } else {
            val out = File(receivedDir, safeName(finalName))
            copy(uri, out)
            DocItem(Uri.fromFile(out).toString(), finalName, mime, out.length(), System.currentTimeMillis())
        }
    }

    private fun copy(from: Uri, to: File) {
        val input = ctx.contentResolver.openInputStream(from) ?: throw IOException("No se pudo leer el archivo")
        input.use { i -> to.outputStream().use { o -> i.copyTo(o) } }
    }

    private fun safeName(n: String) = n.replace(Regex("[\\\\/:*?\"<>|]"), "_")

    private fun uniqueFile(dir: File, name: String): File {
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

    companion object {
        private const val KEY_RECENTS = "recents"
        private const val MAX_RECENTS = 60

        fun guessMime(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                ?: when (ext) {
                    "pdf" -> "application/pdf"
                    "txt", "log", "md" -> "text/plain"
                    "csv" -> "text/csv"
                    else -> "application/octet-stream"
                }
        }
    }
}
