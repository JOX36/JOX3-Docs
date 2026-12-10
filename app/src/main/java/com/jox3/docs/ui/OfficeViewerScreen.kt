package com.jox3.docs.ui

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.jox3.docs.data.DocItem
import com.jox3.docs.data.openWithOtherApp
import com.jox3.docs.data.shareDoc
import org.json.JSONObject

enum class OfficeKind(val param: String) { WORD("docx"), SHEET("sheet") }

/** Recibe avisos desde la página (documento listo, hojas, errores). */
private class Bridge(
    private val view: WebView,
    private val onReady: (List<String>) -> Unit,
    private val onError: (String) -> Unit,
) {
    @JavascriptInterface
    fun onReady(json: String) {
        val sheets = try {
            val arr = JSONObject(json).optJSONArray("sheets")
            if (arr == null) emptyList() else (0 until arr.length()).map { arr.getString(it) }
        } catch (_: Exception) {
            emptyList()
        }
        view.post { onReady(sheets) }
    }

    @JavascriptInterface
    fun onError(msg: String) {
        view.post { onError(msg) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
private fun createWebView(
    ctx: Context,
    item: DocItem,
    kind: OfficeKind,
    onReady: (List<String>) -> Unit,
    onError: (String) -> Unit,
    onFound: (Int, Int) -> Unit,
): WebView {
    val docUri = Uri.parse(item.uri)
    val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx))
        .addPathHandler("/doc/") { _ ->
            try {
                val input = ctx.contentResolver.openInputStream(docUri)
                if (input == null) null else WebResourceResponse("application/octet-stream", null, input)
            } catch (e: Exception) {
                null
            }
        }
        .build()

    return WebView(ctx).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = kind == OfficeKind.SHEET
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                loader.shouldInterceptRequest(request.url)

            // Los enlaces del documento se abren fuera, nunca dentro del visor
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == "appassets.androidplatform.net") return false
                try {
                    view.context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url))
                } catch (_: Exception) {
                }
                return true
            }
        }
        setFindListener { active, total, done -> if (done) onFound(active, total) }
        addJavascriptInterface(Bridge(this, onReady, onError), "Android")
        loadUrl("https://appassets.androidplatform.net/assets/web/viewer.html?kind=${kind.param}")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfficeViewerScreen(item: DocItem, kind: OfficeKind, onBack: () -> Unit, extras: ViewerExtras? = null) {
    val ctx = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var sheets by remember { mutableStateOf(emptyList<String>()) }
    var sheet by remember { mutableIntStateOf(0) }
    var night by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    val webView = remember(item.uri) {
        createWebView(
            ctx, item, kind,
            onReady = { s -> sheets = s; ready = true },
            onError = { failed = true },
            onFound = { a, t -> found = a to t },
        )
    }
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.destroy()
        }
    }
    LaunchedEffect(night, ready) {
        if (ready) webView.evaluateJavascript("setNight($night)", null)
    }

    fun closeSearch() {
        searching = false
        query = ""
        found = null
        webView.clearMatches()
    }

    fun printToPdf() {
        val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
        val name = item.name.substringBeforeLast('.')
        pm.print(
            name,
            webView.createPrintDocumentAdapter(name),
            PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.ISO_A4).build(),
        )
        toast(ctx, "Elige \"Guardar como PDF\" en la impresora")
    }

    Scaffold(
        topBar = {
            if (searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { closeSearch() }) {
                            Icon(Icons.Filled.Close, contentDescription = "Cerrar búsqueda")
                        }
                    },
                    title = {
                        TextField(
                            value = query,
                            onValueChange = {
                                query = it
                                if (it.isBlank()) {
                                    webView.clearMatches()
                                    found = null
                                } else {
                                    webView.findAllAsync(it)
                                }
                            },
                            placeholder = { Text("Buscar en el documento") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { webView.findNext(true) }),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focus),
                        )
                    },
                    actions = {
                        found?.let { (a, t) ->
                            Text(
                                if (t == 0) "0" else "${a + 1}/$t",
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                        IconButton(onClick = { webView.findNext(false) }) {
                            Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Anterior")
                        }
                        IconButton(onClick = { webView.findNext(true) }) {
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Siguiente")
                        }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Atrás")
                        }
                    },
                    actions = {
                        IconButton(onClick = { searching = true }, enabled = ready) {
                            Icon(Icons.Filled.Search, contentDescription = "Buscar")
                        }
                        IconButton(onClick = { shareDoc(ctx, item) }) {
                            Icon(Icons.Filled.Share, contentDescription = "Compartir")
                        }
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "Más opciones")
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Guardar como PDF") },
                                    enabled = ready,
                                    onClick = { menu = false; printToPdf() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Imprimir") },
                                    enabled = ready,
                                    onClick = { menu = false; printToPdf() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Modo noche") },
                                    trailingIcon = { Checkbox(checked = night, onCheckedChange = null) },
                                    onClick = { night = !night; menu = false },
                                )
                                if (extras != null) {
                                    DropdownMenuItem(
                                        text = { Text("Guardar copia en el celular") },
                                        onClick = { menu = false; extras.onExport() },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Abrir con otra app") },
                                    onClick = { menu = false; openWithOtherApp(ctx, item) },
                                )
                            }
                        }
                    },
                )
            }
        },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            AndroidView(
                factory = { webView },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            )
            // Pestañas de hojas, abajo como en Excel
            if (kind == OfficeKind.SHEET && sheets.size > 1 && !failed) {
                ScrollableTabRow(selectedTabIndex = sheet, edgePadding = 8.dp) {
                    sheets.forEachIndexed { i, name ->
                        Tab(
                            selected = sheet == i,
                            onClick = {
                                sheet = i
                                if (searching) closeSearch()
                                webView.evaluateJavascript("showSheet($i)", null)
                            },
                            text = { Text(name, maxLines = 1) },
                        )
                    }
                }
            }
        }
    }
}
