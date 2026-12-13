package com.jox3.docs.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.DocType
import com.jox3.docs.data.openWithOtherApp
import com.jox3.docs.data.shareDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/** Opciones extra cuando el documento es uno de "Mis escaneos". */
class ScanActions(
    val onAddPages: () -> Unit,
    val onAddPagesHd: () -> Unit,
    val onRename: (String) -> Unit,
    val onDelete: () -> Unit,
)

/** Acciones comunes de los visores: guardar copia y abrir herramientas. */
class ViewerExtras(
    val onExport: () -> Unit,
    val onTool: (Tool) -> Unit,
    val onShowText: () -> Unit,
    val onMakeSearchable: () -> Unit,
    val onEdit: () -> Unit,
    val onForm: () -> Unit,
    val onToWord: () -> Unit,
)

@Composable
fun ViewerScreen(
    item: DocItem,
    onBack: () -> Unit,
    scanActions: ScanActions? = null,
    extras: ViewerExtras? = null,
) {
    when (item.type) {
        DocType.PDF -> PdfViewerScreen(item, onBack, scanActions, extras)
        DocType.IMAGE -> ImageViewerScreen(item, onBack, extras)
        DocType.TEXT -> TextViewerScreen(item, onBack)
        DocType.EXCEL -> OfficeViewerScreen(item, OfficeKind.SHEET, onBack, extras)
        DocType.WORD ->
            if (item.name.endsWith(".docx", ignoreCase = true) ||
                item.mime.contains("wordprocessingml")
            ) {
                OfficeViewerScreen(item, OfficeKind.WORD, onBack, extras)
            } else {
                UnsupportedScreen(item, onBack)
            }
        else -> UnsupportedScreen(item, onBack)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleTopBar(item: DocItem, onBack: () -> Unit, extra: @Composable () -> Unit = {}) {
    val ctx = LocalContext.current
    TopAppBar(
        title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás")
            }
        },
        actions = {
            extra()
            IconButton(onClick = { shareDoc(ctx, item) }) {
                Icon(Icons.Filled.Share, contentDescription = "Compartir")
            }
        },
    )
}

// ---------------- Imágenes ----------------

@Composable
fun ImageViewerScreen(item: DocItem, onBack: () -> Unit, extras: ViewerExtras? = null) {
    val ctx = LocalContext.current
    var image by remember { mutableStateOf<ImageBitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(item.uri) {
        try {
            image = withContext(Dispatchers.IO) { decodeImage(ctx, Uri.parse(item.uri)) }?.asImageBitmap()
            if (image == null) error = "No se pudo abrir la imagen."
        } catch (e: Exception) {
            error = "No se pudo abrir la imagen.\n${e.message ?: ""}"
        }
    }

    Scaffold(topBar = {
        SimpleTopBar(item, onBack) {
            if (extras != null) TextButton(onClick = extras.onShowText) { Text("Copiar texto") }
        }
    }) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2.5f
                        }
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            val img = image
            when {
                error != null -> Text(error!!, color = Color.White, modifier = Modifier.padding(32.dp))
                img == null -> CircularProgressIndicator()
                else -> Image(
                    bitmap = img,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer(
                            scaleX = scale,
                            scaleY = scale,
                            translationX = offset.x,
                            translationY = offset.y,
                        ),
                )
            }
        }
    }
}

private fun decodeImage(ctx: android.content.Context, uri: Uri): Bitmap? {
    val maxSide = 3000
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val src = ImageDecoder.createSource(ctx.contentResolver, uri)
        ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val side = max(info.size.width, info.size.height)
            var sample = 1
            while (side / sample > maxSide) sample *= 2
            decoder.setTargetSampleSize(sample)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val side = max(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (side / sample > maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }
}

// ---------------- Texto ----------------

private const val MAX_TEXT_BYTES = 4 * 1024 * 1024

@Composable
fun TextViewerScreen(item: DocItem, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var lines by remember { mutableStateOf<List<String>?>(null) }
    var truncated by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var fontSize by remember { mutableFloatStateOf(15f) }

    LaunchedEffect(item.uri) {
        try {
            val (text, cut) = withContext(Dispatchers.IO) {
                val input = ctx.contentResolver.openInputStream(Uri.parse(item.uri))
                    ?: throw java.io.IOException("No se pudo leer")
                input.use {
                    val buf = ByteArray(MAX_TEXT_BYTES + 1)
                    var total = 0
                    while (total < buf.size) {
                        val n = it.read(buf, total, buf.size - total)
                        if (n < 0) break
                        total += n
                    }
                    val cut = total > MAX_TEXT_BYTES
                    String(buf, 0, minOf(total, MAX_TEXT_BYTES), Charsets.UTF_8) to cut
                }
            }
            truncated = cut
            lines = text.replace("\r\n", "\n").split('\n')
        } catch (e: Exception) {
            error = "No se pudo abrir el archivo.\n${e.message ?: ""}"
        }
    }

    Scaffold(topBar = {
        SimpleTopBar(item, onBack) {
            TextButton(onClick = { fontSize = (fontSize - 2f).coerceAtLeast(9f) }) { Text("A−") }
            TextButton(onClick = { fontSize = (fontSize + 2f).coerceAtMost(32f) }) { Text("A+") }
        }
    }) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            val l = lines
            when {
                error != null -> Text(error!!, modifier = Modifier.align(Alignment.Center).padding(32.dp))
                l == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> SelectionContainer {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (truncated) {
                            item {
                                Text(
                                    "Archivo muy grande: se muestran los primeros 4 MB.",
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                            }
                        }
                        itemsIndexed(l) { _, line ->
                            Text(
                                line.ifEmpty { " " },
                                fontSize = fontSize.sp,
                                lineHeight = (fontSize * 1.4f).sp,
                                fontFamily = if (item.name.endsWith(".txt", true)) FontFamily.Default else FontFamily.Monospace,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------- Aún no soportado ----------------

@Composable
fun UnsupportedScreen(item: DocItem, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val oldWord = item.type == DocType.WORD
    Scaffold(topBar = { SimpleTopBar(item, onBack) }) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TypeBadge(item.type)
            Spacer(Modifier.height(16.dp))
            Text(
                if (oldWord) "Este documento está en un formato antiguo de Word (.doc, .rtf u .odt). " +
                    "Por ahora ábrelo con otra app; los .docx sí se ven aquí."
                else "Este tipo de archivo todavía no se puede ver aquí.",
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = { openWithOtherApp(ctx, item) }, modifier = Modifier.fillMaxWidth()) {
                Text("Abrir con otra app")
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { shareDoc(ctx, item) }, modifier = Modifier.fillMaxWidth()) {
                Text("Compartir")
            }
        }
    }
}
