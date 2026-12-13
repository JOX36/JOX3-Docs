package com.jox3.docs.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jox3.docs.data.CompressLevel
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.DocRepository
import com.jox3.docs.data.PageOp
import com.jox3.docs.data.PasswordNeededException
import com.jox3.docs.data.PdfTools
import com.jox3.docs.data.WrongPasswordException
import com.jox3.docs.data.formatSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class Tool(val title: String, val subtitle: String, val badge: String, val color: Long) {
    MERGE("Unir PDF", "Junta varios PDF en uno solo", "UNIR", 0xFF1565C0),
    SPLIT("Dividir PDF", "Saca páginas o separa cada página", "DIV", 0xFF6A1B9A),
    ORGANIZE("Organizar páginas", "Girar, ordenar y quitar páginas", "ORG", 0xFF00838F),
    COMPRESS("Comprimir PDF", "Hace el archivo más liviano", "ZIP", 0xFF2E7D32),
    PROTECT("Poner contraseña", "Protege el PDF con clave", "🔒", 0xFFE65100),
    UNLOCK("Quitar contraseña", "Deja el PDF sin clave (necesitas saberla)", "🔓", 0xFF8D6E63),
    IMAGES("Fotos a PDF", "Convierte imágenes de la galería en un PDF", "IMG", 0xFFC62828),
}

class PickedFile(val uri: Uri, val name: String, val size: Long)

