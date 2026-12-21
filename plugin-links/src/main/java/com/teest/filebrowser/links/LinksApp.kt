package com.teest.filebrowser.links

import android.app.Activity
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitBackHandler
import com.teest.filebrowser.kit.KitScreen
import com.teest.filebrowser.kit.bottomInset
import com.teest.filebrowser.kit.topInset

@Composable
fun LinksApp() {
    val cur = Links.current
    if (cur != null) key(Links.session) { BrowserScreen(cur) } else ListScreen()
}

/** The host's activity (a WebView needs a real activity context, not the plugin's wrapper). */
@Composable
private fun hostContext(): Context {
    var c: Context = LocalContext.current
    while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
    return Kit.app
}

// ───────────────────────────── list of links ─────────────────────────────

@Composable
private fun ListScreen() {
    val ctx = hostContext()
    val list = remember(Links.rev) { LinkStore.load() }
    var input by remember { mutableStateOf("") }
    var add by remember { mutableStateOf(false) }
    var edit by remember { mutableStateOf<Link?>(null) }
    var shortcutFor by remember { mutableStateOf<Link?>(null) }
    var delete by remember { mutableStateOf<Link?>(null) }
    KitScreen("Links & Browser") {
        Box(Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    OutlinedTextField(
                        input, { input = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Adresse oder Suche") },
                        leadingIcon = { Icon(Icons.Filled.Language, null) },
                        trailingIcon = { if (input.isNotBlank()) IconButton({ Links.open(input) }) { Icon(Icons.Filled.OpenInBrowser, "Öffnen") } },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { if (input.isNotBlank()) Links.open(input) }),
                        shape = RoundedCornerShape(28.dp),
                    )
                    if (list.isEmpty()) Text(
                        "Speichere Links, öffne sie im Browser und lege sie als Verknüpfung auf den Startbildschirm. Eine Verknüpfung öffnet die Seite direkt hier.",
                        Modifier.padding(top = 28.dp).fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                    )
                }
                items(list, key = { it.id }) { l ->
                    var menu by remember { mutableStateOf(false) }
                    Surface(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { Links.open(l.url) },
                        color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp)) {
                        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LinkBadge(l, 40)
                            Column(Modifier.weight(1f)) {
                                Text(l.title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(l.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box {
                                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Verknüpfung auf Startseite") }, { menu = false; shortcutFor = l }, leadingIcon = { Icon(Icons.Filled.Home, null) })
                                    DropdownMenuItem({ Text("Bearbeiten") }, { menu = false; edit = l }, leadingIcon = { Icon(Icons.Filled.Edit, null) })
                                    DropdownMenuItem({ Text("Teilen") }, { menu = false; share(ctx, l.url) }, leadingIcon = { Icon(Icons.Filled.Share, null) })
                                    DropdownMenuItem({ Text("Löschen") }, { menu = false; delete = l }, leadingIcon = { Icon(Icons.Filled.Delete, null) })
                                }
                            }
                        }
                    }
                }
            }
            ExtendedFloatingActionButton(
                text = { Text("Link") }, icon = { Icon(Icons.Filled.Add, null) }, onClick = { add = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
        }
    }
    if (add) LinkDialog("Link hinzufügen", null, { t, u -> LinkStore.add(t, normalize(u), null); add = false }, { add = false })
    edit?.let { l -> LinkDialog("Link bearbeiten", l, { t, u -> LinkStore.update(l.id, t, normalize(u)); edit = null }, { edit = null }) }
    shortcutFor?.let { l -> ShortcutDialog(l.title, l.url, LinkStore.loadIcon(l.id)) { shortcutFor = null } }
    delete?.let { l ->
        AlertDialog({ delete = null }, title = { Text("Link löschen?") }, text = { Text(l.title) },
            confirmButton = { TextButton({ LinkStore.remove(l.id); delete = null }) { Text("Löschen") } },
            dismissButton = { TextButton({ delete = null }) { Text("Abbrechen") } })
    }
}

