package com.jox3.docs.ui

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.DocRepository
import com.jox3.docs.data.DocType
import com.jox3.docs.data.formatDate
import com.jox3.docs.data.formatSize
import com.jox3.docs.data.shareDoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    repo: DocRepository,
    refreshKey: Int,
    onOpen: (DocItem) -> Unit,
    onPick: () -> Unit,
    onScan: () -> Unit,
    onAbout: () -> Unit,
    onTools: () -> Unit,
    isScan: (DocItem) -> Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var recents by remember { mutableStateOf(emptyList<DocItem>()) }
    var scans by remember { mutableStateOf(emptyList<DocItem>()) }
    var localRefresh by remember { mutableIntStateOf(0) }
    var renaming by remember { mutableStateOf<DocItem?>(null) }
    var deleting by remember { mutableStateOf<DocItem?>(null) }

    LaunchedEffect(refreshKey, localRefresh) {
        recents = withContext(Dispatchers.IO) { repo.recents() }
        scans = withContext(Dispatchers.IO) { repo.scans() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("JOX3 Docs", fontWeight = FontWeight.Bold)
                        Text(
                            "Documentos y escáner",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onAbout) {
                        Icon(Icons.Outlined.Info, contentDescription = "Acerca de")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onScan,
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Escanear") },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ActionCard(
                    title = "Abrir archivo",
                    subtitle = "PDF, Word, Excel y más",
                    container = MaterialTheme.colorScheme.primaryContainer,
                    content = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f),
                    onClick = onPick,
                )
                ActionCard(
                    title = "Escanear",
                    subtitle = "Documentos a PDF",
                    container = MaterialTheme.colorScheme.secondaryContainer,
                    content = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                    onClick = onScan,
                )
            }
            ActionCard(
                title = "Herramientas PDF",
                subtitle = "Unir, dividir, organizar, comprimir, contraseña, fotos a PDF",
                container = MaterialTheme.colorScheme.surfaceVariant,
                content = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                onClick = onTools,
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text("Buscar por nombre") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Borrar")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
            )

            TabRow(selectedTabIndex = tab, modifier = Modifier.padding(top = 8.dp)) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Recientes") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Mis archivos (${scans.size})") })
            }

            val isScans = tab == 1
            val list = (if (isScans) scans else recents).filter {
                query.isBlank() || it.name.contains(query.trim(), ignoreCase = true)
            }

            if (list.isEmpty()) {
                EmptyState(
                    if (query.isNotBlank()) "No hay resultados para \"$query\""
                    else if (isScans) "Aquí quedan tus escaneos y los PDF que crees con las herramientas.\nToca Escanear para empezar."
                    else "Aquí aparecerán los documentos que abras.\nTambién puedes abrirlos desde WhatsApp o Descargas con \"Abrir con JOX3 Docs\"."
                )
            } else {
                LazyColumn(contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(list, key = { it.uri }) { item ->
                        val scanFile = isScans || isScan(item)
                        DocRow(
                            item = item,
                            isScan = scanFile,
                            onClick = { onOpen(item) },
                            onShare = { shareDoc(ctx, item) },
                            onRename = { renaming = item },
                            onRemoveRecent = if (isScans) null else {
                                {
                                    repo.removeRecent(item.uri)
                                    localRefresh++
                                }
                            },
                            onRemove = {
                                if (scanFile) {
                                    deleting = item
                                } else {
                                    repo.removeRecent(item.uri)
                                    localRefresh++
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    renaming?.let { item ->
        var text by remember(item.uri) { mutableStateOf(item.name.removeSuffix(".pdf")) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renombrar") },
            text = {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { repo.renameScan(item, text) }
                        if (ok == null) toast(ctx, "No se pudo renombrar (¿nombre repetido?)")
                        renaming = null
                        localRefresh++
                    }
                }) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } },
        )
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Eliminar escaneo") },
            text = { Text("¿Eliminar \"${item.name}\"? No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    repo.deleteScan(item)
                    deleting = null
                    localRefresh++
                }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ActionCard(
    title: String,
    subtitle: String,
    container: Color,
    content: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Card(
        onClick = onClick,
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp)
            Spacer(Modifier.height(4.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun EmptyState(text: String) {
    Box(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun TypeBadge(type: DocType) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color(type.color)),
        contentAlignment = Alignment.Center,
    ) {
        Text(type.label, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
}

@Composable
private fun DocRow(
    item: DocItem,
    isScan: Boolean,
    onClick: () -> Unit,
    onShare: () -> Unit,
    onRename: () -> Unit,
    onRemoveRecent: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { TypeBadge(item.type) },
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(
                listOf(formatSize(item.size), formatDate(item.time)).filter { it.isNotEmpty() }
                    .joinToString(" · "),
                maxLines = 1,
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Opciones")
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Compartir") }, onClick = { menu = false; onShare() })
                    if (isScan) {
                        DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; onRename() })
                    }
                    if (isScan && onRemoveRecent != null) {
                        DropdownMenuItem(
                            text = { Text("Quitar de recientes") },
                            onClick = { menu = false; onRemoveRecent() },
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (isScan) "Eliminar" else "Quitar de recientes",
                                color = if (isScan) MaterialTheme.colorScheme.error else Color.Unspecified,
                            )
                        },
                        onClick = { menu = false; onRemove() },
                    )
                }
            }
        },
    )
}

fun toast(ctx: android.content.Context, msg: String) {
    android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show()
}
