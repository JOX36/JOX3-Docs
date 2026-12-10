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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.jox3.docs.ui.JoxTheme
import com.jox3.docs.ui.ViewerScreen
import com.jox3.docs.ui.toast
import com.jox3.docs.update.UpdateInfo
import com.jox3.docs.update.Updater
import kotlinx.coroutines.launch

sealed interface Screen {
    data object Home : Screen
    data class Viewer(val item: DocItem) : Screen
}

class MainActivity : ComponentActivity() {

    private lateinit var repo: DocRepository
    private var screen by mutableStateOf<Screen>(Screen.Home)
    private var loading by mutableStateOf(false)
    private var refreshTick by mutableIntStateOf(0)

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) openUri(uri)
        }

    private val scanLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
            if (res.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val data = res.data ?: return@registerForActivityResult
            val result = GmsDocumentScanningResult.fromActivityResultIntent(data)
            val pdf = result?.pdf?.uri
            if (pdf == null) {
                toast(this, "No se recibió el documento escaneado")
                return@registerForActivityResult
            }
            lifecycleScope.launch {
                loading = true
                try {
                    val file = repo.saveScan(pdf)
                    refreshTick++
                    toast(this@MainActivity, "Guardado en Mis escaneos")
                    open(repo.itemForFile(file))
                } catch (e: Exception) {
                    toast(this@MainActivity, "No se pudo guardar: ${e.message}")
                } finally {
                    loading = false
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        repo = DocRepository(applicationContext)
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

    private fun startScan() {
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(100)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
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
                    onAbout = { about = true },
                )

                is Screen.Viewer -> {
                    BackHandler { goHome() }
                    ViewerScreen(s.item, onBack = { goHome() })
                }
            }
        }

        if (loading) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator() }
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
