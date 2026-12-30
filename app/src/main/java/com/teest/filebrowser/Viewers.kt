package com.teest.filebrowser

import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.material.icons.filled.RotateLeft
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculatePan
import kotlin.math.abs
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.setValue
import java.io.File

private fun pop(state: AppState) = state.pop()

// ───────────────────────── Images ─────────────────────────

fun imageSize(f: File): Pair<Int, Int>? {
    if (f.ext in IMAGE_CUSTOM_EXT) return null
    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { android.graphics.BitmapFactory.decodeFile(f.path, o) }
    return if (o.outWidth > 0 && o.outHeight > 0) o.outWidth to o.outHeight else null
}

/** Applies the quarter turns to the pixels (JPEG/PNG/WEBP only). Returns true on success. */
private fun saveRotated(f: File, quarterTurns: Int): Boolean = runCatching {
    val deg = ((quarterTurns % 4) + 4) % 4 * 90f
    if (deg == 0f) return@runCatching true
    val format = when (f.ext) {
        "jpg", "jpeg" -> Bitmap.CompressFormat.JPEG
        "png" -> Bitmap.CompressFormat.PNG
        "webp" -> if (android.os.Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP
        else -> return@runCatching false
    }
    var exifDeg = 0f
    var flip = false
    if (format == Bitmap.CompressFormat.JPEG) {
        val exif = androidx.exifinterface.media.ExifInterface(f.path)
        when (exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
            3 -> exifDeg = 180f
            6 -> exifDeg = 90f
            8 -> exifDeg = 270f
            2 -> flip = true
        }
    }
    val src = android.graphics.BitmapFactory.decodeFile(f.path) ?: return@runCatching false
    val m = android.graphics.Matrix()
    if (flip) m.postScale(-1f, 1f)
    m.postRotate(exifDeg + deg)
    val out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    val tmp = File(f.parentFile, f.name + ".tmp")
    tmp.outputStream().use { out.compress(format, 95, it) }
    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    if (format == Bitmap.CompressFormat.JPEG) {
        runCatching {
            val e = androidx.exifinterface.media.ExifInterface(f.path)
            e.setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, "1")
            e.saveAttributes()
        }
    }
    true
}.getOrDefault(false)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageViewer(state: AppState, files: List<File>, start: Int) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = start) { files.size }
    val turns = remember { androidx.compose.runtime.mutableStateMapOf<Int, Int>() }
    val versions = remember { androidx.compose.runtime.mutableStateMapOf<Int, Int>() }
    val page = pager.currentPage.coerceIn(0, files.lastIndex)
    val current = files[page]
    val canSave = current.ext in setOf("jpg", "jpeg", "png", "webp") && current.canWrite()
    val pending = turns[page] ?: 0
    var showBg by remember { mutableStateOf(false) }
    if (showBg) BgRemoveDialog(current, { showBg = false }, { state.refresh() })
    var showEnhance by remember { mutableStateOf(false) }
    if (showEnhance) EnhanceDialog(current, { showEnhance = false }, { state.refresh() })
    var translateText by remember { mutableStateOf<String?>(null) }
    translateText?.let { TranslateDialog(it) { translateText = null } }
    GlassScaffold(
        containerColor = Color.Black,
        topBar = {
            BackTopBar("${current.name}  (${page + 1}/${files.size})", { pop(state) }) {
                ViewerMenu(state, current) { close ->
                    DropdownMenuItem({ Text("Nach links drehen") }, { turns[page] = pending - 1; close() },
                        leadingIcon = { Icon(Icons.Filled.RotateLeft, null) })
                    DropdownMenuItem({ Text("Nach rechts drehen") }, { turns[page] = pending + 1; close() },
                        leadingIcon = { Icon(Icons.Filled.RotateRight, null) })
                    if (pending % 4 != 0 && canSave) DropdownMenuItem({ Text("Drehung speichern") }, {
                        close()
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { saveRotated(current, pending) }
                            if (ok) { turns[page] = 0; versions[page] = (versions[page] ?: 0) + 1; toast(ctx, "Drehung gespeichert") }
                            else toast(ctx, "Speichern nicht möglich")
                        }
                    }, leadingIcon = { Icon(Icons.Filled.Save, null) })
                    DropdownMenuItem({ Text("Hintergrund entfernen") }, { showBg = true; close() },
                        leadingIcon = { Icon(Icons.Filled.AutoFixHigh, null) })
                    DropdownMenuItem({ Text("Verbessern …") }, { showEnhance = true; close() },
                        leadingIcon = { Icon(Icons.Filled.AutoAwesome, null) })
                    DropdownMenuItem({ Text("Text im Bild übersetzen …") }, {
                        close()
                        val f = current
                        scope.launch {
                            val text = withContext(Dispatchers.IO) {
                                loadBitmapScaled(f, 2400)?.let { bm -> recognizeLines(bm).joinToString("") { it.text + if (it.eol) "\n" else " " } }.orEmpty()
                            }
                            if (text.isBlank()) toast(ctx, "Kein Text im Bild gefunden") else translateText = text.trim()
                        }
                    }, leadingIcon = { Icon(Icons.Filled.Translate, null) })
                }
            }
        },
    ) { pad ->
        HorizontalPager(pager, Modifier.padding(pad).fillMaxSize().underBar()) { p ->
            ZoomableImage(files[p], turns[p] ?: 0, versions[p] ?: 0)
        }
    }
}

