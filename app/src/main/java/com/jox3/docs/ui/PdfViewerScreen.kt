package com.jox3.docs.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.jox3.docs.data.PdfTools
import com.jox3.docs.data.WrongPasswordException
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.openWithOtherApp
import com.jox3.docs.data.shareDoc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** PDF abierto. PdfRenderer no permite trabajar en paralelo, por eso el candado. */
class PdfDoc(
    private val renderer: PdfRenderer,
    private val pfd: ParcelFileDescriptor,
    val sizes: List<Pair<Int, Int>>,
) {
    private val mutex = Mutex()
    private var closed = false
    val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 5).toInt().coerceAtLeast(16 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    suspend fun render(index: Int, widthPx: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed) return@withLock null
            val page = renderer.openPage(index)
            try {
                val w = widthPx.coerceAtLeast(1)
                val h = (w.toFloat() * page.height / page.width).toInt().coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            } finally {
                page.close()
            }
        }
    }

    fun close() {
        CoroutineScope(Dispatchers.IO).launch {
            mutex.withLock {
                if (!closed) {
                    closed = true
                    try {
                        renderer.close()
                    } catch (_: Exception) {
                    }
                    try {
                        pfd.close()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    companion object {
        suspend fun open(ctx: Context, uri: Uri): PdfDoc = withContext(Dispatchers.IO) {
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
                ?: throw IOException("No se pudo abrir el archivo")
            val renderer = try {
                PdfRenderer(pfd)
            } catch (e: Exception) {
                pfd.close()
                throw e
            }
            val sizes = (0 until renderer.pageCount).map { i ->
                val p = renderer.openPage(i)
                try {
                    p.width to p.height
                } finally {
                    p.close()
                }
            }
            PdfDoc(renderer, pfd, sizes)
        }
    }
}

private val nightFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        )
    )
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewerScreen(
    item: DocItem,
    onBack: () -> Unit,
    scanActions: ScanActions? = null,
    extras: ViewerExtras? = null,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var doc by remember { mutableStateOf<PdfDoc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var night by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var goTo by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val hScroll = rememberScrollState()

    var askPassword by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var unlocking by remember { mutableStateOf(false) }
    LaunchedEffect(item.uri) {
        try {
            doc = PdfDoc.open(ctx, Uri.parse(item.uri))
        } catch (e: SecurityException) {
            askPassword = true
        } catch (e: Exception) {
            error = "No se pudo abrir el PDF.\n${e.message ?: ""}"
        }
    }

    fun tryPassword(pwd: String) {
        unlocking = true
        passwordError = null
        scope.launch {
            try {
                val tmp = java.io.File(ctx.cacheDir, "abierto-con-clave.pdf")
                PdfTools.unlock(ctx, Uri.parse(item.uri), item.name, pwd, tmp)
                doc = PdfDoc.open(ctx, Uri.fromFile(tmp))
                askPassword = false
            } catch (e: WrongPasswordException) {
                passwordError = "Contraseña incorrecta"
            } catch (e: Throwable) {
                passwordError = "No se pudo abrir: ${e.message}"
            } finally {
                unlocking = false
            }
        }
    }
    DisposableEffect(item.uri) {
        onDispose { doc?.close() }
    }

    val total = doc?.sizes?.size ?: 0
    val current by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás")
                    }
                },
                actions = {
                    IconButton(onClick = { shareDoc(ctx, item) }) {
                        Icon(Icons.Filled.Share, contentDescription = "Compartir")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Más opciones")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (scanActions != null) {
                                DropdownMenuItem(
                                    text = { Text("Agregar páginas") },
                                    onClick = { menu = false; scanActions.onAddPages() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Agregar páginas HD") },
                                    onClick = { menu = false; scanActions.onAddPagesHd() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Renombrar") },
                                    onClick = { menu = false; renaming = true },
                                )
                                DropdownMenuItem(
                                    text = { Text("Eliminar", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menu = false; deleting = true },
                                )
                                HorizontalDivider()
                            }
                            DropdownMenuItem(
                                text = { Text("Modo noche") },
                                trailingIcon = { Checkbox(checked = night, onCheckedChange = null) },
                                onClick = { night = !night; menu = false },
                            )
                            DropdownMenuItem(
                                text = { Text("Ir a página…") },
                                enabled = total > 1,
                                onClick = { goTo = true; menu = false },
                            )
                            DropdownMenuItem(
                                text = { Text("Tamaño normal") },
                                enabled = scale != 1f,
                                onClick = { scale = 1f; menu = false },
                            )
                            if (extras != null) {
                                HorizontalDivider()
                                Tool.entries.filter { it != Tool.MERGE && it != Tool.IMAGES }.forEach { t ->
                                    DropdownMenuItem(
                                        text = { Text(t.title) },
                                        onClick = { menu = false; extras.onTool(t) },
                                    )
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Guardar copia en el celular") },
                                    onClick = { menu = false; extras.onExport() },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Abrir con otra app") },
                                onClick = { openWithOtherApp(ctx, item); menu = false },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        BoxWithConstraints(
            Modifier
                .padding(pad)
                .fillMaxSize()
                .background(if (night) Color(0xFF121212) else MaterialTheme.colorScheme.surfaceVariant)
        ) {
            val d = doc
            when {
                error != null -> Text(
                    error!!,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp),
                )

                d == null && askPassword -> Text(
                    "Este PDF tiene contraseña.",
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(32.dp),
                )

                d == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))

                else -> {
                    val viewportW = maxWidth
                    val density = LocalDensity.current
                    // Resolución de dibujo: sube con el zoom, con tope para no agotar memoria
                    val bucket = when {
                        scale < 1.5f -> 1f
                        scale < 2.5f -> 2f
                        else -> 3f
                    }
                    val renderW = with(density) { (viewportW * bucket).roundToPx() }.coerceIn(400, 2400)

                    Box(
                        Modifier
                            .fillMaxSize()
                            // Pellizco con dos dedos = zoom
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    do {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        if (event.changes.count { it.pressed } >= 2) {
                                            val zoom = event.calculateZoom()
                                            if (zoom != 1f) scale = (scale * zoom).coerceIn(1f, 4f)
                                            event.changes.forEach { it.consume() }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                            // Doble toque = acercar / alejar
                            .pointerInput(Unit) {
                                detectTapGestures(onDoubleTap = {
                                    scale = if (scale > 1.2f) 1f else 2.5f
                                })
                            }
                            .horizontalScroll(hScroll, enabled = scale > 1f)
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .width(viewportW * scale)
                                .fillMaxHeight(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(d.sizes.size) { i ->
                                PdfPage(d, i, renderW, night)
                            }
                        }
                    }

                    if (total > 0) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp),
                            shape = RoundedCornerShape(50),
                            color = Color(0xCC000000),
                            contentColor = Color.White,
                        ) {
                            Text(
                                "$current / $total",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (askPassword) {
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {},
            title = { Text("PDF con contraseña") },
            text = {
                Column {
                    Text("Escribe la contraseña para abrir \"${item.name}\".")
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = pwd,
                        onValueChange = { pwd = it },
                        label = { Text("Contraseña") },
                        singleLine = true,
                        isError = passwordError != null,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    passwordError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (unlocking) LinearProgressIndicator(Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = pwd.isNotEmpty() && !unlocking, onClick = { tryPassword(pwd) }) { Text("Abrir") }
            },
            dismissButton = { TextButton(onClick = onBack) { Text("Cancelar") } },
        )
    }

    if (renaming && scanActions != null) {
        var name by remember { mutableStateOf(item.name.removeSuffix(".pdf")) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Renombrar") },
            text = {
                NameTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Nombre del documento",
                    autoFocus = true,
                )
            },
            confirmButton = {
                TextButton(onClick = { renaming = false; scanActions.onRename(name) }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancelar") } },
        )
    }

    if (deleting && scanActions != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Eliminar escaneo") },
            text = { Text("¿Eliminar \"${item.name}\"? No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = { deleting = false; scanActions.onDelete() }) {
                    Text("Eliminar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancelar") } },
        )
    }

    if (goTo) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { goTo = false },
            title = { Text("Ir a página") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { v -> text = v.filter { it.isDigit() }.take(5) },
                    label = { Text("Página (1 a $total)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = text.toIntOrNull()
                    if (n != null && n in 1..total) {
                        scope.launch { listState.scrollToItem(n - 1) }
                    }
                    goTo = false
                }) { Text("Ir") }
            },
            dismissButton = { TextButton(onClick = { goTo = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun PdfPage(doc: PdfDoc, index: Int, renderW: Int, night: Boolean) {
    val (pw, ph) = doc.sizes[index]
    val key = "$index-$renderW"
    // Se conserva la imagen anterior mientras se dibuja la nueva (sin parpadeo al hacer zoom)
    var bmp by remember(index) { mutableStateOf(doc.cache.get(key)) }
    LaunchedEffect(key) {
        val cached = doc.cache.get(key)
        if (cached != null) {
            bmp = cached
            return@LaunchedEffect
        }
        val b = doc.render(index, renderW)
        if (b != null) {
            doc.cache.put(key, b)
            bmp = b
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .aspectRatio(pw.toFloat() / ph.toFloat().coerceAtLeast(1f))
            .shadow(2.dp)
            .background(if (night) Color.Black else Color.White)
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = "Página ${index + 1}",
                modifier = Modifier.fillMaxSize(),
                colorFilter = if (night) nightFilter else null,
            )
        }
    }
}
