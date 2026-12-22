package com.teest.filebrowser

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// ───────────── search bar that grows out of the top-bar search button ─────────────

private val SearchOrigin = TransformOrigin(0.82f, 0f)

@Composable
fun BoxScope.SearchPill(
    visible: Boolean, query: String, onQuery: (String) -> Unit, onSubmit: () -> Unit,
    status: String?, statusError: Boolean = false, busy: Boolean = false, canNavigate: Boolean = false,
    onPrev: () -> Unit = {}, onNext: () -> Unit = {}, onClose: () -> Unit,
) {
    BackHandler(enabled = visible) { onClose() }
    val focus = remember { FocusRequester() }
    val fm = LocalFocusManager.current
    LaunchedEffect(visible) { if (visible) { delay(120); runCatching { focus.requestFocus() } } else fm.clearFocus() }
    AnimatedVisibility(
        visible, Modifier.align(Alignment.TopCenter),
        enter = fadeIn(tween(160)) + scaleIn(tween(280, easing = FastOutSlowInEasing), initialScale = 0.15f, transformOrigin = SearchOrigin),
        exit = fadeOut(tween(140)) + scaleOut(tween(220, easing = FastOutSlowInEasing), targetScale = 0.15f, transformOrigin = SearchOrigin),
    ) {
        Surface(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp, shadowElevation = 4.dp,
        ) {
            Row(Modifier.padding(start = 16.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    query, onQuery, Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text("Suchen") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                )
                if (busy) AppCircularProgress(Modifier.padding(8.dp).size(22.dp))
                else if (status != null) Text(status, style = MaterialTheme.typography.labelLarge,
                    color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 4.dp))
                if (canNavigate) {
                    IconButton(onPrev) { Icon(Icons.Filled.KeyboardArrowUp, "Vorheriger Treffer") }
                    IconButton(onNext) { Icon(Icons.Filled.KeyboardArrowDown, "Nächster Treffer") }
                } else IconButton(onSubmit) { Icon(Icons.Filled.Search, "Suchen") }
                IconButton(onClose) { Icon(Icons.Filled.Close, "Suche schließen") }
            }
        }
    }
}

/** Search inside a [WebView] (documents, e-books, mail, html) using the built-in find API. */
class WebSearch {
    var wv: WebView? = null
    var open by mutableStateOf(false)
    var query by mutableStateOf("")
    var total by mutableStateOf(0)
    var current by mutableStateOf(0)
    var searched by mutableStateOf(false)

    fun attach(w: WebView) {
        wv = w
        w.setFindListener { active, count, done ->
            if (done) { current = active; total = count; searched = true }
        }
    }
    fun run() { searched = false; if (query.isBlank()) { wv?.clearMatches(); total = 0 } else wv?.findAllAsync(query) }
    fun next(fwd: Boolean) { wv?.findNext(fwd) }
    fun close() { open = false; query = ""; total = 0; searched = false; wv?.clearMatches() }
    val status: String? get() = when {
        total > 0 -> "${current + 1}/$total"
        searched && query.isNotBlank() -> "Keine Treffer"
        else -> null
    }
}

@Composable
fun WebSearchAction(s: WebSearch) {
    IconButton({ if (s.open) s.close() else s.open = true }) { Icon(Icons.Filled.Search, "Suchen") }
}

@Composable
fun BoxScope.WebSearchOverlay(s: WebSearch) {
    SearchPill(s.open, s.query, { s.query = it; s.run() }, { s.run() }, s.status, statusError = s.total == 0,
        canNavigate = s.total > 0, onPrev = { s.next(false) }, onNext = { s.next(true) }, onClose = { s.close() })
}

// ───────────── scroll indicator + fast-scroll handle ─────────────

/**
 * Wraps scrollable [content]: while it scrolls a slim bar on the right shows the position; when scrolling fast (or
 * touched) it grows into a handle that can be dragged to jump anywhere – like in browsers and chat apps.
 */