@Composable
fun ZoomableImage(file: File, quarterTurns: Int = 0, version: Int = 0) {
    val ctx = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offX by remember { mutableFloatStateOf(0f) }
    var offY by remember { mutableFloatStateOf(0f) }
    val custom = file.ext in IMAGE_CUSTOM_EXT
    val bitmap by produceState<Bitmap?>(null, file, version) {
        value = if (custom) withContext(Dispatchers.IO) { decodeCustomImage(file) } else null
    }
    val dims by produceState<Pair<Int, Int>?>(null, file, version) {
        value = withContext(Dispatchers.IO) { imageSize(file) }
    }
    // the picture is fitted into the area below the top bar (the pager reaches up under the bar, so it can scroll beneath it when zoomed)
    val barInset = LocalBarInset.current + 4.dp
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val qrOn = LocalSettings.current?.qrDetect != false
    val qr by produceState<String?>(null, file, version, qrOn, bitmap) {
        value = if (!qrOn) null else withContext(Dispatchers.IO) {
            runCatching {
                val bm = bitmap ?: run {
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.path, o)
                    var sm = 1
                    while (maxOf(o.outWidth, o.outHeight) / sm > 2000) sm *= 2
                    android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sm })
                }
                bm?.let { scanQr(it) }
            }.getOrNull()
        }
    }
    var qrClosed by remember(file) { mutableStateOf(false) }
    val selOn = LocalSettings.current?.selectImageText != false
    // text in the picture, found in the background; it is laid over the picture as selectable text
    val textLines by produceState<List<TextLine>>(emptyList(), file, version, bitmap, selOn) {
        value = if (!selOn) emptyList() else {
            kotlinx.coroutines.delay(500)
            val bm = withContext(Dispatchers.IO) {
                runCatching {
                    bitmap ?: run {
                        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        android.graphics.BitmapFactory.decodeFile(file.path, o)
                        var sm = 1
                        while (maxOf(o.outWidth, o.outHeight) / sm > 2400) sm *= 2
                        android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = sm })
                    }
                }.getOrNull()
            }
            if (bm == null) emptyList() else recognizeLines(bm)
        }
    }
    val angle by androidx.compose.animation.core.animateFloatAsState(
        quarterTurns * 90f, androidx.compose.animation.core.tween(280), label = "rot")
    androidx.compose.runtime.LaunchedEffect(quarterTurns) { scale = 1f; offX = 0f; offY = 0f }
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(quarterTurns, dims, bitmap, barInset) {
            fun clampTo(o: Float, content: Float, view: Float) =
                if (content <= view) 0f else o.coerceIn(-(content - view) / 2f, (content - view) / 2f)
            awaitEachGesture {
                val down0 = awaitFirstDown(requireUnconsumed = false)
                var held = false; var multi0 = false; var prev = down0.position
                var raw = scale; var snapped = false   // the finger's own zoom; the picture "clicks in" when it just fills the screen
                do {
                    val ev = awaitPointerEvent()
                    val n = ev.changes.count { it.pressed }
                    if (n >= 2) multi0 = true
                    ev.changes.firstOrNull()?.let {
                        if (!held && !multi0 && it.uptimeMillis - down0.uptimeMillis >= viewConfiguration.longPressTimeoutMillis &&
                            kotlin.math.hypot(prev.x - down0.position.x, prev.y - down0.position.y) < viewConfiguration.touchSlop) held = true
                        prev = it.position
                    }
                    if (held && n == 1) continue   // long press + drag belongs to the text selection
                    if (n >= 2 || scale > 1.01f) {
                        val zoom = if (n >= 2) ev.calculateZoom() else 1f
                        val pan = ev.calculatePan()
                        val ip = barInset.toPx()
                        val vw = size.width.toFloat(); val vh = size.height.toFloat() - ip
                        val d0 = bitmap?.let { it.width to it.height } ?: dims
                        var cw = vw; var ch = vh
                        var cover = 0f   // zoom at which the picture exactly fills the screen
                        if (d0 != null) {
                            val iw = d0.first.toFloat(); val ih = d0.second.toFloat()
                            val odd = quarterTurns % 2 != 0
                            val f0 = minOf(vw / iw, vh / ih)
                            if (odd) {
                                val g = minOf(vw / ih, vh / iw)
                                cw = ih * g; ch = iw * g
                                cover = maxOf(vw / ih, vh / iw) / g
                            } else { cw = iw * f0; ch = ih * f0; cover = maxOf(vw / iw, vh / ih) / f0 }
                        }
                        val ns = if (n >= 2) {
                            raw = (raw * zoom).coerceIn(1f, 8f)
                            if (cover > 1.08f && cover < 6f && abs(raw / cover - 1f) < 0.07f) {
                                if (!snapped) { snapped = true; haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove) }
                                cover
                            } else { snapped = false; raw }
                        } else scale
                        val c = if (n >= 2) ev.calculateCentroid(useCurrent = true) else androidx.compose.ui.geometry.Offset(vw / 2f, ip + vh / 2f)
                        val cx = c.x - vw / 2f; val cy = c.y - ip - vh / 2f
                        val k = ns / scale
                        val nx = clampTo(cx - k * (cx - offX) + pan.x, cw * ns, vw)
                        val ny = clampTo(cy - k * (cy - offY) + pan.y, ch * ns, vh)
                        val movedX = abs(nx - offX) > 0.5f
                        scale = ns; offX = nx; offY = ny
                        if (n >= 2 || movedX || abs(pan.y) > abs(pan.x)) ev.changes.forEach { it.consume() }
                    }
                } while (ev.changes.any { it.pressed })
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        val ipx = with(androidx.compose.ui.platform.LocalDensity.current) { barInset.toPx() }
        val w = constraints.maxWidth.toFloat(); val h = constraints.maxHeight.toFloat() - ipx
        // while rotated by 90/270 degrees the image must shrink so it still fits the screen
        val d = bitmap?.let { it.width to it.height } ?: dims
        val oddness = (kotlin.math.abs(angle) / 90f) % 2f
        val odd = if (oddness > 1f) 2f - oddness else oddness // 0 (upright) .. 1 (sideways)
        val fitFull = if (d != null) {
            val (iw, ih) = d.first.toFloat() to d.second.toFloat()
            minOf(w / ih, h / iw) / minOf(w / iw, h / ih)
        } else minOf(w / h, h / w)
        val fit = 1f + (fitFull - 1f) * odd
        val mod = Modifier.padding(top = barInset).fillMaxSize().graphicsLayer(
            scaleX = scale * fit, scaleY = scale * fit, translationX = offX, translationY = offY, rotationZ = angle)
        val bm = bitmap
        if (custom) {
            if (bm != null) Image(bm.asImageBitmap(), file.name, mod, contentScale = ContentScale.Fit)
            else if (dims == null && bitmap == null) AppCircularProgress()
        } else {
            AsyncImage(
                model = coil.request.ImageRequest.Builder(ctx).data(file)
                    .setParameter("v", version, memoryCacheKey = version.toString())
                    .diskCachePolicy(coil.request.CachePolicy.DISABLED).build(),
                contentDescription = file.name, contentScale = ContentScale.Fit, modifier = mod,
            )
        }
        val dd = d
        // only while the picture is upright; a rotated picture would need rotated text
        if (textLines.isNotEmpty() && dd != null && quarterTurns % 4 == 0 && angle == 0f) {
            val iw = dd.first.toFloat(); val ih = dd.second.toFloat()
            val sc = minOf(w / iw, h / ih) * scale
            val ocrGroups = remember(textLines) { textLines.map { listOf(it) } }
            PlacedTextOverlay(textLines, { w / 2f + offX - iw * sc / 2f }, { ipx + h / 2f + offY - ih * sc / 2f }, iw * sc, ih * sc, groups = ocrGroups)
        }
        qr?.let { if (!qrClosed) QrChip(it, Modifier.align(Alignment.BottomCenter)) { qrClosed = true } }
    }
}

