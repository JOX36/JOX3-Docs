package com.jox3.docs.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size as GSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.jox3.docs.data.DocDetector
import com.jox3.docs.data.HdImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Ordena 4 puntos (x,y normalizados) como sup-izq, sup-der, inf-der, inf-izq. */
fun orderCorners(c: FloatArray): FloatArray {
    val cx = (c[0] + c[2] + c[4] + c[6]) / 4
    val cy = (c[1] + c[3] + c[5] + c[7]) / 4
    val idx = (0 until 4).sortedBy { atan2(c[it * 2 + 1] - cy, c[it * 2] - cx) }
    val start = idx.indices.minBy { c[idx[it] * 2] + c[idx[it] * 2 + 1] }
    val out = FloatArray(8)
    for (k in 0 until 4) {
        val i = idx[(start + k) % 4]
        out[k * 2] = c[i * 2]; out[k * 2 + 1] = c[i * 2 + 1]
    }
    return out
}

private class Captured(val full: Bitmap, val display: ImageBitmap, val detected: FloatArray?, val raw: File)

@Composable
fun HdScanScreen(onDone: (List<Uri>) -> Unit, onCancel: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = remember { File(ctx.cacheDir, "hd").apply { mkdirs() } }
    val pages = remember { mutableStateListOf<File>() }
    var captured by remember { mutableStateOf<Captured?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var confirmExit by remember { mutableStateOf(false) }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        // Limpia sesiones anteriores
        dir.listFiles()?.forEach { if (it.name.startsWith("captura_")) it.delete() }
        if (!granted) permission.launch(Manifest.permission.CAMERA)
    }

    fun exit() {
        if (pages.isEmpty() && captured == null) onCancel() else confirmExit = true
    }
    BackHandler {
        val c = captured
        if (c != null) {
            c.raw.delete(); captured = null
        } else {
            exit()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        val c = captured
        when {
            !granted -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Para Escanear HD la app necesita usar la cámara.", color = Color.White)
                Spacer(Modifier.height(16.dp))
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Dar permiso") }
                TextButton(onClick = onCancel) { Text("Volver", color = Color.White) }
            }

            c == null -> CameraPart(
                pagesCount = pages.size,
                dir = dir,
                onCaptured = { file ->
                    busy = "Preparando foto…"
                    scope.launch {
                        try {
                            val result = withContext(Dispatchers.Default) {
                                val full = HdImage.decode(file) ?: throw IllegalStateException("No se pudo leer la foto")
                                val f = min(1f, 2048f / max(full.width, full.height))
                                val disp = if (f < 1f) Bitmap.createScaledBitmap(full, (full.width * f).toInt(), (full.height * f).toInt(), true) else full
                                val det = DocDetector.detect(disp)?.corners?.let { orderCorners(it) }
                                Captured(full, disp.asImageBitmap(), det, file)
                            }
                            captured = result
                        } catch (e: Throwable) {
                            toast(ctx, "No se pudo usar la foto: ${e.message}")
                        } finally {
                            busy = null
                        }
                    }
                },
                onFinish = { onDone(pages.map { Uri.fromFile(it) }) },
                onClose = { exit() },
            )

            else -> CropPart(
                image = c.display,
                detected = c.detected,
                onRetake = { c.raw.delete(); captured = null },
                onAccept = { corners ->
                    busy = "Recortando…"
                    scope.launch {
                        try {
                            val out = withContext(Dispatchers.Default) {
                                val warped = HdImage.warp(c.full, corners)
                                val f = File(dir, "pagina_${System.currentTimeMillis()}.jpg")
                                HdImage.saveJpeg(warped, f, 95)
                                if (warped !== c.full) warped.recycle()
                                c.full.recycle()
                                c.raw.delete()
                                f
                            }
                            pages.add(out)
                            captured = null
                            toast(ctx, "Página ${pages.size} lista")
                        } catch (e: Throwable) {
                            toast(ctx, "No se pudo recortar: ${e.message}")
                        } finally {
                            busy = null
                        }
                    }
                },
            )
        }

        busy?.let {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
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

    if (confirmExit) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("¿Salir del escáner?") },
            text = { Text(if (pages.isNotEmpty()) "Tienes ${pages.size} página(s) sin guardar." else "Se perderá la foto tomada.") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; onCancel() }) { Text("Salir sin guardar") }
            },
            dismissButton = {
                if (pages.isNotEmpty()) {
                    TextButton(onClick = { confirmExit = false; onDone(pages.map { Uri.fromFile(it) }) }) { Text("Guardar lo escaneado") }
                } else {
                    TextButton(onClick = { confirmExit = false }) { Text("Seguir") }
                }
            },
        )
    }
}

