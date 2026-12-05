package com.teest.filebrowser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

const val UPDATE_REPO = "Teest0815/FileBrowser"

class UpdateInfo(val version: Int, val tag: String, val notes: String, val apkUrl: String, val size: Long)

/** Looks for a newer GitHub release, downloads its APK and hands it to the system installer. */
class Updater(private val ctx: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var available by mutableStateOf<UpdateInfo?>(null); private set
    var checking by mutableStateOf(false); private set
    var progress by mutableStateOf<Float?>(null); private set // 0..1 while downloading
    var message by mutableStateOf<String?>(null)
    var dialogOpen by mutableStateOf(false)

    val currentVersion: Int get() = runCatching {
        @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(0)

    /** [silent]: only speak up when there is something to install. */
    fun check(silent: Boolean) {
        if (checking || progress != null) return
        scope.launch {
            checking = true; if (!silent) message = null
            val info = runCatching { withContext(Dispatchers.IO) { fetchLatest() } }
            checking = false
            val v = info.getOrNull()
            when {
                info.isFailure -> if (!silent) message = "Update-Suche fehlgeschlagen (keine Verbindung oder Repository nicht öffentlich)."
                v != null && v.version > currentVersion -> { available = v; dialogOpen = true }
                else -> if (!silent) message = "Du hast die neueste Version."
            }
        }
    }

    private fun fetchLatest(): UpdateInfo? {
        val c = URL("https://api.github.com/repos/$UPDATE_REPO/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.connectTimeout = 8000; c.readTimeout = 10000
        if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val tag = j.getString("tag_name")
        val ver = tag.substringAfterLast('.').toIntOrNull() ?: return null
        val assets = j.getJSONArray("assets")
        var pick: org.json.JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            val n = a.getString("name")
            if (n == UPDATE_APK_NAME) { pick = a; break }
            if (pick == null && n.endsWith(".apk") && !n.contains("Extras")) pick = a
        }
        val a = pick ?: return null
        return UpdateInfo(ver, tag, j.optString("body"), a.getString("browser_download_url"), a.optLong("size"))
    }

    fun install() {
        val info = available ?: return
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            message = "Bitte erlaube dieser App, Apps zu installieren, und tippe dann erneut auf Installieren."
            runCatching {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return
        }
        scope.launch {
            progress = 0f
            val apk = runCatching { withContext(Dispatchers.IO) { download(info) } }
            progress = null
            val f = apk.getOrNull()
            if (f == null) { message = "Download fehlgeschlagen."; return@launch }
            dialogOpen = false
            val i = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(ctx, f), "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(i) }
        }
    }

    private suspend fun download(info: UpdateInfo): File {
        val dir = File(ctx.cacheDir, "update").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "FileBrowser-${info.tag}.apk")
        val c = URL(info.apkUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000
        val total = (if (c.contentLengthLong > 0) c.contentLengthLong else info.size).coerceAtLeast(1)
        c.inputStream.use { inp ->
            out.outputStream().use { o ->
                val buf = ByteArray(65536); var done = 0L
                while (true) {
                    val r = inp.read(buf); if (r < 0) break
                    o.write(buf, 0, r); done += r
                    val p = (done.toFloat() / total).coerceIn(0f, 1f)
                    withContext(Dispatchers.Main) { progress = p }
                }
            }
        }
        return out
    }
}

@Composable
fun UpdateDialog(u: Updater) {
    val info = u.available ?: return
    if (!u.dialogOpen) return
    AlertDialog(
        onDismissRequest = { if (u.progress == null) u.dialogOpen = false },
        title = { Text("Update verfügbar: ${info.tag}") },
        text = {
            Column {
                Text(info.notes.take(600).ifBlank { "Eine neue Version von Files ist verfügbar." })
                u.progress?.let { LinearProgressIndicator(progress = { it }, modifier = androidx.compose.ui.Modifier.fillMaxWidth()) }
                u.message?.let { Text(it) }
            }
        },
        confirmButton = { TextButton({ u.install() }, enabled = u.progress == null) { Text(if (u.progress == null) "Installieren" else "Lädt …") } },
        dismissButton = { TextButton({ u.dialogOpen = false }, enabled = u.progress == null) { Text("Später") } },
    )
}