// ───────────────────────── Text ─────────────────────────

@Composable
fun TextViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    var size by remember { mutableFloatStateOf(state.settings.textSize) }
    var reload by remember { mutableIntStateOf(0) }
    var replaceOpen by remember { mutableStateOf(false) }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val content by produceState<androidx.compose.ui.text.AnnotatedString?>(null, file, dark, reload) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val raw = file.inputStream().use { it.readNBytes(2 * 1024 * 1024).toString(Charsets.UTF_8) }
                val hl = highlightFor(file, raw, dark)
                if (file.length() > 2 * 1024 * 1024)
                    androidx.compose.ui.text.buildAnnotatedString { append(hl); append("\n\n… (Datei gekürzt, nur die ersten 2 MB werden angezeigt)") }
                else hl
            }.getOrElse { androidx.compose.ui.text.AnnotatedString("Datei konnte nicht gelesen werden.") }
        }
    }
    var searchOpen by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var idx by remember { mutableIntStateOf(0) }
    val vscroll = rememberScrollState()
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    var viewH by remember { mutableFloatStateOf(0f) }
    val matches by produceState(emptyList<Int>(), content, query) {
        val c0 = content
        value = if (c0 == null || query.isBlank()) emptyList() else withContext(Dispatchers.Default) {
            val out = ArrayList<Int>(); var from = 0
            while (out.size < 5000) {
                val i = c0.text.indexOf(query, from, ignoreCase = true)
                if (i < 0) break
                out.add(i); from = i + query.length.coerceAtLeast(1)
            }
            out
        }
    }
    androidx.compose.runtime.LaunchedEffect(matches) { idx = 0 }
    val shownText = remember(content, matches, query) {
        val c0 = content
        if (c0 == null || matches.isEmpty()) c0 else androidx.compose.ui.text.buildAnnotatedString {
            append(c0)
            matches.forEach { addStyle(androidx.compose.ui.text.SpanStyle(background = Color(0x66FFEB3B)), it, it + query.length) }
        }
    }
    val padPx = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() }
    androidx.compose.runtime.LaunchedEffect(idx, matches, layout) {
        val l = layout
        if (matches.isNotEmpty() && l != null) {
            val off = matches[idx.coerceIn(0, matches.lastIndex)].coerceAtMost((l.layoutInput.text.length - 1).coerceAtLeast(0))
            val top = l.getLineTop(l.getLineForOffset(off))
            vscroll.animateScrollTo((top + padPx - viewH / 3f).toInt().coerceAtLeast(0))
        }
    }
    fun closeSearch() { searchOpen = false; query = "" }
    var translateOpen by remember { mutableStateOf(false) }
    if (translateOpen) TranslateDialog(content?.text.orEmpty()) { translateOpen = false }
    GlassScaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(file.name, { pop(state) }) {
                IconButton({ if (searchOpen) closeSearch() else searchOpen = true }) { Icon(Icons.Filled.Search, "Suchen") }
                ViewerMenu(state, file) { close ->
                    DropdownMenuItem({ Text("Suchen & Ersetzen …") }, { close(); replaceOpen = true },
                        leadingIcon = { Icon(Icons.Filled.Search, null) })
                    DropdownMenuItem({ Text("Übersetzen …") }, { close(); translateOpen = true },
                        leadingIcon = { Icon(Icons.Filled.Translate, null) })
                    DropdownMenuItem({ Text("Schriftgröße ändern (oder mit zwei Fingern zoomen)") },
                        { size = if (size >= 22f) 10f else size + 3f; state.settings.chooseTextSize(size); close() },
                        leadingIcon = { Icon(Icons.Filled.TextFields, null) })
                    DropdownMenuItem({ Text(if (state.settings.lineNumbers) "Zeilennummern ausblenden" else "Zeilennummern einblenden") },
                        { state.settings.chooseLineNumbers(!state.settings.lineNumbers); close() })
                }
            }
        },
    ) { pad ->
        if (replaceOpen) ReplaceDialog(file, query, { n -> replaceOpen = false; reload++; toast(ctx, "$n Stellen ersetzt") }) { replaceOpen = false }
        Box(Modifier.padding(pad).fillMaxSize().onSizeChanged { viewH = it.height.toFloat() }
            .pointerInput(Unit) {
                // two fingers zoom the text size; one finger keeps scrolling / selecting
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    var zoomed = false
                    do {
                        val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (ev.changes.count { it.pressed } >= 2) {
                            val z = ev.calculateZoom()
                            if (z != 1f) { size = (size * z).coerceIn(8f, 40f); zoomed = true }
                            ev.changes.forEach { it.consume() }
                        }
                    } while (ev.changes.any { it.pressed })
                    if (zoomed) state.settings.chooseTextSize(size)
                }
            }) {
            val c = content
            if (c == null) AppCircularProgress(Modifier.align(Alignment.Center))
            else {
                val lines = remember(c) { c.text.count { it == '\n' } + 1 }
                val gutter = remember(lines) { (1..lines).joinToString("\n") }
                val style = androidx.compose.ui.text.TextStyle(
                    fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size * 1.4f).sp,
                    color = MaterialTheme.colorScheme.onBackground)
                ScrollStateThumb(vscroll) {
                Row(Modifier.fillMaxSize().underBar().verticalScroll(vscroll).padding(top = 12.dp + LocalBarInset.current, bottom = 12.dp)) {
                    if (state.settings.lineNumbers) Text(gutter, Modifier.padding(horizontal = 8.dp), style = style.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.End)) else Spacer(Modifier.width(12.dp))
                    SelectionContainer(Modifier.weight(1f)) {
                        Text(shownText ?: c, Modifier.horizontalScroll(rememberScrollState())
                            .drawBehind {
                                val l = layout
                                if (l != null && matches.isNotEmpty()) {
                                    val m = matches[idx.coerceIn(0, matches.lastIndex)]
                                    if (m + query.length <= l.layoutInput.text.length)
                                        drawPath(l.getPathForRange(m, m + query.length), Color(0xAAFF9800))
                                }
                            }.padding(end = 16.dp), style = style, softWrap = false, onTextLayout = { layout = it })
                    }
                }
                }
            }
            SearchPill(
                searchOpen, query, { query = it }, {},
                status = when { matches.isNotEmpty() -> "${idx + 1}/${matches.size}"; query.isNotBlank() -> "Keine Treffer"; else -> null },
                statusError = matches.isEmpty() && query.isNotBlank(), canNavigate = matches.isNotEmpty(),
                onPrev = { idx = (idx - 1 + matches.size) % matches.size }, onNext = { idx = (idx + 1) % matches.size },
                onClose = { closeSearch() },
            )
        }
    }
}

