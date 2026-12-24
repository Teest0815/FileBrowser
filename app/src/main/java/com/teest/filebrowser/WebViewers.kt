package com.teest.filebrowser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.View
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NavigateBefore
import androidx.compose.material.icons.automirrored.filled.NavigateNext
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Code
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

@Composable
private fun isDarkTheme() = MaterialTheme.colorScheme.background.luminance() < 0.5f

private tailrec fun Context.activity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.activity()
    else -> null
}

/** What every page needs, with or without internet: target=_blank links, prompt(), full-screen video, location. */
private open class BaseChrome(val ctx: Context, val onFull: (Boolean) -> Unit) : android.webkit.WebChromeClient() {
    private var custom: View? = null
    private var customCb: android.webkit.WebChromeClient.CustomViewCallback? = null
    val fullscreen get() = custom != null

    fun hideCustom() { onHideCustomView() }

    override fun onShowCustomView(view: View, callback: android.webkit.WebChromeClient.CustomViewCallback) {
        val act = ctx.activity()
        val decor = act?.window?.decorView as? android.widget.FrameLayout
        if (decor == null) { callback.onCustomViewHidden(); return }
        if (custom != null) { callback.onCustomViewHidden(); return }
        custom = view; customCb = callback
        view.setBackgroundColor(android.graphics.Color.BLACK)
        decor.addView(view, android.widget.FrameLayout.LayoutParams(-1, -1))
        androidx.core.view.WindowCompat.getInsetsController(act.window, decor).apply {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        }
        onFull(true)
    }

    override fun onHideCustomView() {
        val v = custom ?: return
        val act = ctx.activity()
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        custom = null
        customCb?.onCustomViewHidden(); customCb = null
        act?.window?.let { w -> androidx.core.view.WindowCompat.getInsetsController(w, w.decorView).show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
        onFull(false)
    }

    // target="_blank" and window.open: open in the same view instead of silently doing nothing
    override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
        val tmp = WebView(view.context)
        tmp.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                view.loadUrl(req.url.toString()); v.destroy(); return true
            }
        }
        (resultMsg.obj as WebView.WebViewTransport).webView = tmp
        resultMsg.sendToTarget()
        return true
    }

    override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String?, result: android.webkit.JsPromptResult): Boolean {
        val input = android.widget.EditText(ctx).apply { setText(defaultValue) }
        android.app.AlertDialog.Builder(ctx).setMessage(message).setView(input).setCancelable(false)
            .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm(input.text.toString()) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }.show()
        return true
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: android.webkit.GeolocationPermissions.Callback?) {
        val ok = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        callback?.invoke(origin, ok, false)
    }
}