// ------------------------------------------------------------------
// Cámara con detección en vivo
// ------------------------------------------------------------------

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CameraPart(
    pagesCount: Int,
    dir: File,
    onCaptured: (File) -> Unit,
    onFinish: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var quad by remember { mutableStateOf<FloatArray?>(null) }
    var aspect by remember { mutableFloatStateOf(3f / 4f) } // ancho/alto de la imagen derecha
    var auto by remember { mutableStateOf(true) }
    var torch by remember { mutableStateOf(false) }
    var stable by remember { mutableIntStateOf(0) }
    var focusAt by remember { mutableStateOf<Offset?>(null) }
    val capturing = remember { AtomicBoolean(false) }
    val autoFlag = remember { AtomicBoolean(true) }
    val executor = remember { Executors.newSingleThreadExecutor() }

    val selector = remember {
        ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
            .build()
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .setResolutionSelector(selector)
            .setJpegQuality(100)
            .build()
    }

    fun takePhoto() {
        if (!capturing.compareAndSet(false, true)) return
        val file = File(dir, "captura_${System.currentTimeMillis()}.jpg")
        imageCapture.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(),
            ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    capturing.set(false)
                    stable = 0
                    onCaptured(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    capturing.set(false)
                    toast(ctx, "No se pudo tomar la foto: ${exception.message}")
                }
            },
        )
    }

    val analysis = remember {
        ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER)
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
    }

    DisposableEffect(Unit) {
        var last: FloatArray? = null
        var count = 0
        analysis.setAnalyzer(executor) { image: ImageProxy ->
            try {
                val (q, a) = analyze(image)
                if (q != null && last != null && (0 until 8).all { abs(q[it] - last!![it]) < 0.02f }) count++ else count = 0
                last = q
                val c = count
                ContextCompat.getMainExecutor(ctx).execute {
                    quad = q; aspect = a; stable = c
                    if (autoFlag.get() && q != null && c >= 10) takePhoto()
                }
            } catch (_: Throwable) {
            } finally {
                image.close()
            }
        }
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            try {
                val provider = future.get()
                val preview = Preview.Builder().setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .build()
                ).build()
                preview.setSurfaceProvider(previewView.surfaceProvider)
                provider.unbindAll()
                camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture, analysis)
            } catch (e: Exception) {
                toast(ctx, "No se pudo abrir la cámara: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            analysis.clearAnalyzer()
            runCatching { future.get().unbindAll() }
            executor.shutdown()
        }
    }
    LaunchedEffect(torch, camera) { camera?.cameraControl?.enableTorch(torch) }
    LaunchedEffect(focusAt) {
        if (focusAt != null) {
            kotlinx.coroutines.delay(900); focusAt = null
        }
    }

    Column(Modifier.fillMaxSize()) {
        // Barra superior
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Cerrar", tint = Color.White) }
            Spacer(Modifier.weight(1f))
            if (camera?.cameraInfo?.hasFlashUnit() == true) {
                FilterChip(
                    selected = torch,
                    onClick = { torch = !torch },
                    label = { Text(if (torch) "Luz ON" else "Luz") },
                    colors = FilterChipDefaults.filterChipColors(labelColor = Color.White),
                )
                Spacer(Modifier.width(8.dp))
            }
            FilterChip(
                selected = auto,
                onClick = { auto = !auto; autoFlag.set(auto) },
                label = { Text(if (auto) "Auto ON" else "Auto OFF") },
                colors = FilterChipDefaults.filterChipColors(labelColor = Color.White),
            )
        }

        // Vista de cámara + recuadro
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(camera) {
                        detectTapGestures { pos ->
                            val cam = camera ?: return@detectTapGestures
                            val point = previewView.meteringPointFactory.createPoint(pos.x, pos.y)
                            cam.cameraControl.startFocusAndMetering(FocusMeteringAction.Builder(point).build())
                            focusAt = pos
                        }
                    }
            ) {
                val q = quad
                // Área donde se ve la imagen (encajada, sin recortar)
                val viewAspect = size.width / size.height
                val rw: Float
                val rh: Float
                if (viewAspect > aspect) { rh = size.height; rw = rh * aspect } else { rw = size.width; rh = rw / aspect }
                val ox = (size.width - rw) / 2
                val oy = (size.height - rh) / 2
                if (q != null) {
                    val path = Path().apply {
                        moveTo(ox + q[0] * rw, oy + q[1] * rh)
                        for (i in 1 until 4) lineTo(ox + q[i * 2] * rw, oy + q[i * 2 + 1] * rh)
                        close()
                    }
                    val color = if (stable >= 5) Color(0xFF00E676) else Color(0xFF42A5F5)
                    drawPath(path, color.copy(alpha = 0.22f))
                    drawPath(path, color, style = Stroke(width = 3.dp.toPx()))
                }
                focusAt?.let { drawCircle(Color.White, radius = 36.dp.toPx(), center = it, style = Stroke(2.dp.toPx())) }
            }
            Text(
                when {
                    quad == null -> "Buscando documento… (toca para enfocar)"
                    auto && stable >= 5 -> "Mantén quieto…"
                    auto -> "Documento detectado"
                    else -> "Documento detectado: toca el botón"
                },
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 8.dp)
                    .background(Color(0x88000000), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        // Barra inferior
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                Text(if (pagesCount == 0) "HD" else "$pagesCount pág.", color = Color.White, fontWeight = FontWeight.Bold)
            }
            Box(
                Modifier
                    .size(76.dp)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(8.dp)
                    .background(Color.White, CircleShape)
                    .clickable { takePhoto() },
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                if (pagesCount > 0) {
                    Button(onClick = onFinish) { Text("Listo ($pagesCount)") }
                }
            }
        }
    }
}