/** Replaces text in the file itself (UTF-8) after showing how many places will change. */
@Composable
private fun ReplaceDialog(file: File, initial: String, onDone: (Int) -> Unit, onClose: () -> Unit) {
    var find by remember { mutableStateOf(initial) }
    var repl by remember { mutableStateOf("") }
    var matchCase by remember { mutableStateOf(false) }
    val raw by produceState<String?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { if (file.length() > 20_000_000L) null else file.readText() }.getOrNull() }
    }
    val count = remember(raw, find, matchCase) {
        val t = raw
        if (t == null || find.isEmpty()) 0 else { var n = 0; var i = t.indexOf(find, 0, !matchCase); while (i >= 0) { n++; i = t.indexOf(find, i + find.length, !matchCase) }; n }
    }
    val ctx = LocalContext.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose, title = { Text("Suchen & Ersetzen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Suchen") })
                androidx.compose.material3.OutlinedTextField(repl, { repl = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ersetzen durch") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(matchCase, { matchCase = it }); Text("Groß/Klein beachten", Modifier.padding(start = 10.dp))
                }
                Text(if (raw == null) "Datei wird gelesen …" else "$count Treffer", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Die Datei selbst wird geändert.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton({
                val t = raw ?: return@TextButton
                if (!file.canWrite()) { toast(ctx, "Die Datei ist schreibgeschützt"); return@TextButton }
                runCatching { file.writeText(t.replace(find, repl, ignoreCase = !matchCase)) }
                    .onSuccess { onDone(count) }.onFailure { toast(ctx, "Speichern fehlgeschlagen") }
            }, enabled = count > 0) { Text("Alle ersetzen") }
        },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

// ───────────────────────── Audio / Video ─────────────────────────

@Composable
private fun MidiPlayer(file: File) {
    val ctx = LocalContext.current
    val mp = remember(file) {
        runCatching {
            android.media.MediaPlayer().apply { setDataSource(file.path); prepare(); start() }
        }.getOrNull()
    }
    var playing by remember { mutableStateOf(true) }
    var pos by remember { mutableFloatStateOf(0f) }
    androidx.compose.runtime.LaunchedEffect(mp) {
        while (mp != null) {
            runCatching { pos = mp.currentPosition.toFloat(); playing = mp.isPlaying }
            kotlinx.coroutines.delay(250)
        }
    }
    DisposableEffect(mp) { onDispose { runCatching { mp?.release() } } }
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (mp == null) {
            Text("Diese Audiodatei kann nicht abgespielt werden.", color = Color.White)
            Button({ openExternally(ctx, file) }, Modifier.padding(top = 16.dp)) { Text("Mit anderer App öffnen") }
        } else {
            val total = runCatching { mp.duration.toFloat() }.getOrDefault(1f).coerceAtLeast(1f)
            Icon(Icons.Filled.MusicNote, null, Modifier.size(96.dp), tint = Color.White)
            androidx.compose.material3.Slider(pos.coerceIn(0f, total), { pos = it; runCatching { mp.seekTo(it.toInt()) } },
                valueRange = 0f..total, modifier = Modifier.padding(top = 24.dp))
            IconButton({ runCatching { if (mp.isPlaying) mp.pause() else mp.start() }; playing = !playing }) {
                Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Wiedergabe", Modifier.size(48.dp), tint = Color.White)
            }
        }
    }
}