private fun describe(ctx: Context, uri: Uri): PickedFile {
    var name = uri.lastPathSegment ?: "archivo"
    var size = -1L
    if (uri.scheme == "content") {
        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val s = c.getColumnIndex(OpenableColumns.SIZE)
                    if (n >= 0) c.getString(n)?.let { name = it }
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
    return PickedFile(uri, name, size)
}

private fun baseName(name: String) = name.substringBeforeLast('.').ifBlank { name }

private fun errorText(e: Throwable): String = when (e) {
    is PasswordNeededException -> "${e.message}. Primero usa \"Quitar contraseña\"."
    is WrongPasswordException -> "La contraseña no es correcta."
    is OutOfMemoryError -> "El archivo es demasiado grande para este celular."
    else -> "No se pudo completar: ${e.message ?: e.javaClass.simpleName}"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    repo: DocRepository,
    preset: DocItem?,
    presetTool: Tool?,
    onBack: () -> Unit,
    onResult: (DocItem) -> Unit,
    onEdit: (Uri, Boolean) -> Unit = { _, _ -> },
    onToWord: (Uri) -> Unit = {},
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tool by remember { mutableStateOf(presetTool) }
    val files = remember {
        mutableStateListOf<PickedFile>().apply {
            if (preset != null) add(PickedFile(Uri.parse(preset.uri), preset.name, preset.size))
        }
    }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    val pickOnePdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            files.clear(); files.add(describe(ctx, uri)); error = null
        } else if (files.isEmpty() && presetTool == null) {
            tool = null
        }
    }
    val pickManyPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> if (files.none { it.uri == u }) files.add(describe(ctx, u)) }
        if (files.isEmpty() && presetTool == null) tool = null
    }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u -> if (files.none { it.uri == u }) files.add(describe(ctx, u)) }
        if (files.isEmpty() && presetTool == null) tool = null
    }

    // Editar/firmar o llenar formulario: se elige el PDF y se abre el editor
    var editForm by remember { mutableStateOf(false) }
    val pickForEdit = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onEdit(uri, editForm)
    }
    val pickForWord = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onToWord(uri)
    }

    fun choose(t: Tool) {
        tool = t
        error = null
        files.clear()
        when (t) {
            Tool.MERGE -> pickManyPdf.launch(arrayOf("application/pdf"))
            Tool.IMAGES -> pickImages.launch(arrayOf("image/*"))
            else -> pickOnePdf.launch(arrayOf("application/pdf"))
        }
    }

    fun back() {
        if (busy != null) return
        if (tool != null && presetTool == null) {
            tool = null; files.clear(); error = null
        } else {
            onBack()
        }
    }
    BackHandler { back() }

    /** Ejecuta una herramienta mostrando el avance y los errores. */
    fun run(label: String, block: suspend ((String) -> Unit) -> DocItem?) {
        error = null
        busy = label
        scope.launch {
            try {
                val item = block { busy = it }
                if (item != null) onResult(item)
            } catch (e: Throwable) {
                error = errorText(e)
            } finally {
                busy = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tool?.title ?: "Herramientas PDF") },
                navigationIcon = {
                    IconButton(onClick = { back() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás")
                    }
                },
            )
        },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            val t = tool
            if (t == null) {
                LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                    item {
                        ListItem(
                            modifier = Modifier.clickable { editForm = false; pickForEdit.launch(arrayOf("application/pdf")) },
                            leadingContent = { Badge("✍", 0xFF37474F) },
                            headlineContent = { Text("Editar o firmar PDF", fontWeight = FontWeight.SemiBold) },
                            supportingContent = { Text("Escribir, resaltar, dibujar, firmar, poner sellos") },
                        )
                    }
                    item {
                        ListItem(
                            modifier = Modifier.clickable { editForm = true; pickForEdit.launch(arrayOf("application/pdf")) },
                            leadingContent = { Badge("☑", 0xFF455A64) },
                            headlineContent = { Text("Llenar formulario", fontWeight = FontWeight.SemiBold) },
                            supportingContent = { Text("Completa los campos de un PDF con formulario") },
                        )
                    }
                    item {
                        ListItem(
                            modifier = Modifier.clickable { pickForWord.launch(arrayOf("application/pdf")) },
                            leadingContent = { Badge("W", 0xFF1E88E5) },
                            headlineContent = { Text("PDF a Word", fontWeight = FontWeight.SemiBold) },
                            supportingContent = { Text("Convierte un PDF (o un escaneo) en un Word editable") },
                        )
                    }
                    itemsIndexed(Tool.entries.toList()) { _, item ->
                        ListItem(
                            modifier = Modifier.clickable { choose(item) },
                            leadingContent = { Badge(item.badge, item.color) },
                            headlineContent = { Text(item.title, fontWeight = FontWeight.SemiBold) },
                            supportingContent = { Text(item.subtitle) },
                        )
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    error?.let {
                        Text(
                            it,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.errorContainer)
                                .padding(12.dp),
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        when (t) {
                            Tool.MERGE -> ListPanel(
                                files = files,
                                emptyText = "Elige los PDF que quieres unir.",
                                addLabel = "Agregar PDF",
                                onAdd = { pickManyPdf.launch(arrayOf("application/pdf")) },
                                defaultName = "PDF unido",
                                actionLabel = "Unir ${files.size} archivos",
                                minFiles = 2,
                            ) { name ->
                                run("Uniendo…") {
                                    val out = repo.newOutputFile(name)
                                    PdfTools.merge(ctx, files.map { it.uri to it.name }, out)
                                    repo.itemForFile(out)
                                }
                            }

                            Tool.IMAGES -> ListPanel(
                                files = files,
                                emptyText = "Elige las fotos que quieres pasar a PDF.",
                                addLabel = "Agregar fotos",
                                onAdd = { pickImages.launch(arrayOf("image/*")) },
                                defaultName = "Fotos",
                                actionLabel = "Crear PDF (${files.size} páginas)",
                                minFiles = 1,
                            ) { name ->
                                run("Creando PDF…") { progress ->
                                    repo.itemForFile(repo.imagesToPdf(name, files.map { it.uri }, progress))
                                }
                            }

                            else -> {
                                val f = files.firstOrNull()
                                if (f == null) {
                                    EmptyPick("Elige un PDF para continuar.") {
                                        pickOnePdf.launch(arrayOf("application/pdf"))
                                    }
                                } else {
                                    Column(Modifier.fillMaxSize()) {
                                        FileHeader(f) { pickOnePdf.launch(arrayOf("application/pdf")) }
                                        Box(Modifier.weight(1f)) {
                                            when (t) {
                                                Tool.SPLIT -> SplitPanel(ctx, f, onExtract = { ranges, label ->
                                                    run("Dividiendo…") {
                                                        val out = repo.newOutputFile("${baseName(f.name)} - $label")
                                                        PdfTools.rebuild(ctx, f.uri, f.name, ranges.map { PageOp(it) }, out)
                                                        repo.itemForFile(out)
                                                    }
                                                }, onEach = {
                                                    run("Separando páginas…") {
                                                        val list = PdfTools.splitEach(ctx, f.uri, f.name, repo.scansDir, baseName(f.name))
                                                        toast(ctx, "Se crearon ${list.size} archivos en Mis archivos")
                                                        list.firstOrNull()?.let { repo.itemForFile(it) }
                                                    }
                                                })

                                                Tool.ORGANIZE -> OrganizePanel(f) { ops ->
                                                    run("Guardando…") {
                                                        val out = repo.newOutputFile("${baseName(f.name)} (organizado)")
                                                        PdfTools.rebuild(ctx, f.uri, f.name, ops, out)
                                                        repo.itemForFile(out)
                                                    }
                                                }

                                                Tool.COMPRESS -> CompressPanel(f) { level ->
                                                    run("Comprimiendo…") { progress ->
                                                        val out = repo.newOutputFile("${baseName(f.name)} (comprimido)")
                                                        val (before, after) = PdfTools.compress(ctx, f.uri, f.name, level, out, progress)
                                                        if (before > 0 && after >= before * 0.97) {
                                                            out.delete()
                                                            throw IllegalStateException("este PDF ya está bien comprimido, no se pudo reducir más.")
                                                        }
                                                        val pct = if (before > 0) ((1 - after.toDouble() / before) * 100).toInt() else 0
                                                        toast(ctx, "De ${formatSize(before)} a ${formatSize(after)} (−$pct%)")
                                                        repo.itemForFile(out)
                                                    }
                                                }

                                                Tool.PROTECT -> PasswordPanel(
                                                    info = "Quien abra el PDF tendrá que escribir esta contraseña. Guárdala bien: si la olvidas no se puede recuperar.",
                                                    confirm = true,
                                                    actionLabel = "Poner contraseña",
                                                ) { pwd ->
                                                    run("Protegiendo…") {
                                                        val out = repo.newOutputFile("${baseName(f.name)} (protegido)")
                                                        PdfTools.protect(ctx, f.uri, f.name, pwd, out)
                                                        toast(ctx, "PDF protegido con contraseña")
                                                        repo.itemForFile(out)
                                                    }
                                                }

                                                Tool.UNLOCK -> PasswordPanel(
                                                    info = "Escribe la contraseña actual del PDF. Se creará una copia sin contraseña.",
                                                    confirm = false,
                                                    actionLabel = "Quitar contraseña",
                                                ) { pwd ->
                                                    run("Quitando contraseña…") {
                                                        val out = repo.newOutputFile("${baseName(f.name)} (sin contraseña)")
                                                        PdfTools.unlock(ctx, f.uri, f.name, pwd, out)
                                                        repo.itemForFile(out)
                                                    }
                                                }

                                                else -> {}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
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
                        Spacer(Modifier.height(16.dp))
                        Text(it, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun Badge(text: String, color: Long) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(color)),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
private fun EmptyPick(text: String, onPick: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onPick) { Text("Elegir archivo") }
    }
}

@Composable
private fun FileHeader(f: PickedFile, onChange: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge("PDF", 0xFFE53935)
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp)
            ) {
                Text(f.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                if (f.size >= 0) Text(formatSize(f.size), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onChange) { Text("Cambiar") }
        }
    }
}

@Composable
private fun NameField(name: String, onChange: (String) -> Unit) {
    NameTextField(value = name, onValueChange = onChange, label = "Nombre del nuevo PDF")
}

// ---------- Unir / Fotos a PDF ----------

@Composable
private fun ListPanel(
    files: MutableList<PickedFile>,
    emptyText: String,
    addLabel: String,
    onAdd: () -> Unit,
    defaultName: String,
    actionLabel: String,
    minFiles: Int,
    onRun: (String) -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    Column(Modifier.fillMaxSize()) {
        if (files.isEmpty()) {
            Box(Modifier.weight(1f)) { EmptyPick(emptyText, onAdd) }
        } else {
            Text(
                "Usa las flechas para cambiar el orden.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(files.toList(), key = { _, f -> f.uri.toString() }) { i, f ->
                    ListItem(
                        leadingContent = {
                            Text("${i + 1}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        },
                        headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { if (f.size >= 0) Text(formatSize(f.size)) },
                        trailingContent = {
                            Row {
                                IconButton(onClick = {
                                    if (i > 0) { val x = files.removeAt(i); files.add(i - 1, x) }
                                }, enabled = i > 0) {
                                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Subir")
                                }
                                IconButton(onClick = {
                                    if (i < files.size - 1) { val x = files.removeAt(i); files.add(i + 1, x) }
                                }, enabled = i < files.size - 1) {
                                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Bajar")
                                }
                                IconButton(onClick = { files.removeAt(i) }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Quitar")
                                }
                            }
                        },
                    )
                }
            }
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) { Text(addLabel) }
            if (files.isNotEmpty()) {
                NameField(name) { name = it }
                Button(
                    onClick = { onRun(name) },
                    enabled = files.size >= minFiles,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (files.size < minFiles) "Elige al menos $minFiles" else actionLabel) }
            }
        }
    }
}

// ---------- Dividir ----------

@Composable
private fun SplitPanel(
    ctx: Context,
    f: PickedFile,
    onExtract: (List<Int>, String) -> Unit,
    onEach: () -> Unit,
) {
    var total by remember(f.uri) { mutableStateOf<Int?>(null) }
    var loadError by remember(f.uri) { mutableStateOf<String?>(null) }
    var mode by remember { mutableStateOf(0) }
    var ranges by remember { mutableStateOf("") }
    LaunchedEffect(f.uri) {
        try {
            total = PdfTools.pageCount(ctx, f.uri, f.name)
        } catch (e: Throwable) {
            loadError = errorText(e)
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val n = total
        when {
            loadError != null -> Text(loadError!!, color = MaterialTheme.colorScheme.error)
            n == null -> CircularProgressIndicator()
            else -> {
                Text("Este PDF tiene $n páginas.", fontWeight = FontWeight.SemiBold)
                Option("Sacar algunas páginas a un PDF nuevo", mode == 0) { mode = 0 }
                if (mode == 0) {
                    OutlinedTextField(
                        value = ranges,
                        onValueChange = { ranges = it },
                        label = { Text("Páginas") },
                        placeholder = { Text("Ejemplo: 1-3, 5, 8") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Option("Separar todas las páginas ($n archivos)", mode == 1) { mode = 1 }
                Spacer(Modifier.height(8.dp))
                val parsed = PdfTools.parseRanges(ranges, n)
                if (mode == 0 && ranges.isNotBlank() && parsed == null) {
                    Text("Revisa las páginas: deben estar entre 1 y $n.", color = MaterialTheme.colorScheme.error)
                }
                Button(
                    onClick = {
                        if (mode == 1) onEach() else if (parsed != null) onExtract(parsed, "páginas ${ranges.trim()}")
                    },
                    enabled = mode == 1 || parsed != null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (mode == 1) "Separar páginas" else "Crear PDF con esas páginas") }
            }
        }
    }
}

@Composable
private fun Option(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.size(8.dp))
        Text(text)
    }
}

// ---------- Organizar ----------

private class Thumbs(ctx: Context, uri: Uri) {
    private val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: throw java.io.IOException("No se pudo abrir")
    private val renderer = try {
        PdfRenderer(pfd)
    } catch (e: Exception) {
        pfd.close()
        throw e
    }
    private val mutex = Mutex()
    private var closed = false
    val count = renderer.pageCount

    suspend fun render(i: Int, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed) return@withLock null
            val p = renderer.openPage(i)
            try {
                val h = (width.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                val b = Bitmap.createBitmap(width, h, Bitmap.Config.ARGB_8888)
                b.eraseColor(android.graphics.Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                b
            } finally {
                p.close()
            }
        }
    }

    fun close() {
        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
            mutex.withLock {
                if (!closed) {
                    closed = true
                    runCatching { renderer.close() }
                    runCatching { pfd.close() }
                }
            }
        }
    }
}

private class OrgPage(val index: Int, rotate: Int = 0) {
    var rotate by mutableStateOf(rotate)
}

@Composable
private fun OrganizePanel(f: PickedFile, onSave: (List<PageOp>) -> Unit) {
    val ctx = LocalContext.current
    var thumbs by remember(f.uri) { mutableStateOf<Thumbs?>(null) }
    var loadError by remember(f.uri) { mutableStateOf<String?>(null) }
    val pages = remember(f.uri) { mutableStateListOf<OrgPage>() }
    val images = remember(f.uri) { mutableStateMapOf<Int, ImageBitmap>() }

    LaunchedEffect(f.uri) {
        try {
            val t = withContext(Dispatchers.IO) { Thumbs(ctx, f.uri) }
            pages.clear()
            repeat(t.count) { pages.add(OrgPage(it)) }
            thumbs = t
        } catch (e: SecurityException) {
            loadError = "Este PDF tiene contraseña. Primero usa \"Quitar contraseña\"."
        } catch (e: Throwable) {
            loadError = errorText(e)
        }
    }
    DisposableEffect(f.uri) { onDispose { thumbs?.close() } }

    val t = thumbs
    Column(Modifier.fillMaxSize()) {
        when {
            loadError != null -> Text(loadError!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            t == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            else -> {
                Text(
                    "↻ gira · ✕ quita · ‹ › mueve. Quedarán ${pages.size} páginas.",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    itemsIndexed(pages, key = { pos, p -> "${p.index}-$pos" }) { pos, p ->
                        LaunchedEffect(p.index) {
                            if (images[p.index] == null) {
                                t.render(p.index, 300)?.let { images[p.index] = it.asImageBitmap() }
                            }
                        }
                        Column(
                            Modifier
                                .padding(6.dp)
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.75f)
                                    .background(Color(0xFFEFEFEF)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val img = images[p.index]
                                if (img != null) {
                                    Image(
                                        bitmap = img,
                                        contentDescription = "Página ${p.index + 1}",
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(4.dp)
                                            .rotate(p.rotate.toFloat()),
                                    )
                                } else {
                                    CircularProgressIndicator(Modifier.size(24.dp))
                                }
                            }
                            Text("${pos + 1}", fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                            Row {
                                IconButton(onClick = {
                                    if (pos > 0) { val x = pages.removeAt(pos); pages.add(pos - 1, x) }
                                }, enabled = pos > 0, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Mover antes")
                                }
                                IconButton(onClick = { p.rotate = (p.rotate + 90) % 360 }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Girar")
                                }
                                IconButton(onClick = { pages.removeAt(pos) }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Quitar página")
                                }
                                IconButton(onClick = {
                                    if (pos < pages.size - 1) { val x = pages.removeAt(pos); pages.add(pos + 1, x) }
                                }, enabled = pos < pages.size - 1, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Mover después")
                                }
                            }
                        }
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            pages.clear()
                            repeat(t.count) { pages.add(OrgPage(it)) }
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text("Deshacer todo") }
                    Button(
                        onClick = { onSave(pages.map { PageOp(it.index, it.rotate) }) },
                        enabled = pages.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                    ) { Text("Guardar") }
                }
            }
        }
    }
}

// ---------- Comprimir ----------

@Composable
private fun CompressPanel(f: PickedFile, onRun: (CompressLevel) -> Unit) {
    var level by remember { mutableStateOf(CompressLevel.MEDIUM) }
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("Nivel de compresión", fontWeight = FontWeight.SemiBold)
        CompressLevel.entries.forEach { l -> Option(l.label, level == l) { level = l } }
        Spacer(Modifier.height(8.dp))
        Text(
            "Funciona mejor con PDF escaneados o con muchas fotos. El original no se modifica.",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = { onRun(level) }, modifier = Modifier.fillMaxWidth()) { Text("Comprimir") }
    }
}

// ---------- Contraseñas ----------

@Composable
private fun PasswordPanel(info: String, confirm: Boolean, actionLabel: String, onRun: (String) -> Unit) {
    var pwd by remember { mutableStateOf("") }
    var pwd2 by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val mismatch = confirm && pwd2.isNotEmpty() && pwd != pwd2
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(info)
        OutlinedTextField(
            value = pwd,
            onValueChange = { pwd = it },
            label = { Text("Contraseña") },
            singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        if (confirm) {
            OutlinedTextField(
                value = pwd2,
                onValueChange = { pwd2 = it },
                label = { Text("Repite la contraseña") },
                singleLine = true,
                isError = mismatch,
                visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            if (mismatch) Text("Las contraseñas no coinciden", color = MaterialTheme.colorScheme.error)
        }
        Option("Mostrar contraseña", show) { show = !show }
        Button(
            onClick = { onRun(pwd) },
            enabled = pwd.isNotEmpty() && (!confirm || pwd == pwd2),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(actionLabel) }
    }
}
