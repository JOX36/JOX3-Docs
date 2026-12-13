package com.jox3.docs.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jox3.docs.data.DocRepository
import com.jox3.docs.data.Ocr
import androidx.compose.material3.AssistChip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.jox3.docs.data.ScanFilter
import com.jox3.docs.data.ScanQuality

/** Lo que se eligió en la revisión. */
class ScanChoice(
    val name: String,
    val straighten: Boolean,
    val filter: ScanFilter,
    val quality: ScanQuality,
    val ocr: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ReviewScanScreen(
    repo: DocRepository,
    images: List<Uri>,
    appendTo: String?,
    onSave: (ScanChoice) -> Unit,
    onDiscard: () -> Unit,
) {
    var name by remember { mutableStateOf(repo.defaultScanName()) }
    var straighten by remember { mutableStateOf(repo.straightenByDefault) }
    var filter by remember { mutableStateOf(repo.lastFilter) }
    var quality by remember { mutableStateOf(repo.lastQuality) }
    var ocr by remember { mutableStateOf(repo.ocrByDefault) }
    var suggested by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (appendTo == null) {
            suggested = withContext(Dispatchers.Default) {
                val bmp = repo.preview(images[0], false, ScanFilter.ORIGINAL, 1600) ?: return@withContext null
                val s = Ocr.suggestName(Ocr.lines(bmp), bmp.height)
                bmp.recycle()
                s
            }
        }
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    val pager = rememberPagerState { images.size }

    // Vistas previas ya calculadas: "página|filtro|enderezar|tamaño"
    val cache = remember { mutableStateMapOf<String, ImageBitmap>() }

    BackHandler { confirmDiscard = true }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { confirmDiscard = true }) {
                        Icon(Icons.Filled.Close, contentDescription = "Descartar")
                    }
                },
                title = {
                    Column {
                        Text(if (appendTo != null) "Agregar páginas" else "Revisar escaneo")
                        Text(
                            if (images.size == 1) "1 página" else "Página ${pager.currentPage + 1} de ${images.size}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            // Vista previa grande
            HorizontalPager(
                state = pager,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(0xFF2B2B2B)),
            ) { page ->
                val key = "$page|${filter.name}|$straighten|big"
                LaunchedEffect(key) {
                    if (cache[key] == null) {
                        repo.preview(images[page], straighten, filter, 1400)?.let { cache[key] = it.asImageBitmap() }
                        // Liberar memoria: solo se guardan las vistas grandes vigentes y cercanas
                        cache.keys.filter { k ->
                            k.endsWith("|big") && k != key &&
                                (k.startsWith("$page|") || kotlin.math.abs((k.substringBefore('|').toIntOrNull() ?: 0) - page) > 1)
                        }.forEach { cache.remove(it) }
                    }
                }
                Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.Center) {
                    val img = cache[key] ?: cache.entries.firstOrNull { it.key.startsWith("$page|") && it.key.endsWith("|big") }?.value
                    if (img != null) {
                        Image(img, contentDescription = "Página ${page + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                    if (cache[key] == null) CircularProgressIndicator()
                }
            }

            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Filtros con miniatura de la página actual
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ScanFilter.entries.forEach { f ->
                        val page = pager.currentPage
                        val tKey = "$page|${f.name}|$straighten|thumb"
                        LaunchedEffect(tKey) {
                            if (cache[tKey] == null) {
                                repo.preview(images[page], straighten, f, 260)?.let { cache[tKey] = it.asImageBitmap() }
                            }
                        }
                        val sel = f == filter
                        Column(
                            Modifier
                                .width(76.dp)
                                .clickable { filter = f },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier
                                    .size(width = 68.dp, height = 90.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(
                                        if (sel) 3.dp else 1.dp,
                                        if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .background(Color.White),
                                contentAlignment = Alignment.Center,
                            ) {
                                val t = cache[tKey]
                                if (t != null) {
                                    Image(t, contentDescription = f.label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                } else {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            }
                            Text(
                                f.label,
                                fontSize = 12.sp,
                                maxLines = 1,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }

                if (appendTo == null) {
                    NameTextField(value = name, onValueChange = { name = it }, label = "Nombre del documento")
                    suggested?.let { sug ->
                        if (sug != name) {
                            AssistChip(
                                onClick = { name = sug },
                                label = { Text("Usar nombre leído: «$sug»", maxLines = 1) },
                            )
                        }
                    }
                } else {
                    Text("Se agregarán al final de \"$appendTo\".", style = MaterialTheme.typography.bodyMedium)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Enderezar texto", fontWeight = FontWeight.SemiBold)
                        Text("Corrige hojas o tiquetes torcidos o curvados", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = straighten, onCheckedChange = { straighten = it })
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Reconocer texto (OCR)", fontWeight = FontWeight.SemiBold)
                        Text("Permite buscar y copiar el texto del PDF", style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = ocr, onCheckedChange = { ocr = it })
                }

                Text("Calidad", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ScanQuality.entries.forEach { q ->
                        FilterChip(selected = quality == q, onClick = { quality = q }, label = { Text(q.label) })
                    }
                }
                Text(
                    when (quality) {
                        ScanQuality.NORMAL -> "Liviano, ideal para WhatsApp."
                        ScanQuality.HIGH -> "Buen detalle y tamaño moderado (recomendada)."
                        ScanQuality.MAX -> "Todo el detalle de la imagen; el archivo pesa más."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )

                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = { onSave(ScanChoice(name, straighten, filter, quality, ocr)) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (appendTo != null) "Agregar ${images.size} página(s)" else "Guardar PDF") }
            }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("¿Descartar?") },
            text = { Text("Se perderá lo que acabas de escanear.") },
            confirmButton = {
                TextButton(onClick = { confirmDiscard = false; onDiscard() }) {
                    Text("Descartar", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Seguir revisando") } },
        )
    }
}