/** A WebView wrapper. [network] = pages may load http(s) content; [js] = JavaScript allowed. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebPage(
    url: String, js: Boolean, network: Boolean, modifier: Modifier = Modifier,
    onFinished: ((WebView) -> Unit)? = null, search: WebSearch? = null,
    storage: Boolean = true, camera: Boolean = true,
) {
    val ctx = LocalContext.current
    var wv by remember { mutableStateOf<WebView?>(null) }
    var canBack by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val base = remember(ctx) { BaseChrome(ctx) { full = it } }
    val active = remember { arrayOfNulls<BaseChrome>(1) }
    BackHandler(enabled = full) { active[0]?.hideCustom() }
    BackHandler(enabled = canBack && !full) { wv?.goBack() }
    val dark = isDarkTheme()
    // file upload buttons (<input type=file>) and camera/microphone for web pages
    var chooser by remember { mutableStateOf<android.webkit.ValueCallback<Array<Uri>>?>(null) }
    val chooserLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        chooser?.onReceiveValue(android.webkit.WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        chooser = null
    }
    var permReq by remember { mutableStateOf<android.webkit.PermissionRequest?>(null) }
    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { res ->
        permReq?.let { if (res.isNotEmpty() && res.values.all { g -> g }) it.grant(it.resources) else it.deny() }
        permReq = null
    }
    AndroidView(
        modifier = modifier,
        factory = { c ->
            WebView(c).apply {
                settings.javaScriptEnabled = js
                settings.domStorageEnabled = js && storage
                @Suppress("DEPRECATION") run { settings.databaseEnabled = js && storage }
                settings.allowFileAccess = true
                @Suppress("DEPRECATION") run {
                    settings.allowFileAccessFromFileURLs = storage && js
                    settings.allowUniversalAccessFromFileURLs = storage && js
                }
                settings.blockNetworkLoads = !network
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.setSupportMultipleWindows(true)
                settings.javaScriptCanOpenWindowsAutomatically = js
                settings.setSupportZoom(true)
                settings.allowContentAccess = true
                settings.setGeolocationEnabled(network)
                // many sites serve a reduced page to WebViews ("; wv") – act like the normal browser
                settings.userAgentString = settings.userAgentString.replace("; wv", "")
                runCatching { android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, network && storage) }
                // a scroll bar that stays visible on dark and light pages
                scrollBarThumb(dark)
                setDownloadListener { dl, ua, cd, mime, _ ->
                    if (dl.startsWith("http")) runCatching {
                        val req = android.app.DownloadManager.Request(Uri.parse(dl))
                            .setMimeType(mime).addRequestHeader("User-Agent", ua)
                            .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, android.webkit.URLUtil.guessFileName(dl, cd, mime))
                        (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as android.app.DownloadManager).enqueue(req)
                        toast(ctx, "Download gestartet")
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { canBack = view.canGoBack() }
                    override fun onPageFinished(view: WebView, url: String?) { onFinished?.invoke(view) }
                    override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                        val u = req.url
                        return when (u.scheme) {
                            "file", "data", "about", "blob", "javascript" -> false
                            "http", "https" -> if (network) false else { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; true }
                            else -> { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; true }
                        }
                    }
                }
                webChromeClient = base
                if (network) {
                    settings.mediaPlaybackRequiresUserGesture = false
                    webChromeClient = object : BaseChrome(ctx, { full = it }) {
                        override fun onShowFileChooser(view: WebView, cb: android.webkit.ValueCallback<Array<Uri>>,
                                                       params: FileChooserParams): Boolean {
                            if (!storage) { cb.onReceiveValue(null); return true }
                            chooser?.onReceiveValue(null)
                            chooser = cb
                            return try { chooserLauncher.launch(params.createIntent()); true }
                            catch (_: Exception) { chooser = null; cb.onReceiveValue(null); false }
                        }
                        override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                            if (!camera) { request.deny(); return }
                            val need = request.resources.mapNotNull {
                                when (it) {
                                    android.webkit.PermissionRequest.RESOURCE_VIDEO_CAPTURE -> android.Manifest.permission.CAMERA
                                    android.webkit.PermissionRequest.RESOURCE_AUDIO_CAPTURE -> android.Manifest.permission.RECORD_AUDIO
                                    else -> null
                                }
                            }
                            val missing = need.filter { androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
                            if (missing.isEmpty()) request.grant(request.resources)
                            else { permReq = request; permLauncher.launch(missing.toTypedArray()) }
                        }
                        override fun onJsAlert(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                            android.app.AlertDialog.Builder(ctx).setMessage(message).setCancelable(false)
                                .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }.show()
                            return true
                        }
                        override fun onJsConfirm(view: WebView, url: String?, message: String?, result: android.webkit.JsResult): Boolean {
                            android.app.AlertDialog.Builder(ctx).setMessage(message).setCancelable(false)
                                .setPositiveButton(android.R.string.ok) { _, _ -> result.confirm() }
                                .setNegativeButton(android.R.string.cancel) { _, _ -> result.cancel() }.show()
                            return true
                        }
                    }
                }
                active[0] = webChromeClient as? BaseChrome
                tag = url
                loadUrl(url)
                wv = this
                search?.attach(this)
            }
        },
        update = { it.scrollBarThumb(dark); if (it.tag != url) { it.tag = url; it.loadUrl(url) } },
        onRelease = { runCatching { android.webkit.CookieManager.getInstance().flush() }; it.destroy() },
    )
}

/** The WebView's own scroll bar is black by default – invisible on dark pages. */
private fun WebView.scrollBarThumb(dark: Boolean) {
    if (android.os.Build.VERSION.SDK_INT < 29) return
    val d = android.graphics.drawable.GradientDrawable().apply {
        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
        cornerRadius = 100f
        setColor(if (dark) 0xCCFFFFFF.toInt() else 0xCC444444.toInt())
        setSize((3 * resources.displayMetrics.density).toInt().coerceAtLeast(3), (48 * resources.displayMetrics.density).toInt())
    }
    verticalScrollbarThumbDrawable = d
    horizontalScrollbarThumbDrawable = d
}

private fun fileUrl(f: File) = Uri.fromFile(f).toString()

// ───────── Office documents / e-books (as HTML) ─────────

@Composable
fun DocViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val dark = isDarkTheme()
    val page by produceState<Result<File>?>(null, file, dark) {
        value = withContext(Dispatchers.IO) { runCatching { renderDocument(ctx, file, dark) } }
    }
    val ws = remember { WebSearch() }
    GlassScaffold(
        blurBehind = false,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(file.name, { state.pop() }) { WebSearchAction(ws); ViewerMenu(state, file) }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val r = page
            when {
                r == null -> AppCircularProgress(Modifier.align(Alignment.Center))
                r.isFailure -> Text("Dokument konnte nicht angezeigt werden:\n${r.exceptionOrNull()?.message}",
                    Modifier.align(Alignment.Center).padding(24.dp))
                else -> WebPage(fileUrl(r.getOrThrow()), js = false, network = false, modifier = Modifier.fillMaxSize(), search = ws)
            }
            WebSearchOverlay(ws)
        }
    }
}

