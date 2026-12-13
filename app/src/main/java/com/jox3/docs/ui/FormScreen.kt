package com.jox3.docs.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.DocRepository
import com.jox3.docs.data.FormField
import com.jox3.docs.data.PdfEditor
import kotlinx.coroutines.launch

/** Llenar los campos de un formulario PDF (casillas, textos, listas). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormScreen(
    repo: DocRepository,
    item: DocItem,
    onClose: () -> Unit,
    onSaved: (DocItem) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var fields by remember { mutableStateOf<List<FormField>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val values = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    BackHandler { onClose() }

    LaunchedEffect(Unit) {
        try {
            val f = PdfEditor.readForm(ctx, Uri.parse(item.uri), item.name)
            f.forEach { values[it.name] = it.value }
            fields = f
        } catch (e: Throwable) {
            error = "No se pudo leer el formulario: ${e.message}"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás") }
                },
                title = { Text("Llenar formulario") },
            )
        },
    ) { pad ->
        Box(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            val list = fields
            when {
                error != null -> Text(error!!, modifier = Modifier.align(Alignment.Center).padding(32.dp))
                list == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.isEmpty() -> Text(
                    "Este PDF no tiene campos para llenar.\nUsa \"Editar PDF\" → Texto para escribir encima.",
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
                else -> Column(Modifier.fillMaxSize()) {
                    LazyColumn(
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(list, key = { it.name }) { f ->
                            when (f.kind) {
                                FormField.Kind.TEXT -> OutlinedTextField(
                                    value = values[f.name] ?: "",
                                    onValueChange = { values[f.name] = it },
                                    label = { Text(f.label) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                FormField.Kind.CHECK -> Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(f.label, modifier = Modifier.weight(1f))
                                    Switch(
                                        checked = (values[f.name] ?: "").isNotEmpty(),
                                        onCheckedChange = { values[f.name] = if (it) "1" else "" },
                                    )
                                }
                                FormField.Kind.CHOICE -> ChoiceField(f.label, f.options, values[f.name] ?: "") { values[f.name] = it }
                            }
                        }
                    }
                    Button(
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val out = repo.newOutputFile(item.name.substringBeforeLast('.') + " (lleno)")
                                    PdfEditor.fillForm(ctx, Uri.parse(item.uri), item.name, values.toMap(), out)
                                    onSaved(repo.itemForFile(out))
                                } catch (e: Throwable) {
                                    toast(ctx, "No se pudo guardar: ${e.message}")
                                } finally {
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                    ) { Text(if (busy) "Guardando…" else "Guardar PDF lleno") }
                }
            }
        }
    }
}

@Composable
private fun ChoiceField(label: String, options: List<String>, value: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                Text(value.ifEmpty { "Elegir…" })
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                options.forEach { o ->
                    DropdownMenuItem(text = { Text(o) }, onClick = { onChange(o); open = false })
                }
            }
        }
    }
}