@Composable
private fun LinkBadge(l: Link, dp: Int) {
    val bmp = remember(l.id, Links.rev) { LinkStore.loadIcon(l.id) }
    Box(Modifier.size(dp.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFF1B1B1B)), contentAlignment = Alignment.Center) {
        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.size((dp * 0.6f).dp))
        else Text(host(l.url).take(1).uppercase(), color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun LinkDialog(title: String, link: Link?, onSave: (String, String) -> Unit, onCancel: () -> Unit) {
    var t by remember { mutableStateOf(link?.title ?: "") }
    var u by remember { mutableStateOf(link?.url ?: "") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onCancel, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(u, { u = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true, label = { Text("Adresse") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next))
                OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name (optional)") })
            }
        },
        confirmButton = { TextButton({ onSave(t, u) }, enabled = u.isNotBlank()) { Text("Speichern") } },
        dismissButton = { TextButton(onCancel) { Text("Abbrechen") } },
    )
}

/** Pins a home-screen shortcut that opens [url] in this browser. */
@Composable
private fun ShortcutDialog(title0: String, url: String, favicon: Bitmap?, onDone: () -> Unit) {
    val ctx = hostContext()
    var title by remember { mutableStateOf(title0) }
    var nothing by remember { mutableStateOf(true) }
    val preview = remember(title, nothing) { linkIcon(title, url, favicon, nothing || favicon == null, 192, false) }
    AlertDialog(
        onDismissRequest = onDone, title = { Text("Verknüpfung auf Startseite") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(preview.asImageBitmap(), null, Modifier.size(64.dp).clip(CircleShape))
                    OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Titel") })
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Switch(nothing || favicon == null, { nothing = it }, enabled = favicon != null)
                    Text(if (favicon == null) "Nothing-Stil (kein Favicon vorhanden)" else "Nothing-Stil (Buchstabe statt Favicon)",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton({
                val styled = nothing || favicon == null
                val req = Bundle().apply { putString("url", url) }
                val ok = Kit.host.createShortcut(title.ifBlank { host(url) }, linkIcon(title, url, favicon, styled, 432, true), req, true)
                if (!ok) Kit.host.toast("Dein Launcher unterstützt keine Verknüpfungen")
                onDone()
            }) { Text("Hinzufügen") }
        },
        dismissButton = { TextButton(onDone) { Text("Abbrechen") } },
    )
}

// ───────────────────────────── browser ─────────────────────────────

private const val DESKTOP_UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

@Composable
private fun BrowserScreen(start: String) {
    val ctx = hostContext()
    var web by remember { mutableStateOf<WebView?>(null) }
    var url by remember { mutableStateOf(start) }
    var title by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var favicon by remember { mutableStateOf<Bitmap?>(null) }
    var desktop by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var shortcut by remember { mutableStateOf(false) }
    val saved = remember(Links.rev, url) { LinkStore.find(url) }
    val focus = remember { FocusRequester() }
    var mobileUa by remember { mutableStateOf("") }

    KitBackHandler {
        val w = web
        if (editing) editing = false
        else if (w != null && w.canGoBack()) w.goBack()
        else Links.close()
    }
    DisposableEffect(Unit) { onDispose { web?.apply { stopLoading(); destroy() } } }
    // a saved link keeps the favicon of the page
    LaunchedEffect(favicon, saved?.id) { val f = favicon; val s = saved; if (f != null && s != null && !LinkStore.icon(s.id).exists()) LinkStore.saveIcon(s.id, f) }

    Column(Modifier.fillMaxSize().padding(top = topInset(), bottom = bottomInset())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Links.close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück zur Liste") }
            Surface(Modifier.weight(1f).height(44.dp), shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) {
                    if (editing) {
                        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                        BasicTextField(input, { input = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { editing = false; if (input.isNotBlank()) web?.loadUrl(normalize(input)) }))
                    } else {
                        Column(Modifier.fillMaxWidth().clickable { input = url; editing = true }) {
                            Text(title.ifBlank { host(url) }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (title.isNotBlank()) Text(host(url), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            IconButton({ if (progress in 1..99) web?.stopLoading() else web?.reload() }) {
                Icon(if (progress in 1..99) Icons.Filled.Close else Icons.Filled.Refresh, "Neu laden")
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Mehr") }
                DropdownMenu(menu, { menu = false }) {
                    if (saved == null) DropdownMenuItem({ Text("Zur Liste hinzufügen") }, {
                        menu = false; LinkStore.add(title.ifBlank { host(url) }, url, favicon); Kit.host.toast("Gespeichert")
                    }, leadingIcon = { Icon(Icons.Filled.BookmarkBorder, null) })
                    else DropdownMenuItem({ Text("Aus der Liste entfernen") }, { menu = false; LinkStore.remove(saved.id) }, leadingIcon = { Icon(Icons.Filled.Bookmark, null) })
                    DropdownMenuItem({ Text("Verknüpfung auf Startseite") }, { menu = false; shortcut = true }, leadingIcon = { Icon(Icons.Filled.Home, null) })
                    DropdownMenuItem({ Text(if (desktop) "Mobile Seite" else "Desktop-Seite") }, {
                        menu = false; desktop = !desktop
                        web?.let { it.settings.userAgentString = if (desktop) DESKTOP_UA else mobileUa; it.reload() }
                    }, leadingIcon = { Icon(Icons.Filled.Language, null) })
                    DropdownMenuItem({ Text("Link teilen") }, { menu = false; share(ctx, url) }, leadingIcon = { Icon(Icons.Filled.Share, null) })
                    DropdownMenuItem({ Text("Link kopieren") }, {
                        menu = false
                        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Link", url))
                        Kit.host.toast("Link kopiert")
                    }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) })
                    DropdownMenuItem({ Text("Im Standardbrowser öffnen") }, {
                        menu = false; runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }, leadingIcon = { Icon(Icons.Filled.OpenInBrowser, null) })
                }
            }
        }
        if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, Modifier.fillMaxWidth().height(2.dp))
        else Spacer(Modifier.height(2.dp))
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { c ->
                WebView(c).also { w ->
                    mobileUa = w.settings.userAgentString
                    w.settings.apply {
                        javaScriptEnabled = true; domStorageEnabled = true; builtInZoomControls = true; displayZoomControls = false
                        useWideViewPort = true; loadWithOverviewMode = true; mediaPlaybackRequiresUserGesture = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }
                    CookieManager.getInstance().setAcceptCookie(true)
                    w.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                            val s = r.url.scheme ?: return false
                            if (s == "http" || s == "https" || s == "about" || s == "data" || s == "blob") return false
                            // mailto:, tel:, market:, app links …
                            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                            return true
                        }
                        override fun onPageStarted(v: WebView, u: String, f: Bitmap?) { url = u; favicon = null }
                        override fun onPageFinished(v: WebView, u: String) { url = u; title = v.title.orEmpty() }
                        override fun doUpdateVisitedHistory(v: WebView, u: String, isReload: Boolean) { url = u }
                    }
                    w.webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(v: WebView, p: Int) { progress = p }
                        override fun onReceivedTitle(v: WebView, t: String?) { title = t.orEmpty() }
                        override fun onReceivedIcon(v: WebView, icon: Bitmap?) { favicon = icon }
                    }
                    w.setDownloadListener(DownloadListener { u, ua, cd, mime, _ ->
                        runCatching {
                            val name = URLUtil.guessFileName(u, cd, mime)
                            val r = DownloadManager.Request(Uri.parse(u)).setMimeType(mime).addRequestHeader("User-Agent", ua)
                                .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(u).orEmpty())
                                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                            (c.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(r)
                            Kit.host.toast("Download gestartet: $name")
                        }.onFailure { Kit.host.toast("Download nicht möglich") }
                    })
                    w.loadUrl(start)
                    web = w
                }
            },
        )
    }
    if (shortcut) ShortcutDialog(title.ifBlank { host(url) }, url, favicon ?: saved?.let { LinkStore.loadIcon(it.id) }) { shortcut = false }
}

private fun share(ctx: Context, url: String) {
    runCatching {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), null))
    }
}
