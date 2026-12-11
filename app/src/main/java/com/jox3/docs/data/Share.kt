package com.jox3.docs.data

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File

/** Convierte la ruta interna en un enlace que otras apps pueden leer. */
fun shareableUri(ctx: Context, item: DocItem): Uri {
    val uri = Uri.parse(item.uri)
    return if (uri.scheme == "file") {
        FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", File(uri.path!!))
    } else {
        uri
    }
}

fun shareDoc(ctx: Context, item: DocItem) {
    try {
        val uri = shareableUri(ctx, item)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = item.mime.ifBlank { "*/*" }
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, item.name)
            clipData = ClipData.newRawUri(item.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Compartir ${item.name}"))
    } catch (e: Exception) {
        Toast.makeText(ctx, "No se pudo compartir: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

/** Comparte varios archivos a la vez (WhatsApp, Gmail, Drive…). */
fun shareDocs(ctx: Context, items: List<DocItem>) {
    if (items.isEmpty()) return
    if (items.size == 1) {
        shareDoc(ctx, items[0]); return
    }
    try {
        val uris = ArrayList(items.map { shareableUri(ctx, it) })
        val mimes = items.map { it.mime.ifBlank { "*/*" } }.distinct()
        val type = when {
            mimes.size == 1 -> mimes[0]
            mimes.all { it.startsWith("image/") } -> "image/*"
            else -> "*/*"
        }
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            this.type = type
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            val clip = ClipData.newRawUri(items[0].name, uris[0])
            for (i in 1 until uris.size) clip.addItem(ClipData.Item(uris[i]))
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Compartir ${items.size} archivos"))
    } catch (e: Exception) {
        Toast.makeText(ctx, "No se pudo compartir: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

fun openWithOtherApp(ctx: Context, item: DocItem) {
    try {
        val uri = shareableUri(ctx, item)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mime.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(view, "Abrir con"))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(ctx, "No hay otra app para abrir este archivo", Toast.LENGTH_LONG).show()
    } catch (e: Exception) {
        Toast.makeText(ctx, "No se pudo abrir: ${e.message}", Toast.LENGTH_LONG).show()
    }
}
