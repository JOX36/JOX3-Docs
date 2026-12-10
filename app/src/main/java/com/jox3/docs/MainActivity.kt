package com.jox3.docs

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.DocRepository
import com.jox3.docs.ui.HomeScreen
import com.jox3.docs.ui.ScanActions
import com.jox3.docs.ui.Tool
import com.jox3.docs.ui.ToolsScreen
import com.jox3.docs.ui.ViewerExtras
import android.content.Context
import androidx.activity.result.contract.ActivityResultContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.jox3.docs.ui.JoxTheme
import com.jox3.docs.ui.ViewerScreen
import com.jox3.docs.ui.toast
import com.jox3.docs.update.UpdateInfo
import com.jox3.docs.update.Updater
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Viewer(val item: DocItem) : Screen
    data class Tools(val preset: DocItem? = null, val tool: Tool? = null) : Screen
}

/** "Guardar como…" del sistema, con nombre y tipo de archivo. */
private class CreateFileContract : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second.ifBlank { "application/octet-stream" })
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

class MainActivity : ComponentActivity() {

    private lateinit var repo: DocRepository
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var loading by mutableStateOf(false)
    private var refreshTick by mutableIntStateOf(0)
    private var progressText by mutableStateOf<String?>(null)

    /** Fotos que devolvió el escáner, esperando nombre (o para agregar a un PDF). */
    private class PendingScan(val images: List<Uri>, val appendTo: DocItem?)
    private var pendingScan by mutableStateOf<PendingScan?>(null)
    private var appendTarget: DocItem? = null

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openUri(uri)
        }

    private var exportItem: DocItem? = null
    private val exportLauncher = registerForActivityResult(CreateFileContract()) { dest ->
        val item = exportItem
        exportItem = null
        if (dest == null || item == null) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val input = contentResolver.openInputStream(Uri.parse(item.uri))
                        ?: throw java.io.IOException("No se pudo leer el archivo")
                    input.use { i ->
                        val output = contentResolver.openOutputStream(dest)
                            ?: throw java.io.IOException("No se pudo escribir en el celular")
                        output.use { o -> i.copyTo(o) }
                    }
                }
                toast(this@MainActivity, "Copia guardada en el celular")
            } catch (e: Exception) {
                toast(this@MainActivity, "No se pudo guardar: ${e.message}")
            }
        }
    }

    private fun exportCopy(item: DocItem) {
        exportItem = item
        exportLauncher.launch(item.name to item.mime)
    }

    private val scanLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            val target = appendTarget
            appendTarget = null
            if (res.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val data = res.data ?: return@registerForActivityResult
            val result = GmsDocumentScanningResult.fromActivityResultIntent(data)
            val images = result?.pages?.map { it.imageUri }.orEmpty()
            if (images.isEmpty()) {
                toast(this, "No se recibió el documento escaneado")
                return@registerForActivityResult
            }
            pendingScan = PendingScan(images, target)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repo = DocRepository(applicationContext)
        lifecycleScope.launch(Dispatchers.IO) { runCatching { com.jox3.docs.data.PdfTools.init(applicationContext) } }
        if (savedInstanceState == null) handleIntent(intent)
        setContent { JoxTheme { App() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (uri != null) openUri(uri)
    }

    private fun openUri(uri: Uri) {
        lifecycleScope.launch {
            loading = true
            try {
                open(repo.import(uri))
            } catch (e: Exception) {
                toast(this@MainActivity, "No se pudo abrir el archivo: ${e.message}")
            } finally {
                loading = false
            }
        }
    }

    private fun open(item: DocItem) {
        repo.addRecent(item)
        screen = Screen.Viewer(item)
    }

    private fun goHome() {
        screen = Screen.Home
        refreshTick++
    }

    private fun saveScan(p: PendingScan, name: String, straighten: Boolean) {
        pendingScan = null
        repo.straightenByDefault = straighten
        lifecycleScope.launch {
            loading = true
            try {
                val target = p.appendTo
                val item = if (target != null) {
                    repo.appendToScan(target, p.images, straighten) { progressText = it }
                        .also { toast(this@MainActivity, "Páginas agregadas") }
                } else {
                    repo.itemForFile(repo.createScan(name, p.images, straighten) { progressText = it })
                        .also { toast(this@MainActivity, "Guardado en Mis escaneos") }
                }
                refreshTick++
                open(item)
            } catch (e: Exception) {
                toast(this@MainActivity, "No se pudo guardar: ${e.message}")
            } catch (e: OutOfMemoryError) {
                toast(this@MainActivity, "Sin memoria suficiente. Intenta con menos páginas.")
            } finally {
                loading = false
                progressText = null
            }
        }
    }

    private fun renameScan(item: DocItem, newName: String) {
        val renamed = repo.renameScan(item, newName)
        if (renamed == null) {
            toast(this, "No se pudo renombrar (¿nombre repetido?)")
        } else {
            refreshTick++
            open(renamed)
        }
    }

    private fun deleteScan(item: DocItem) {
        repo.deleteScan(item)
        toast(this, "Escaneo eliminado")
        goHome()
    }

    private fun startScan(appendTo: DocItem? = null) {
        appendTarget = appendTo
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(100)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        GmsDocumentScanning.getClient(options)
            .getStartScanIntent(this)
            .addOnSuccessListener { sender ->
                scanLauncher.launch(IntentSenderRequest.Builder(sender).build())
            }
            .addOnFailureListener { e ->
                toast(this, "No se pudo abrir el escáner: ${e.message}")
            }
    }

    @Composable
    private fun App() {
        var update by remember { mutableStateOf<UpdateInfo?>(null) }
        var about by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) { update = Updater.check() }

        Surface(color = MaterialTheme.colorScheme.background) {
            when (val s = screen) {
                Screen.Home -> HomeScreen(
                    repo = repo,
                    refreshKey = refreshTick,
                    onOpen = { open(it) },
                    onPick = { pickLauncher.launch(arrayOf("*/*")) },
                    onScan = { startScan() },
                    isScan = { repo.isScan(it) },
                    onAbout = { about = true },
                    onTools = { screen = Screen.Tools() },
                )

                is Screen.Viewer -> {
                    BackHandler { goHome() }
                    val item = s.item
                    val actions = if (repo.isScan(item)) {
                        ScanActions(
                            onAddPages = { startScan(appendTo = item) },
                            onRename = { renameScan(item, it) },
                            onDelete = { deleteScan(item) },
                        )
                    } else {
                        null
                    }
                    key(item) {
                        ViewerScreen(
                            item,
                            onBack = { goHome() },
                            scanActions = actions,
                            extras = ViewerExtras(
                                onExport = { exportCopy(item) },
                                onTool = { tool -> screen = Screen.Tools(item, tool) },
                            ),
                        )
                    }
                }

                is Screen.Tools -> {
                    key(s) {
                        ToolsScreen(
                            repo = repo,
                            preset = s.preset,
                            presetTool = s.tool,
                            onBack = {
                                val p = s.preset
                                if (p != null) screen = Screen.Viewer(p) else goHome()
                            },
                            onResult = { result ->
                                refreshTick++
                                toast(this@MainActivity, "Guardado en Mis archivos")
                                open(result)
                            },
                        )
                    }
                }
            }
        }

        if (loading) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    progressText?.let {
                        Spacer(Modifier.height(16.dp))
                        Text(it, color = Color.White)
                    }
                }
            }
        }

        pendingScan?.let { p ->
            if (p.appendTo != null) {
                AppendScanDialog(
                    count = p.images.size,
                    target = p.appendTo.name,
                    straightenDefault = repo.straightenByDefault,
                    onSave = { straighten -> saveScan(p, "", straighten) },
                    onDiscard = { pendingScan = null },
                )
            } else {
                SaveScanDialog(
                    count = p.images.size,
                    defaultName = repo.defaultScanName(),
                    straightenDefault = repo.straightenByDefault,
                    onSave = { name, straighten -> saveScan(p, name, straighten) },
                    onDiscard = { pendingScan = null },
                )
            }
        }

        update?.let { UpdateDialog(it, onDismiss = { update = null }) }

        if (about) {
            AboutDialog(
                onDismiss = { about = false },
                onFound = { about = false; update = it },
            )
        }
    }
}

