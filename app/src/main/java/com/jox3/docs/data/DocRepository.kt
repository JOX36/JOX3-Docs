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

    suspend fun saveScan(pdf: Uri): File = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())
        val out = uniqueFile(scansDir, "Escaneo $stamp.pdf")
        copy(pdf, out)
        out
    }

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
