package com.jox3.docs.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.DocRepository
import com.jox3.docs.data.ImageMark
import com.jox3.docs.data.InkMark
import com.jox3.docs.data.Mark
import com.jox3.docs.data.PdfEditor
import com.jox3.docs.data.RectMark
import com.jox3.docs.data.TextMark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private enum class EditTool(val label: String) {
    MOVE("Mover"),
    TEXT("Texto"),
    HIGHLIGHT("Resaltar"),
    PEN("Dibujar"),
    WHITEOUT("Corrector"),
    REPLACE("Cambiar texto"),
    SIGN("Firma"),
    IMAGE("Imagen"),
}

private val inkColors = listOf(0xFF000000, 0xFF1565C0, 0xFFD32F2F, 0xFF2E7D32)
private val highlightColors = listOf(0xFFFFEB3B, 0xFF76FF03, 0xFFFF80AB, 0xFF40C4FF)

private fun Long.toColor() = Color(this.toInt() or 0xFF000000.toInt())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    repo: DocRepository,
    item: DocItem,
    onClose: () -> Unit,
    onSaved: (DocItem) -> Unit,
    onForm: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val marks = remember { mutableStateListOf<Mark>() }
    var hasForm by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        hasForm = try {
            PdfEditor.readForm(ctx, Uri.parse(item.uri), item.name).isNotEmpty()
        } catch (_: Throwable) {
            false
        }
    }
    var tool by remember { mutableStateOf(EditTool.MOVE) }
    var color by remember { mutableStateOf(inkColors[0]) }
    var hlColor by remember { mutableStateOf(highlightColors[0]) }
    var penWidth by remember { mutableFloatStateOf(0.004f) }
    var page by remember { mutableIntStateOf(0) }
    var selected by remember { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmExit by remember { mutableStateOf(false) }

    // Texto: diálogo para escribir (nuevo, editar o reemplazar)
    class TextRequest(val x: Float, val y: Float, val editIndex: Int, val initial: String, val size: Float, val cover: RectMark?)
    var textRequest by remember { mutableStateOf<TextRequest?>(null) }

    // Firmas e imágenes
    var pendingImage by remember { mutableStateOf<File?>(null) }
    var showSignatures by remember { mutableStateOf(false) }
    var drawSignature by remember { mutableStateOf(false) }
    val imageCache = remember { mutableStateMapOf<String, ImageBitmap>() }
    fun imageOf(f: File): ImageBitmap? {
        imageCache[f.absolutePath]?.let { return it }
        val b = BitmapFactory.decodeFile(f.absolutePath) ?: return null
        val ib = b.asImageBitmap()
        imageCache[f.absolutePath] = ib
        return ib
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val f = withContext(Dispatchers.IO) { repo.importStamp(uri) }
                if (f != null) {
                    pendingImage = f; tool = EditTool.IMAGE
                    toast(ctx, "Toca la página donde quieres ponerla")
                } else {
                    toast(ctx, "No se pudo abrir la imagen")
                }
            }
        }
    }

    // Páginas del PDF
    val renderer = remember { EditorPages() }
    var pageCount by remember { mutableIntStateOf(0) }
    var pageBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var pageAspect by remember { mutableFloatStateOf(0.707f) }
    var pageHeightPt by remember { mutableFloatStateOf(842f) }

    LaunchedEffect(Unit) {
        try {
            pageCount = withContext(Dispatchers.IO) { renderer.open(ctx, Uri.parse(item.uri)) }
        } catch (e: SecurityException) {
            error = "Este PDF tiene contraseña. Primero usa \"Quitar contraseña\" en Herramientas."
        } catch (e: Throwable) {
            error = "No se pudo abrir: ${e.message}"
        }
    }
    DisposableEffect(Unit) { onDispose { renderer.close() } }
    LaunchedEffect(page, pageCount) {
        if (pageCount == 0) return@LaunchedEffect
        val r = renderer.render(page, 1600) ?: return@LaunchedEffect
        pageAspect = r.first.width.toFloat() / r.first.height
        pageHeightPt = r.second
        pageBitmap = r.first.asImageBitmap()
    }

    fun exit() {
        if (marks.isEmpty()) onClose() else confirmExit = true
    }
    BackHandler { exit() }

    fun save() {
        busy = "Guardando…"
        scope.launch {
            try {
                val out = repo.newOutputFile(item.name.substringBeforeLast('.') + " (editado)")
                PdfEditor.save(ctx, Uri.parse(item.uri), item.name, marks.toList(), out)
                marks.clear()
                onSaved(repo.itemForFile(out))
            } catch (e: Throwable) {
                toast(ctx, "No se pudo guardar: ${e.message}")
            } finally {
                busy = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { exit() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Salir") }
                },
                title = { Text("Editar PDF") },
                actions = {
                    if (hasForm && marks.isEmpty()) TextButton(onClick = onForm) { Text("Formulario") }
                    TextButton(onClick = {
                        if (marks.isNotEmpty()) marks.removeAt(marks.size - 1)
                        selected = -1
                    }, enabled = marks.isNotEmpty()) { Text("Deshacer") }
                    Button(onClick = { save() }, enabled = marks.isNotEmpty() && busy == null) { Text("Guardar") }
                    Spacer(Modifier.width(8.dp))
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            // ---- Página ----
            BoxWithConstraints(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFFE0E3E8)),
                contentAlignment = Alignment.Center,
            ) {
                val err = error
                val bmp = pageBitmap
                if (err != null) {
                    Text(err, modifier = Modifier.padding(32.dp))
                } else if (bmp == null) {
                    CircularProgressIndicator()
                } else {
                    val maxW = maxWidth - 16.dp
                    val maxH = maxHeight - 16.dp
                    val boxW = if (maxW / maxH > pageAspect) maxH * pageAspect else maxW
                    val boxH = boxW / pageAspect
                    PageCanvas(
                        image = bmp,
                        modifier = Modifier.size(boxW, boxH),
                        marks = marks,
                        page = page,
                        tool = tool,
                        selected = selected,
                        imageOf = ::imageOf,
                        onSelect = { selected = it },
                        onAdd = { marks.add(it) },
                        onReplace = { i, m -> if (i in marks.indices) marks[i] = m },
                        onTap = { x, y ->
                            when (tool) {
                                EditTool.TEXT -> textRequest = TextRequest(x, y, -1, "", 12f / pageHeightPt, null)
                                EditTool.SIGN, EditTool.IMAGE -> {
                                    val f = pendingImage
                                    val img = f?.let { imageOf(it) }
                                    if (f == null || img == null) {
                                        if (tool == EditTool.SIGN) showSignatures = true else pickImage.launch("image/*")
                                    } else {
                                        val w = if (tool == EditTool.SIGN) 0.32f else 0.4f
                                        val h = w * img.height / img.width * pageAspect
                                        marks.add(ImageMark(page, (x - w / 2).coerceIn(0f, 1 - w), (y - h / 2).coerceIn(0f, 1 - h), w, h, f))
                                        selected = marks.size - 1
                                        tool = EditTool.MOVE
                                    }
                                }
                                else -> {}
                            }
                        },
                        onRect = { l, t, r, b ->
                            when (tool) {
                                EditTool.HIGHLIGHT -> marks.add(RectMark(page, l, t, r, b, hlColor, 0.38f))
                                EditTool.WHITEOUT -> marks.add(RectMark(page, l, t, r, b, 0xFFFFFFFF, 1f))
                                EditTool.REPLACE -> {
                                    val cover = RectMark(page, l, t, r, b, 0xFFFFFFFF, 1f)
                                    // Letra del alto del recuadro
                                    textRequest = TextRequest(l, t, -1, "", ((b - t) * 0.8f).coerceIn(5f / pageHeightPt, 0.2f), cover)
                                }
                                else -> {}
                            }
                        },
                        onInk = { pts -> marks.add(InkMark(page, pts, color, penWidth)) },
                        onEditText = { i ->
                            val m = marks.getOrNull(i) as? TextMark ?: return@PageCanvas
                            textRequest = TextRequest(m.x, m.y, i, m.text, m.size, null)
                        },
                    )
                }
            }

            // ---- Barra del elemento seleccionado ----
            val sel = marks.getOrNull(selected)
            if (sel != null && sel.page == page && (sel is TextMark || sel is ImageMark)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Seleccionado:", style = MaterialTheme.typography.labelLarge)
                    TextButton(onClick = { marks[selected] = scaled(sel, 1f / 1.15f) }) { Text("Más pequeño") }
                    TextButton(onClick = { marks[selected] = scaled(sel, 1.15f) }) { Text("Más grande") }
                    if (sel is TextMark) {
                        TextButton(onClick = { textRequest = TextRequest(sel.x, sel.y, selected, sel.text, sel.size, null) }) { Text("Editar") }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { marks.removeAt(selected); selected = -1 }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Eliminar", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            // ---- Páginas ----
            if (pageCount > 1) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    IconButton(onClick = { page--; selected = -1 }, enabled = page > 0) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Página anterior")
                    }
                    Text("Página ${page + 1} de $pageCount")
                    IconButton(onClick = { page++; selected = -1 }, enabled = page < pageCount - 1) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Página siguiente")
                    }
                }
            }
            HorizontalDivider()

            // ---- Opciones de la herramienta ----
            when (tool) {
                EditTool.PEN -> Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    ColorDots(inkColors, color) { color = it }
                    Text("Grosor", modifier = Modifier.padding(start = 8.dp))
                    Slider(value = penWidth, onValueChange = { penWidth = it }, valueRange = 0.0015f..0.012f, modifier = Modifier.weight(1f))
                }
                EditTool.HIGHLIGHT -> Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ColorDots(highlightColors, hlColor) { hlColor = it }
                    Text("Arrastra sobre el texto", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                }
                EditTool.TEXT -> Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ColorDots(inkColors, color) { color = it }
                    Text("Toca donde quieres escribir", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                }
                EditTool.WHITEOUT -> Hint("Arrastra para tapar con blanco lo que quieras borrar.")
                EditTool.REPLACE -> Hint("Arrastra un recuadro sobre el texto a cambiar y escribe el nuevo.")
                EditTool.SIGN -> Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (pendingImage != null) "Toca la página para poner la firma" else "Elige o dibuja tu firma", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showSignatures = true }) { Text("Mis firmas") }
                }
                EditTool.IMAGE -> Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (pendingImage != null) "Toca la página para poner la imagen" else "Elige una imagen o sello", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { pickImage.launch("image/*") }) { Text("Elegir imagen") }
                }
                EditTool.MOVE -> Hint("Toca un texto, firma o imagen para moverlo o cambiar su tamaño.")
            }

            // ---- Herramientas ----
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                EditTool.entries.forEach { t ->
                    FilterChip(
                        selected = tool == t,
                        onClick = {
                            tool = t
                            selected = -1
                            if (t == EditTool.SIGN) {
                                pendingImage = null; showSignatures = true
                            }
                            if (t == EditTool.IMAGE) {
                                pendingImage = null; pickImage.launch("image/*")
                            }
                        },
                        label = { Text(t.label) },
                    )
                }
            }
        }
    }

    // ---- Diálogo de texto ----
    textRequest?.let { req ->
        var text by remember(req) { mutableStateOf(req.initial) }
        var sizePt by remember(req) { mutableFloatStateOf((req.size * pageHeightPt).coerceIn(5f, 72f)) }
        AlertDialog(
            onDismissRequest = { textRequest = null },
            title = { Text(if (req.cover != null) "Nuevo texto" else if (req.editIndex >= 0) "Editar texto" else "Escribir texto") },
            text = {
                Column {
                    OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("Texto") }, minLines = 2)
                    Spacer(Modifier.height(8.dp))
                    Text("Tamaño: ${sizePt.toInt()} pt")
                    Slider(value = sizePt, onValueChange = { sizePt = it }, valueRange = 5f..72f)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val size = sizePt / pageHeightPt
                    if (text.isNotBlank()) {
                        if (req.editIndex >= 0) {
                            val old = marks.getOrNull(req.editIndex) as? TextMark
                            if (old != null) marks[req.editIndex] = old.copy(text = text, size = size)
                        } else {
                            req.cover?.let { marks.add(it) }
                            marks.add(TextMark(page, req.x, req.y, text, size, color))
                            selected = marks.size - 1
                        }
                    }
                    textRequest = null
                }) { Text("Listo") }
            },
            dismissButton = { TextButton(onClick = { textRequest = null }) { Text("Cancelar") } },
        )
    }

    if (showSignatures) {
        SignaturePicker(
            repo = repo,
            imageOf = ::imageOf,
            onPick = { f ->
                pendingImage = f; tool = EditTool.SIGN; showSignatures = false
                toast(ctx, "Toca la página donde va la firma")
            },
            onNew = { showSignatures = false; drawSignature = true },
            onDismiss = { showSignatures = false },
        )
    }

    if (drawSignature) {
        SignaturePad(
            onSave = { bmp ->
                drawSignature = false
                scope.launch {
                    val f = withContext(Dispatchers.IO) { repo.saveSignature(bmp) }
                    pendingImage = f; tool = EditTool.SIGN
                    toast(ctx, "Firma guardada. Toca la página donde va.")
                }
            },
            onDismiss = { drawSignature = false },
        )
    }

    if (confirmExit) {
        AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("¿Salir sin guardar?") },
            text = { Text("Se perderán los cambios.") },
            confirmButton = { TextButton(onClick = { confirmExit = false; onClose() }) { Text("Salir") } },
            dismissButton = { TextButton(onClick = { confirmExit = false; save() }) { Text("Guardar") } },
        )
    }

    busy?.let {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x88000000))
                .clickable(enabled = true) {},
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator()
                Spacer(Modifier.height(12.dp))
                Text(it, color = Color.White)
            }
        }
    }
}

