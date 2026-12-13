package com.jox3.docs.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jox3.docs.data.PasswordNeededException

/** Pantalla con el texto leído de un documento, para copiar o compartir. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextResultScreen(
    title: String,
    load: suspend ((String) -> Unit) -> String,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf("Leyendo texto…") }
    var error by remember { mutableStateOf<String?>(null) }
    BackHandler { onClose() }

    LaunchedEffect(Unit) {
        try {
            text = load { progress = it }.trim()
        } catch (e: PasswordNeededException) {
            error = "Este PDF tiene contraseña. Ábrelo primero o usa \"Quitar contraseña\"."
        } catch (e: Throwable) {
            error = "No se pudo leer el texto: ${e.message}"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Cerrar") }
                },
            )
        },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            val t = text
            when {
                error != null -> Text(error!!, modifier = Modifier.align(Alignment.Center).padding(32.dp), textAlign = TextAlign.Center)
                t == null -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(progress)
                }
                t.isBlank() -> Text(
                    "No se encontró texto. Si es una foto, prueba con mejor luz o con el filtro Documento.",
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    textAlign = TextAlign.Center,
                )
                else -> Column(Modifier.fillMaxSize()) {
                    SelectionContainer(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        Text(t, style = MaterialTheme.typography.bodyLarge)
                    }
                    Text(
                        "Mantén presionado para seleccionar una parte.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(onClick = { shareText(ctx, t) }, modifier = Modifier.weight(1f)) { Text("Compartir") }
                        Button(onClick = { copyText(ctx, t) }, modifier = Modifier.weight(1f)) { Text("Copiar todo") }
                    }
                }
            }
        }
    }
}

fun copyText(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Texto", text))
    toast(ctx, "Texto copiado")
}

fun shareText(ctx: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(Intent.createChooser(send, "Compartir texto"))
}