/** Detecta el documento en un cuadro de la cámara. Devuelve (esquinas derechas, ancho/alto). */
private fun analyze(image: ImageProxy): Pair<FloatArray?, Float> {
    val plane = image.planes[0]
    val buf = plane.buffer
    val rowStride = plane.rowStride
    val pixStride = plane.pixelStride
    val w = image.width
    val h = image.height
    val rot = image.imageInfo.rotationDegrees
    val uprightAspect = if (rot == 90 || rot == 270) h.toFloat() / w else w.toFloat() / h
    val step = max(1, max(w, h) / 400)
    val sw = w / step
    val sh = h / step
    val gray = IntArray(sw * sh)
    for (y in 0 until sh) {
        val rowBase = y * step * rowStride
        for (x in 0 until sw) {
            gray[y * sw + x] = buf.get(rowBase + x * step * pixStride).toInt() and 0xFF
        }
    }
    val r = DocDetector.detect(gray, sw, sh) ?: return null to uprightAspect
    val c = r.corners
    val out = FloatArray(8)
    for (i in 0 until 4) {
        val u = c[i * 2]; val v = c[i * 2 + 1]
        val (nx, ny) = when (rot) {
            90 -> (1 - v) to u
            180 -> (1 - u) to (1 - v)
            270 -> v to (1 - u)
            else -> u to v
        }
        out[i * 2] = nx; out[i * 2 + 1] = ny
    }
    return orderCorners(out) to uprightAspect
}

// ------------------------------------------------------------------
// Recorte con esquinas ajustables
// ------------------------------------------------------------------