@Composable
fun ScrollThumbBox(
    modifier: Modifier,
    progress: () -> Float,
    viewport: (Float) -> Float,
    canScroll: () -> Boolean,
    onSeek: (Float) -> Unit,
    active: () -> Boolean = { true },
    onSeekEnd: () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val bgNow = LocalThumbBg.current ?: MaterialTheme.colorScheme.background
    val thumbColor = LocalThumbColor.current ?: run {
        // the accent colour, unless it would vanish on this background (e.g. a dark accent on black): then light on dark / dark on light
        val acc = MaterialTheme.colorScheme.primary
        val l1 = acc.luminance() + 0.05f; val l2 = bgNow.luminance() + 0.05f
        val ratio = maxOf(l1, l2) / minOf(l1, l2)
        if (ratio >= 3f) acc else if (bgNow.luminance() < 0.5f) Color(0xFFE6E6E6) else Color(0xFF2A2A2A)
    }
    var boxH by remember { mutableStateOf(0f) }
    var shown by remember { mutableStateOf(false) }
    var fast by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableStateOf(0f) }
    val seek by rememberUpdatedState(onSeek)
    val can0 by rememberUpdatedState(canScroll)
    val act by rememberUpdatedState(active)
    val can = { can0() && act() }
    val prog by rememberUpdatedState(progress)
    val vp by rememberUpdatedState(viewport)
    val visible = shown || dragging
    LaunchedEffect(dragging) { ThumbDrag.active = dragging }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { ThumbDrag.active = false } }
    val visibleNow by rememberUpdatedState(visible)
    LaunchedEffect(Unit) {
        var last = prog(); var lastT = System.nanoTime()
        snapshotFlow { prog() }.drop(1).collectLatest { p ->
            val now = System.nanoTime(); val dt = ((now - lastT) / 1e9f).coerceAtLeast(0.001f)
            val v = abs(p - last) / dt
            last = p; lastT = now
            if (can()) { shown = true; if (v > 0.6f) fast = true; delay(if (fast) 1600 else 900); shown = false; fast = false }
        }
    }
    val alpha by animateFloatAsState(if (visible) 1f else 0f, tween(220), label = "thumbAlpha")
    val width by animateDpAsState(if (dragging) 10.dp else 4.dp, tween(160), label = "thumbW")
    val padPx = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
    val minThumb = with(androidx.compose.ui.platform.LocalDensity.current) { 44.dp.toPx() }
    Box(
        modifier.onSizeChanged { boxH = it.height.toFloat() }.pointerInput(Unit) {
            val touch = 36.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (!visibleNow || !can() || down.position.x < size.width - touch) return@awaitEachGesture
                down.consume(); dragging = true
                fun at(y: Float) {
                    val track = boxH - 2 * padPx
                    val th = max(minThumb, vp(track) * track).coerceAtMost(track)
                    val f = ((y - padPx - th / 2f) / (track - th).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    dragFrac = f; seek(f)
                }
                at(down.position.y)
                do {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    ev.changes.forEach { if (it.pressed) at(it.position.y); it.consume() }
                } while (ev.changes.any { it.pressed })
                dragging = false
                onSeekEnd()
            }
        },
    ) {
        content()
        if (alpha > 0.01f && boxH > 0f && can()) {
            val track = boxH - 2 * padPx
            val th = max(minThumb, vp(track) * track).coerceAtMost(track)
            Box(
                Modifier.align(Alignment.TopEnd)
                    .offset { IntOffset(-4.dp.roundToPx(), (padPx + (if (dragging) dragFrac else prog()).coerceIn(0f, 1f) * (track - th)).roundToInt()) }
                    .width(width).height(with(androidx.compose.ui.platform.LocalDensity.current) { th.toDp() })
                    .alpha(alpha)
                    .background(thumbColor.copy(alpha = if (dragging) 0.95f else 0.6f), RoundedCornerShape(50)),
            )
        }
    }
}

@Composable
fun LazyScrollThumb(
    state: LazyListState, modifier: Modifier = Modifier.fillMaxSize(), active: () -> Boolean = { true },
    startIndex: () -> Int = { 0 }, content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    // The bar only covers the items from startIndex on (the home screen starts it at "Zuletzt geöffnet"). Items can have very
    // different heights (home screen), so every height that was ever seen is remembered; items not seen yet count with the
    // average of the known ones. That keeps length and position of the bar stable while scrolling and dragging.
    val cache = remember(state) { object { var sizes = IntArray(0) } }
    class Est(val total: Float, val above: Float, val vp: Float, val avg: Float)
    fun est(): Est {
        val info = state.layoutInfo
        val n = info.totalItemsCount
        if (cache.sizes.size != n) cache.sizes = IntArray(n)
        val arr = cache.sizes
        val vis = info.visibleItemsInfo
        for (v in vis) if (v.index < n) arr[v.index] = v.size
        val st = startIndex().coerceIn(0, n)
        var ks = 0L; var kc = 0
        for (i in st until n) { val z = arr[i]; if (z > 0) { ks += z; kc++ } }
        val avg = if (kc == 0) 1f else ks.toFloat() / kc
        val total = ks + (n - st - kc) * avg
        val first = vis.firstOrNull()
        var above = 0f
        if (first != null && first.index >= st) {
            for (i in st until first.index) { val z = arr[i]; above += if (z > 0) z.toFloat() else avg }
            above += state.firstVisibleItemScrollOffset
        }
        val vp = (info.viewportEndOffset - info.viewportStartOffset).toFloat()
        return Est(total, above, vp, avg)
    }
    ScrollThumbBox(
        modifier,
        progress = {
            val e = est(); val span = e.total - e.vp
            if (span <= 1f) 0f else (e.above / span).coerceIn(0f, 1f)
        },
        viewport = { _ ->
            val e = est()
            if (e.total <= 0f) 1f else (e.vp / e.total).coerceIn(0.02f, 1f)
        },
        canScroll = { val e = est(); e.total > e.vp + 1f && state.layoutInfo.visibleItemsInfo.isNotEmpty() },
        onSeek = { f ->
            val e = est()
            val n = state.layoutInfo.totalItemsCount
            var t = f * (e.total - e.vp).coerceAtLeast(0f)
            var i = startIndex().coerceIn(0, n)
            while (i < n - 1) {
                val z = cache.sizes[i].let { if (it > 0) it.toFloat() else e.avg }
                if (t < z) break
                t -= z; i++
            }
            val off = t.roundToInt().coerceAtLeast(0) // pixel-exact, so dragging scrolls smoothly instead of item by item
            scope.launch { state.scrollToItem(i, off) }
        },
        active = active,
        content = content,
    )
}

