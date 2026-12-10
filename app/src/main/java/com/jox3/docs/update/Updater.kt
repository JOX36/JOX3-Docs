package com.jox3.docs.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.jox3.docs.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val version: String,
    val code: Int,
    val notes: String,
    val apkUrl: String,
)

/**
 * Revisa los releases de GitHub. Si hay una versión con número mayor,
 * la descarga y la instala encima de la actual (misma firma = sin desinstalar).
 */
object Updater {
    private const val LATEST = "https://api.github.com/repos/JOX36/JOX3-Docs/releases/latest"

    suspend fun check(): UpdateInfo? = withContext(Dispatchers.IO) {
        try {
            val c = URL(LATEST).openConnection() as HttpURLConnection
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            if (c.responseCode != 200) {
                c.disconnect()
                return@withContext null
            }
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            c.disconnect()
            val tag = json.getString("tag_name")
            val code = tag.substringAfterLast('.').toIntOrNull() ?: return@withContext null
            val assets = json.getJSONArray("assets")
            var url: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.getString("name").endsWith(".apk")) url = a.getString("browser_download_url")
            }
            if (url != null && code > BuildConfig.VERSION_CODE) {
                UpdateInfo(tag, code, cleanNotes(json.optString("body")), url)
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun cleanNotes(body: String): String =
        body.lines()
            .filterNot { it.trim().startsWith("## Detalles") }
            .joinToString("\n")
            .replace("## Novedades", "")
            .replace("**", "")
            .trim()
            .ifBlank { "Mejoras y correcciones." }

    suspend fun download(ctx: Context, info: UpdateInfo, onProgress: (Float) -> Unit): File? =
        withContext(Dispatchers.IO) {
            try {
                val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val out = File(dir, "JOX3-Docs-${info.version}.apk")
                val c = URL(info.apkUrl).openConnection() as HttpURLConnection
                c.instanceFollowRedirects = true
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                val total = c.contentLengthLong
                c.inputStream.use { input ->
                    out.outputStream().use { output ->
                        val buf = ByteArray(64 * 1024)
                        var done = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            done += n
                            if (total > 0) onProgress(done.toFloat() / total)
                        }
                    }
                }
                c.disconnect()
                out
            } catch (e: Exception) {
                null
            }
        }

    /** Devuelve false si primero hay que dar el permiso de instalar. */
    fun install(ctx: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !ctx.packageManager.canRequestPackageInstalls()
        ) {
            Toast.makeText(
                ctx,
                "Activa \"Permitir de esta fuente\" y vuelve a tocar Actualizar",
                Toast.LENGTH_LONG
            ).show()
            ctx.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return false
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(intent)
        return true
    }
}