@Composable
private fun UpdateDialog(info: UpdateInfo, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }

    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text("Nueva versión ${info.version}") },
        text = {
            Column {
                val p = progress
                if (p != null) {
                    Text("Descargando… ${(p * 100).toInt()}%")
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { p })
                } else {
                    Text("Novedades:", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Column(
                        Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState())
                    ) { Text(info.notes) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = progress == null,
                onClick = {
                    progress = 0f
                    scope.launch {
                        val apk = Updater.download(ctx, info) { progress = it }
                        progress = null
                        if (apk == null) {
                            toast(ctx, "No se pudo descargar la actualización")
                        } else {
                            Updater.install(ctx, apk)
                        }
                    }
                },
            ) { Text("Actualizar") }
        },
        dismissButton = {
            TextButton(enabled = progress == null, onClick = onDismiss) { Text("Después") }
        },
    )
}

@Composable
private fun AboutDialog(onDismiss: () -> Unit, onFound: (UpdateInfo) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("JOX3 Docs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Versión ${BuildConfig.VERSION_NAME}")
                Text("Visor de documentos y escáner, sin publicidad.")
                if (checking) LinearProgressIndicator()
            }
        },
        confirmButton = {
            TextButton(enabled = !checking, onClick = {
                checking = true
                scope.launch {
                    val info = Updater.check()
                    checking = false
                    if (info != null) onFound(info) else toast(ctx, "Ya tienes la última versión")
                }
            }) { Text("Buscar actualizaciones") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
    )
}

@Composable
private fun StraightenRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Enderezar texto", fontWeight = FontWeight.SemiBold)
            Text(
                "Corrige hojas o tiquetes torcidos o curvados",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SaveScanDialog(
    count: Int,
    defaultName: String,
    straightenDefault: Boolean,
    onSave: (String, Boolean) -> Unit,
    onDiscard: () -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    var straighten by remember { mutableStateOf(straightenDefault) }
    var confirmDiscard by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (count == 1) "Guardar escaneo (1 página)" else "Guardar escaneo ($count páginas)") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre del documento") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                StraightenRow(straighten) { straighten = it }
                if (confirmDiscard) {
                    Text(
                        "¿Seguro? Se perderá lo escaneado. Toca Descartar otra vez.",
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, straighten) }) { Text("Guardar") }
        },
        dismissButton = {
            TextButton(onClick = { if (confirmDiscard) onDiscard() else confirmDiscard = true }) {
                Text("Descartar")
            }
        },
    )
}

@Composable
private fun AppendScanDialog(
    count: Int,
    target: String,
    straightenDefault: Boolean,
    onSave: (Boolean) -> Unit,
    onDiscard: () -> Unit,
) {
    var straighten by remember { mutableStateOf(straightenDefault) }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(if (count == 1) "Agregar 1 página" else "Agregar $count páginas") },
        text = {
            Column {
                Text("Se agregarán al final de \"$target\".")
                StraightenRow(straighten) { straighten = it }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(straighten) }) { Text("Agregar") } },
        dismissButton = { TextButton(onClick = onDiscard) { Text("Cancelar") } },
    )
}