/** Colour of the scroll bar; null = the accent colour. The PDF viewer sets it when the accent would vanish on the page. */
val LocalThumbColor = androidx.compose.runtime.compositionLocalOf<Color?> { null }

/** The colour behind the scroll bar when it is not the theme background (viewers with a black page). */
val LocalThumbBg = androidx.compose.runtime.compositionLocalOf<Color?> { null }

/** True while a scroll bar is being dragged: lists switch their item animations off so they really scroll. */
object ThumbDrag { var active by androidx.compose.runtime.mutableStateOf(false) }

@Composable
fun GridScrollThumb(
    state: androidx.compose.foundation.lazy.grid.LazyGridState, modifier: Modifier = Modifier.fillMaxSize(),
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    // measured in rows: columns = items on the first visible row, row height = height of the first visible item
    fun cols(): Int {
        val v = state.layoutInfo.visibleItemsInfo
        val y = v.firstOrNull()?.offset?.y ?: return 1
        return v.count { it.offset.y == y }.coerceAtLeast(1)
    }
    fun rowH(): Float = (state.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.height ?: 1).toFloat().coerceAtLeast(1f)
    fun totalRows() = (state.layoutInfo.totalItemsCount + cols() - 1) / cols()
    fun visibleRows(): Float {
        val info = state.layoutInfo
        return ((info.viewportEndOffset - info.viewportStartOffset) / rowH()).coerceAtLeast(1f)
    }
    ScrollThumbBox(
        modifier,
        progress = {
            val span = totalRows() - visibleRows()
            if (span <= 0.01f) 0f else {
                val row = state.firstVisibleItemIndex / cols() + state.firstVisibleItemScrollOffset / rowH()
                (row / span).coerceIn(0f, 1f)
            }
        },
        viewport = { _ -> if (totalRows() == 0) 1f else (visibleRows() / totalRows()).coerceIn(0.02f, 1f) },
        canScroll = { totalRows() > visibleRows() + 0.01f && state.layoutInfo.visibleItemsInfo.isNotEmpty() },
        onSeek = { f ->
            val t = (f * (totalRows() - visibleRows())).coerceAtLeast(0f)
            val row = t.toInt()
            val off = ((t - row) * rowH()).roundToInt()
            scope.launch { state.scrollToItem(row * cols(), off) }
        },
        content = content,
    )
}

@Composable
fun PagerScrollThumb(state: PagerState, modifier: Modifier = Modifier.fillMaxSize(), content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    ScrollThumbBox(
        modifier,
        progress = { if (state.pageCount <= 1) 0f else ((state.currentPage + state.currentPageOffsetFraction) / (state.pageCount - 1)).coerceIn(0f, 1f) },
        viewport = { _ -> 0f },
        canScroll = { state.pageCount > 1 },
        onSeek = { f ->
            // continuous: the page position between two pages follows the finger, so dragging scrolls smoothly
            val t = f * (state.pageCount - 1)
            val p = t.roundToInt().coerceIn(0, state.pageCount - 1)
            scope.launch { state.scrollToPage(p, (t - p).coerceIn(-0.5f, 0.5f)) }
        },
        onSeekEnd = { scope.launch { state.animateScrollToPage(state.currentPage) } },
        content = content,
    )
}

@Composable
fun ScrollStateThumb(state: ScrollState, modifier: Modifier = Modifier.fillMaxSize(), content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    ScrollThumbBox(
        modifier,
        progress = { if (state.maxValue <= 0) 0f else state.value.toFloat() / state.maxValue },
        viewport = { track -> if (state.maxValue <= 0) 1f else (track / (track + state.maxValue)).coerceIn(0.02f, 1f) },
        canScroll = { state.maxValue > 0 },
        onSeek = { f -> scope.launch { state.scrollTo((f * state.maxValue).roundToInt()) } },
        content = content,
    )
}

/** A LazyColumn with the scroll indicator / fast-scroll handle. */
@Composable
fun ThumbLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    contentPadding: androidx.compose.foundation.layout.PaddingValues = androidx.compose.foundation.layout.PaddingValues(0.dp),
    active: () -> Boolean = { true },
    startIndex: () -> Int = { 0 },
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    LazyScrollThumb(state, modifier, active, startIndex) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = contentPadding, content = content)
    }
}