private val SUB_EXT = setOf("srt", "vtt", "ass", "ssa", "ttml")

private fun subtitleFilesFor(video: File): List<File> =
    (video.parentFile?.listFiles() ?: emptyArray()).filter {
        it.isFile && it.extension.lowercase() in SUB_EXT && it.nameWithoutExtension.startsWith(video.nameWithoutExtension)
    }.sortedBy { it.name }

private fun subtitleConfig(video: File, f: File, default: Boolean): MediaItem.SubtitleConfiguration {
    val mime = when (f.extension.lowercase()) {
        "vtt" -> androidx.media3.common.MimeTypes.TEXT_VTT
        "ass", "ssa" -> androidx.media3.common.MimeTypes.TEXT_SSA
        "ttml" -> androidx.media3.common.MimeTypes.APPLICATION_TTML
        else -> androidx.media3.common.MimeTypes.APPLICATION_SUBRIP
    }
    // "film.de.srt" -> label "de"
    val label = f.nameWithoutExtension.removePrefix(video.nameWithoutExtension).trim('.', ' ', '_', '-').ifBlank { null }
    return MediaItem.SubtitleConfiguration.Builder(android.net.Uri.fromFile(f)).setMimeType(mime).setLabel(label ?: f.name)
        .setSelectionFlags(if (default) androidx.media3.common.C.SELECTION_FLAG_DEFAULT else 0).build()
}