// ───────── HTML files (JavaScript + internet allowed) ─────────

/** Per-file rights of an HTML page: bit 1 = storage, 2 = camera/microphone, 4 = internet. All allowed by default. */
class HtmlPerms(val storage: Boolean, val camera: Boolean, val internet: Boolean)

fun loadHtmlPerms(ctx: android.content.Context, f: File): HtmlPerms {
    val m = ctx.getSharedPreferences("htmlperms", android.content.Context.MODE_PRIVATE).getInt(f.absolutePath, 7)
    return HtmlPerms(m and 1 != 0, m and 2 != 0, m and 4 != 0)
}

fun saveHtmlPerms(ctx: android.content.Context, f: File, p: HtmlPerms) {
    val m = (if (p.storage) 1 else 0) or (if (p.camera) 2 else 0) or (if (p.internet) 4 else 0)
    ctx.getSharedPreferences("htmlperms", android.content.Context.MODE_PRIVATE).edit().putInt(f.absolutePath, m).apply()
}

@Composable
fun WebFileViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val ws = remember { WebSearch() }
    var perms by remember(file) { mutableStateOf(loadHtmlPerms(ctx, file)) }
    var permDialog by remember { mutableStateOf(false) }
    if (permDialog) {
        var st by remember { mutableStateOf(perms.storage) }
        var cam by remember { mutableStateOf(perms.camera) }
        var net by remember { mutableStateOf(perms.internet) }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { permDialog = false },
            title = { Text("Berechtigungen dieser Seite") },
            text = {
                Column {
                    @Composable fun row(t: String, v: Boolean, c: (Boolean) -> Unit) =
                        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t, Modifier.weight(1f)); androidx.compose.material3.Switch(v, c)
                        }
                    row("Speicherzugriff", st) { st = it }
                    row("Kamera & Mikrofon", cam) { cam = it }
                    row("Internetzugriff", net) { net = it }
                    Text("Wird nur für diese Datei gespeichert.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton({
                val np = HtmlPerms(st, cam, net); saveHtmlPerms(ctx, file, np); perms = np; permDialog = false
            }) { Text("Speichern") } },
            dismissButton = { TextButton({ permDialog = false }) { Text("Abbrechen") } },
        )
    }
    GlassScaffold(
        blurBehind = false,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(file.name, { state.pop() }) {
                WebSearchAction(ws)
                ViewerMenu(state, file) { close ->
                    DropdownMenuItem({ Text("Quelltext anzeigen") }, { state.stack.add(Screen.TextView(file)); close() },
                        leadingIcon = { Icon(Icons.Filled.Code, null) })
                    DropdownMenuItem({ Text("Berechtigungen …") }, { permDialog = true; close() })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            androidx.compose.runtime.key(perms.storage, perms.camera, perms.internet) {
                WebPage(fileUrl(file), js = true, network = perms.internet, modifier = Modifier.fillMaxSize(), search = ws,
                    storage = perms.storage, camera = perms.camera)
            }
            WebSearchOverlay(ws)
        }
    }
}

// ───────── EPUB ─────────

private class EpubBook(val title: String, val chapters: List<Pair<String, File>>)

private fun openEpub(ctx: android.content.Context, f: File): EpubBook {
    val dir = File(ctx.cacheDir, "epub/${f.absolutePath.hashCode()}_${f.length()}_${f.lastModified()}")
    val marker = File(dir, ".done")
    if (!marker.exists()) {
        dir.deleteRecursively()
        FileInputStream(f).use { extractZip(it, dir) }
        marker.writeText("1")
    }
    val container = parseXml(File(dir, "META-INF/container.xml").readBytes())
    val opfPath = container.all("rootfile").first().getAttribute("full-path")
    val opf = parseXml(File(dir, opfPath).readBytes())
    val opfDir = opfPath.substringBeforeLast('/', "")
    val manifest = opf.all("item").associate { it.getAttribute("id") to it.getAttribute("href") }
    val title = opf.all("title").firstOrNull()?.textContent?.trim().orEmpty().ifEmpty { f.nameWithoutExtension }
    val chapters = opf.all("itemref").mapIndexedNotNull { i, ref ->
        val href = manifest[ref.getAttribute("idref")] ?: return@mapIndexedNotNull null
        val path = resolvePath(opfDir, Uri.decode(href.substringBefore('#')))
        val file = File(dir, path)
        if (file.isFile) "Abschnitt ${i + 1}" to file else null
    }
    require(chapters.isNotEmpty()) { "Keine Kapitel gefunden" }
    return EpubBook(title, chapters)
}