@Composable
private fun CropPart(
    image: ImageBitmap,
    detected: FloatArray?,
    onRetake: () -> Unit,
    onAccept: (FloatArray) -> Unit,
) {
    val start = detected ?: HdImage.DEFAULT_CORNERS
    val corners = remember { mutableStateListOf(*start.toTypedArray()) }
    var active by remember { mutableIntStateOf(-1) }

    Column(Modifier.fillMaxSize()) {
        Text(
            if (detected != null) "Revisa el recorte. Arrastra una esquina si hace falta."
            else "No se detectó el borde: arrastra las 4 esquinas al documento.",
            color = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp),
        )
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(24.dp)
        ) {
            val bw = constraints.maxWidth.toFloat()
            val bh = constraints.maxHeight.toFloat()
            val ia = image.width.toFloat() / image.height
            val rw: Float
            val rh: Float
            if (bw / bh > ia) { rh = bh; rw = rh * ia } else { rw = bw; rh = rw / ia }
            val rect = Rect((bw - rw) / 2, (bh - rh) / 2, (bw - rw) / 2 + rw, (bh - rh) / 2 + rh)
            val grab = with(LocalDensity.current) { 48.dp.toPx() }

            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(rect) {
                        detectDragGestures(
                            onDragStart = { pos ->
                                var best = -1
                                var bestD = grab
                                for (i in 0 until 4) {
                                    val px = rect.left + corners[i * 2] * rect.width
                                    val py = rect.top + corners[i * 2 + 1] * rect.height
                                    val d = hypot(pos.x - px, pos.y - py)
                                    if (d < bestD) { bestD = d; best = i }
                                }
                                active = best
                            },
                            onDragEnd = { active = -1 },
                            onDragCancel = { active = -1 },
                            onDrag = { change, drag ->
                                val i = active
                                if (i >= 0) {
                                    change.consume()
                                    corners[i * 2] = (corners[i * 2] + drag.x / rect.width).coerceIn(0f, 1f)
                                    corners[i * 2 + 1] = (corners[i * 2 + 1] + drag.y / rect.height).coerceIn(0f, 1f)
                                }
                            },
                        )
                    }
            ) {
                drawImage(
                    image,
                    dstOffset = IntOffset(rect.left.toInt(), rect.top.toInt()),
                    dstSize = IntSize(rect.width.toInt(), rect.height.toInt()),
                )
                val pts = (0 until 4).map { Offset(rect.left + corners[it * 2] * rect.width, rect.top + corners[it * 2 + 1] * rect.height) }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y); for (i in 1 until 4) lineTo(pts[i].x, pts[i].y); close()
                }
                drawPath(path, Color(0x3342A5F5))
                drawPath(path, Color(0xFF42A5F5), style = Stroke(width = 3.dp.toPx()))
                pts.forEachIndexed { i, p ->
                    drawCircle(Color.White, radius = 14.dp.toPx(), center = p)
                    drawCircle(Color(0xFF1565C0), radius = 14.dp.toPx(), center = p, style = Stroke(3.dp.toPx()))
                    if (i == active) drawCircle(Color(0x5542A5F5), radius = 28.dp.toPx(), center = p)
                }

                // Lupa para afinar la esquina que se está moviendo
                val i = active
                if (i >= 0) {
                    val p = pts[i]
                    val r = 60.dp.toPx()
                    val center = if (p.x < size.width / 2) Offset(size.width - r - 8.dp.toPx(), r + 8.dp.toPx()) else Offset(r + 8.dp.toPx(), r + 8.dp.toPx())
                    val zoom = 3f
                    val scale = image.width / rect.width
                    val srcHalf = (r / zoom * scale).toInt().coerceAtLeast(4)
                    val sx = (corners[i * 2] * image.width).toInt()
                    val sy = (corners[i * 2 + 1] * image.height).toInt()
                    val left = (sx - srcHalf).coerceIn(0, max(0, image.width - 2 * srcHalf))
                    val top = (sy - srcHalf).coerceIn(0, max(0, image.height - 2 * srcHalf))
                    val srcSize = IntSize(min(2 * srcHalf, image.width), min(2 * srcHalf, image.height))
                    val clip = Path().apply { addOval(Rect(center, r)) }
                    clipPath(clip) {
                        drawRect(Color.Black, topLeft = Offset(center.x - r, center.y - r), size = GSize(2 * r, 2 * r))
                        drawImage(
                            image,
                            srcOffset = IntOffset(left, top),
                            srcSize = srcSize,
                            dstOffset = IntOffset((center.x - r).toInt(), (center.y - r).toInt()),
                            dstSize = IntSize((2 * r).toInt(), (2 * r).toInt()),
                        )
                    }
                    // Punto exacto de la esquina dentro de la lupa
                    val fx = (sx - left).toFloat() / srcSize.width
                    val fy = (sy - top).toFloat() / srcSize.height
                    val mark = Offset(center.x - r + fx * 2 * r, center.y - r + fy * 2 * r)
                    drawLine(Color(0xFF00E676), Offset(mark.x - 12.dp.toPx(), mark.y), Offset(mark.x + 12.dp.toPx(), mark.y), 2.dp.toPx())
                    drawLine(Color(0xFF00E676), Offset(mark.x, mark.y - 12.dp.toPx()), Offset(mark.x, mark.y + 12.dp.toPx()), 2.dp.toPx())
                    drawCircle(Color.White, radius = r, center = center, style = Stroke(3.dp.toPx()))
                }
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(onClick = onRetake, modifier = Modifier.weight(1f)) { Text("Repetir", color = Color.White) }
            OutlinedButton(
                onClick = {
                    val src = if (detected != null && corners.toList() != detected.toList()) detected else floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
                    for (k in 0 until 8) corners[k] = src[k]
                },
                modifier = Modifier.weight(1f),
            ) { Text(if (detected != null && corners.toList() != detected.toList()) "Detectado" else "Todo", color = Color.White) }
            Button(
                onClick = { onAccept(orderCorners(corners.toFloatArray())) },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00C853)),
            ) { Text("Recortar") }
        }
    }
}