private fun scaled(m: Mark, f: Float): Mark = when (m) {
    is TextMark -> m.copy(size = (m.size * f).coerceIn(0.004f, 0.3f))
    is ImageMark -> {
        val w = (m.w * f).coerceIn(0.03f, 1f)
        val h = m.h * (w / m.w)
        m.copy(x = (m.x + (m.w - w) / 2).coerceIn(0f, 1f - w), y = (m.y + (m.h - h) / 2).coerceIn(0f, max(0f, 1f - h)), w = w, h = h)
    }
    else -> m
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
private fun ColorDots(colors: List<Long>, selected: Long, onPick: (Long) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        colors.forEach { c ->
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(c.toColor())
                    .border(if (c == selected) 3.dp else 1.dp, if (c == selected) MaterialTheme.colorScheme.primary else Color.Gray, CircleShape)
                    .clickable { onPick(c) },
            )
        }
    }
}

// ------------------------------------------------------------------
// Lienzo de la página: dibuja las marcas y recibe los toques
// ------------------------------------------------------------------

@Composable
private fun PageCanvas(
    image: ImageBitmap,
    modifier: Modifier,
    marks: List<Mark>,
    page: Int,
    tool: EditTool,
    selected: Int,
    imageOf: (File) -> ImageBitmap?,
    onSelect: (Int) -> Unit,
    onAdd: (Mark) -> Unit,
    onReplace: (Int, Mark) -> Unit,
    onTap: (Float, Float) -> Unit,
    onRect: (Float, Float, Float, Float) -> Unit,
    onInk: (List<Pair<Float, Float>>) -> Unit,
    onEditText: (Int) -> Unit,
) {
    val measurer = rememberTextMeasurer()
    var dragRect by remember { mutableStateOf<FloatArray?>(null) }
    val livePoints = remember { mutableStateListOf<Pair<Float, Float>>() }
    val density = LocalDensity.current

    // Caja ocupada por un texto o imagen (para tocarlo), en 0..1
    fun bounds(m: Mark, w: Float, h: Float): FloatArray? = when (m) {
        is ImageMark -> floatArrayOf(m.x, m.y, m.x + m.w, m.y + m.h)
        is TextMark -> {
            val px = m.size * h
            val layout = measurer.measure(m.text, TextStyle(fontSize = with(density) { px.toSp() }))
            floatArrayOf(m.x, m.y, m.x + layout.size.width / w, m.y + layout.size.height / h)
        }
        else -> null
    }

    Box(modifier.background(Color.White)) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(tool, page, marks.size, selected) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val x0 = down.position.x / w
                        val y0 = down.position.y / h
                        // ¿Tocó un texto/imagen de esta página?
                        var hit = -1
                        if (tool == EditTool.MOVE || tool == EditTool.TEXT || tool == EditTool.SIGN || tool == EditTool.IMAGE) {
                            for (i in marks.indices.reversed()) {
                                val m = marks[i]
                                if (m.page != page) continue
                                val bb = bounds(m, w, h) ?: continue
                                val pad = 12f / w
                                if (x0 >= bb[0] - pad && x0 <= bb[2] + pad && y0 >= bb[1] - pad && y0 <= bb[3] + pad) { hit = i; break }
                            }
                        }
                        var moved = 0f
                        var lastX = x0
                        var lastY = y0
                        when {
                            hit >= 0 -> {
                                onSelect(hit)
                                down.consume()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    val d = ch.positionChange()
                                    moved += abs(d.x) + abs(d.y)
                                    val dx = d.x / w
                                    val dy = d.y / h
                                    val m = marks[hit]
                                    val nm: Mark = when (m) {
                                        is TextMark -> m.copy(x = (m.x + dx).coerceIn(0f, 0.98f), y = (m.y + dy).coerceIn(0f, 0.98f))
                                        is ImageMark -> m.copy(x = (m.x + dx).coerceIn(0f, 1f - m.w), y = (m.y + dy).coerceIn(0f, max(0f, 1f - m.h)))
                                        else -> m
                                    }
                                    onReplace(hit, nm)
                                    ch.consume()
                                }
                                if (moved < 12f && marks.getOrNull(hit) is TextMark && tool != EditTool.SIGN && tool != EditTool.IMAGE) {
                                    // Toque corto sobre un texto ya seleccionado: editarlo
                                    if (selected == hit) onEditText(hit)
                                }
                            }

                            tool == EditTool.PEN -> {
                                livePoints.clear(); livePoints.add(x0 to y0)
                                down.consume()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    livePoints.add((ch.position.x / w).coerceIn(0f, 1f) to (ch.position.y / h).coerceIn(0f, 1f))
                                    ch.consume()
                                }
                                if (livePoints.size >= 2) onInk(livePoints.toList())
                                livePoints.clear()
                            }

                            tool == EditTool.HIGHLIGHT || tool == EditTool.WHITEOUT || tool == EditTool.REPLACE -> {
                                dragRect = floatArrayOf(x0, y0, x0, y0)
                                down.consume()
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    lastX = (ch.position.x / w).coerceIn(0f, 1f)
                                    lastY = (ch.position.y / h).coerceIn(0f, 1f)
                                    dragRect = floatArrayOf(x0, y0, lastX, lastY)
                                    ch.consume()
                                }
                                dragRect = null
                                val l = min(x0, lastX); val r = max(x0, lastX)
                                val t = min(y0, lastY); val b = max(y0, lastY)
                                if ((r - l) * w > 8 && (b - t) * h > 6) onRect(l, t, r, b)
                            }

                            else -> {
                                // Toque simple
                                onSelect(-1)
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    moved += abs(ch.positionChange().x) + abs(ch.positionChange().y)
                                    if (!ch.pressed) break
                                }
                                if (moved < 20f) onTap(x0, y0)
                            }
                        }
                    }
                }
        ) {
            drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            marks.forEachIndexed { i, m ->
                if (m.page != page) return@forEachIndexed
                drawMark(m, measurer, imageOf)
                if (i == selected) {
                    bounds(m, size.width, size.height)?.let { bb ->
                        drawRect(
                            Color(0xFF1565C0),
                            topLeft = Offset(bb[0] * size.width - 4, bb[1] * size.height - 4),
                            size = Size((bb[2] - bb[0]) * size.width + 8, (bb[3] - bb[1]) * size.height + 8),
                            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f))),
                        )
                    }
                }
            }
            dragRect?.let { r ->
                val l = min(r[0], r[2]) * size.width; val t = min(r[1], r[3]) * size.height
                val w = abs(r[2] - r[0]) * size.width; val h = abs(r[3] - r[1]) * size.height
                drawRect(Color(0x551565C0), Offset(l, t), Size(w, h))
                drawRect(Color(0xFF1565C0), Offset(l, t), Size(w, h), style = Stroke(2.dp.toPx()))
            }
            if (livePoints.size >= 2) {
                val p = Path().apply {
                    moveTo(livePoints[0].first * size.width, livePoints[0].second * size.height)
                    for (k in 1 until livePoints.size) lineTo(livePoints[k].first * size.width, livePoints[k].second * size.height)
                }
                drawPath(p, Color(0xFF1565C0), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

private fun DrawScope.drawMark(m: Mark, measurer: androidx.compose.ui.text.TextMeasurer, imageOf: (File) -> ImageBitmap?) {
    val w = size.width
    val h = size.height
    when (m) {
        is RectMark -> drawRect(
            m.color.toColor().copy(alpha = m.alpha),
            Offset(min(m.l, m.r) * w, min(m.t, m.b) * h),
            Size(abs(m.r - m.l) * w, abs(m.b - m.t) * h),
        )
        is InkMark -> {
            if (m.points.size < 2) return
            val p = Path().apply {
                moveTo(m.points[0].first * w, m.points[0].second * h)
                for (k in 1 until m.points.size) lineTo(m.points[k].first * w, m.points[k].second * h)
            }
            drawPath(p, m.color.toColor(), style = Stroke(m.width * w, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        is TextMark -> drawText(
            measurer,
            m.text,
            topLeft = Offset(m.x * w, m.y * h),
            style = TextStyle(fontSize = (m.size * h).toSp(), color = m.color.toColor()),
        )
        is ImageMark -> imageOf(m.file)?.let { img ->
            drawImage(
                img,
                dstOffset = IntOffset((m.x * w).toInt(), (m.y * h).toInt()),
                dstSize = IntSize((m.w * w).toInt(), (m.h * h).toInt()),
            )
        }
    }
}

// ------------------------------------------------------------------
// Páginas del PDF para el editor
// ------------------------------------------------------------------

private class EditorPages {
    private var pfd: android.os.ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private val mutex = Mutex()

    fun open(ctx: android.content.Context, uri: Uri): Int {
        val p = ctx.contentResolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("No se pudo abrir")
        pfd = p
        val r = PdfRenderer(p)
        renderer = r
        return r.pageCount
    }

    /** Devuelve la imagen de la página y su alto en puntos. */
    suspend fun render(i: Int, width: Int): Pair<Bitmap, Float>? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val r = renderer ?: return@withLock null
            val p = r.openPage(i)
            try {
                val h = (width.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                b to p.height.toFloat()
            } finally {
                p.close()
            }
        }
    }

    fun close() {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            mutex.withLock {
                runCatching { renderer?.close() }
                runCatching { pfd?.close() }
                renderer = null
            }
        }
    }
}

// ------------------------------------------------------------------
// Firmas
// ------------------------------------------------------------------

@Composable
private fun SignaturePicker(
    repo: DocRepository,
    imageOf: (File) -> ImageBitmap?,
    onPick: (File) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    var list by remember { mutableStateOf(repo.signatures()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mis firmas") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (list.isEmpty()) Text("Aún no tienes firmas guardadas.")
                list.forEach { f ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                            .clickable { onPick(f) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val img = imageOf(f)
                        if (img != null) {
                            Image(img, contentDescription = "Firma", modifier = Modifier.weight(1f).height(56.dp))
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                        IconButton(onClick = { f.delete(); list = repo.signatures() }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Borrar firma")
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onNew) { Text("Nueva firma") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun SignaturePad(onSave: (Bitmap) -> Unit, onDismiss: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    val current = remember { mutableStateListOf<Offset>() }
    var padSize by remember { mutableStateOf(IntSize(1, 1)) }
    var inkColor by remember { mutableStateOf(0xFF0D47A1) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dibuja tu firma") },
        text = {
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(2.2f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .border(1.dp, Color.Gray, RoundedCornerShape(8.dp))
                ) {
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                padSize = size
                                awaitEachGesture {
                                    val down = awaitFirstDown()
                                    current.clear(); current.add(down.position)
                                    down.consume()
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        current.add(ch.position)
                                        ch.consume()
                                    }
                                    if (current.size >= 2) strokes.add(current.toList())
                                    current.clear()
                                }
                            }
                    ) {
                        padSize = IntSize(size.width.toInt(), size.height.toInt())
                        drawLine(Color.LightGray, Offset(16f, size.height * 0.75f), Offset(size.width - 16f, size.height * 0.75f), 1.dp.toPx())
                        (strokes + listOf(current.toList())).forEach { s ->
                            if (s.size < 2) return@forEach
                            val p = Path().apply { moveTo(s[0].x, s[0].y); for (k in 1 until s.size) lineTo(s[k].x, s[k].y) }
                            drawPath(p, inkColor.toColor(), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ColorDots(listOf(0xFF0D47A1, 0xFF000000), inkColor) { inkColor = it }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { strokes.clear() }) { Text("Borrar") }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = strokes.isNotEmpty(), onClick = {
                onSave(signatureBitmap(strokes.toList(), padSize, inkColor))
            }) { Text("Guardar firma") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Dibuja la firma en alta resolución, con fondo transparente y recortada a su tamaño. */
private fun signatureBitmap(strokes: List<List<Offset>>, pad: IntSize, color: Long): Bitmap {
    val all = strokes.flatten()
    val minX = all.minOf { it.x }; val maxX = all.maxOf { it.x }
    val minY = all.minOf { it.y }; val maxY = all.maxOf { it.y }
    val scale = 3f
    val margin = 12f
    val w = ((maxX - minX + 2 * margin) * scale).toInt().coerceAtLeast(10)
    val h = ((maxY - minY + 2 * margin) * scale).toInt().coerceAtLeast(10)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toInt()
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 3f * scale * (pad.width / 900f).coerceIn(0.8f, 2f)
        strokeCap = android.graphics.Paint.Cap.ROUND
        strokeJoin = android.graphics.Paint.Join.ROUND
    }
    for (s in strokes) {
        val path = android.graphics.Path()
        path.moveTo((s[0].x - minX + margin) * scale, (s[0].y - minY + margin) * scale)
        for (k in 1 until s.size) path.lineTo((s[k].x - minX + margin) * scale, (s[k].y - minY + margin) * scale)
        c.drawPath(path, paint)
    }
    return bmp
}