@Composable
fun EpubViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val dark = isDarkTheme()
    val book by produceState<Result<EpubBook>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { openEpub(ctx, file) } }
    }
    var idx by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val ws = remember { WebSearch() }
    androidx.compose.runtime.LaunchedEffect(idx) { ws.close() }
    GlassScaffold(
        blurBehind = false,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(book?.getOrNull()?.title ?: file.name, { state.pop() }) { WebSearchAction(ws); ViewerMenu(state, file) }
        },
        bottomBar = {
            val b = book?.getOrNull()
            if (b != null) Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                IconButton({ if (idx > 0) idx-- }, enabled = idx > 0) { Icon(Icons.AutoMirrored.Filled.NavigateBefore, "Zurück") }
                Box {
                    TextButton({ menu = true }) { Text("${idx + 1} / ${b.chapters.size}") }
                    AppMenu(menu, { menu = false }) {
                        b.chapters.forEachIndexed { i, (name, _) ->
                            DropdownMenuItem({ Text(name) }, { idx = i; menu = false })
                        }
                    }
                }
                IconButton({ if (idx < b.chapters.lastIndex) idx++ }, enabled = idx < b.chapters.lastIndex) {
                    Icon(Icons.AutoMirrored.Filled.NavigateNext, "Weiter")
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val r = book
            when {
                r == null -> AppCircularProgress(Modifier.align(Alignment.Center))
                r.isFailure -> Text("E-Book konnte nicht geöffnet werden:\n${r.exceptionOrNull()?.message}",
                    Modifier.align(Alignment.Center).padding(24.dp))
                else -> {
                    val chapter = r.getOrThrow().chapters[idx.coerceIn(0, r.getOrThrow().chapters.lastIndex)].second
                    WebPage(fileUrl(chapter), js = dark, network = false, modifier = Modifier.fillMaxSize(), search = ws,
                        onFinished = { w ->
                            if (dark) w.evaluateJavascript(
                                "document.documentElement.style.background='#121212';document.body.style.background='#121212';" +
                                    "document.body.style.color='#e6e6e6';document.querySelectorAll('*').forEach(function(e){e.style.color='#e6e6e6';e.style.backgroundColor='transparent'})", null)
                        })
                }
            }
            WebSearchOverlay(ws)
        }
    }
}

// ───────── E-mail ─────────

@Composable
fun MailViewer(state: AppState, recents: RecentStore, file: File) {
    val ctx = LocalContext.current
    val dark = isDarkTheme()
    val scope = rememberCoroutineScope()
    val ws = remember { WebSearch() }
    val result by produceState<Result<Pair<MailMessage, File>>?>(null, file, dark) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val m = parseMail(file)
                val dir = File(ctx.cacheDir, "render/mail_${file.absolutePath.hashCode()}_${file.length()}_${if (dark) "d" else "l"}").also { it.mkdirs() }
                val index = File(dir, "index.html")
                index.writeText(htmlPage(file.name, mailBodyHtml(m), dark))
                m to index
            }
        }
    }
    GlassScaffold(
        blurBehind = false,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(file.name, { state.pop() }) { WebSearchAction(ws); ViewerMenu(state, file) }
        },
        bottomBar = {
            val m = result?.getOrNull()?.first
            if (m != null && m.attachments.isNotEmpty()) Row(
                Modifier.fillMaxWidth().navigationBarsPadding().horizontalScroll(rememberScrollState()).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (a in m.attachments) AssistChip(
                    onClick = {
                        scope.launch {
                            val out = withContext(Dispatchers.IO) {
                                runCatching {
                                    val d = File(ctx.cacheDir, "mailatt/${file.absolutePath.hashCode()}_${file.length()}").also { it.mkdirs() }
                                    File(d, a.name.ifEmpty { "anhang" }).also { it.writeBytes(a.data) }
                                }.getOrNull()
                            }
                            if (out == null) toast(ctx, "Anhang konnte nicht geöffnet werden")
                            else openFile(ctx, state, recents, out, listOf(out), addRecent = false)
                        }
                    },
                    label = { Text(a.name, maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.AttachFile, null) },
                )
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val r = result
            when {
                r == null -> AppCircularProgress(Modifier.align(Alignment.Center))
                r.isFailure -> Text("Nachricht konnte nicht gelesen werden:\n${r.exceptionOrNull()?.message}",
                    Modifier.align(Alignment.Center).padding(24.dp))
                else -> WebPage(fileUrl(r.getOrThrow().second), js = false, network = false, modifier = Modifier.fillMaxSize(), search = ws)
            }
            WebSearchOverlay(ws)
        }
    }
}