@Composable
fun MediaViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val midi = file.ext in MIDI_EXT
    val player = remember(file) {
        if (midi) null else ExoPlayer.Builder(ctx).build().apply {
            // subtitle files next to the video with the same name start with the video (first one is shown)
            val subs = subtitleFilesFor(file).mapIndexed { i, f -> subtitleConfig(file, f, i == 0) }
            setMediaItem(MediaItem.Builder().setUri(android.net.Uri.fromFile(file)).setSubtitleConfigurations(subs).build())
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    var speed by remember(file) { mutableFloatStateOf(1f) }
    var speedDlg by remember { mutableStateOf(false) }
    var subDlg by remember { mutableStateOf(false) }
    var subsOff by remember(file) { mutableStateOf(false) }
    val act = ctx.findActivity()
    var inPip by remember { mutableStateOf(false) }
    DisposableEffect(act) {
        val l = androidx.core.util.Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { inPip = it.isInPictureInPictureMode }
        (act as? androidx.activity.ComponentActivity)?.addOnPictureInPictureModeChangedListener(l)
        onDispose { (act as? androidx.activity.ComponentActivity)?.removeOnPictureInPictureModeChangedListener(l) }
    }
    fun enterPip() {
        val a = act ?: return
        if (android.os.Build.VERSION.SDK_INT < 26 || !ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            toast(ctx, "Bild-in-Bild wird auf diesem Gerät nicht unterstützt"); return
        }
        val vs = player?.videoSize
        val ratio = if (vs != null && vs.width > 0 && vs.height > 0) (vs.width.toFloat() / vs.height).coerceIn(0.45f, 2.3f) else 16f / 9f
        runCatching {
            a.enterPictureInPictureMode(android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational((ratio * 1000).toInt(), 1000)).build())
        }.onFailure { toast(ctx, "Bild-in-Bild nicht möglich") }
    }
    if (speedDlg && player != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { speedDlg = false }, title = { Text("Geschwindigkeit") },
        text = {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f, 3f).forEach { v ->
                    androidx.compose.material3.FilterChip(speed == v, { speed = v; player.setPlaybackSpeed(v); speedDlg = false }, { Text(if (v == 1f) "Normal" else "${v}x") })
                }
            }
        },
        confirmButton = { TextButton({ speedDlg = false }) { Text("Schließen") } },
    )
    if (subDlg && player != null) {
        val subs = remember(file) { (file.parentFile?.listFiles() ?: emptyArray()).filter { it.isFile && it.extension.lowercase() in SUB_EXT }.sortedBy { it.name.lowercase() } }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { subDlg = false }, title = { Text("Untertitel") },
            text = {
                Column {
                    if (subs.isEmpty()) Text("Im Ordner liegen keine Untertitel-Dateien (.srt, .vtt, .ass).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    subs.forEach { f ->
                        Text(f.name, Modifier.fillMaxWidth().clickable {
                            subDlg = false
                            val pos = player.currentPosition
                            player.setMediaItem(MediaItem.Builder().setUri(android.net.Uri.fromFile(file))
                                .setSubtitleConfigurations(listOf(subtitleConfig(file, f, true))).build(), pos)
                            player.prepare(); subsOff = false
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, false).build()
                        }.padding(vertical = 12.dp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
            },
            confirmButton = { TextButton({ subDlg = false }) { Text("Schließen") } },
        )
    }
    val land = androidx.compose.ui.platform.LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val full = land && player != null
    // landscape video: hide the system bars (full screen)
    DisposableEffect(full) {
        var act: android.content.Context = ctx
        while (act is android.content.ContextWrapper && act !is android.app.Activity) act = act.baseContext
        val win = (act as? android.app.Activity)?.window
        val c = win?.let { androidx.core.view.WindowCompat.getInsetsController(it, it.decorView) }
        if (full && c != null) {
            c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onDispose { c?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }
    var zoom by remember(file) { mutableFloatStateOf(1f) }
    var zx by remember(file) { mutableFloatStateOf(0f) }
    var zy by remember(file) { mutableFloatStateOf(0f) }
    GlassScaffold(
        blurBehind = false,
        containerColor = Color.Black,
        topBar = {
            if (!full && !inPip) BackTopBar(file.name, { pop(state) }) {
                ViewerMenu(state, file) { close ->
                    if (player != null) {
                        DropdownMenuItem({ Text("Geschwindigkeit (${if (speed == 1f) "normal" else "${speed}x"})") }, { close(); speedDlg = true })
                        DropdownMenuItem({ Text("Untertitel laden …") }, { close(); subDlg = true })
                        DropdownMenuItem({ Text(if (subsOff) "Untertitel einblenden" else "Untertitel ausblenden") }, {
                            close(); subsOff = !subsOff
                            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_TEXT, subsOff).build()
                        })
                        DropdownMenuItem({ Text("Bild-in-Bild") }, { close(); enterPip() })
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(if (full) androidx.compose.foundation.layout.PaddingValues(0.dp) else pad).fillMaxSize()) {
            if (player == null) MidiPlayer(file)
            else AndroidView(
                factory = { c -> PlayerView(c).apply { this.player = player; useController = true; controllerShowTimeoutMs = 3000 } },
                update = { it.useController = !inPip },
                modifier = Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                            do {
                                val ev = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                val n = ev.changes.count { it.pressed }
                                if (n >= 2 || zoom > 1.01f) {
                                    val z = if (n >= 2) ev.calculateZoom() else 1f
                                    val pan = ev.calculatePan()
                                    val ns = (zoom * z).coerceIn(1f, 6f)
                                    val mx = size.width * (ns - 1f) / 2f; val my = size.height * (ns - 1f) / 2f
                                    zx = (zx + pan.x).coerceIn(-mx, mx); zy = (zy + pan.y).coerceIn(-my, my)
                                    zoom = ns
                                    if (ns <= 1.001f) { zx = 0f; zy = 0f }
                                    if (n >= 2 || pan != androidx.compose.ui.geometry.Offset.Zero) ev.changes.forEach { it.consume() }
                                }
                            } while (ev.changes.any { it.pressed })
                        }
                    }
                    .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = zx, translationY = zy),
            )
        }
    }
}
