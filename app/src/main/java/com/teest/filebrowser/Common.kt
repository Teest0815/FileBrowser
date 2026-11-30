package com.teest.filebrowser

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import java.io.File

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        actions = { actions() },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
fun FileIcon(f: File, size: Int = 44) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(f.colorFor().copy(alpha = 0.15f)),
        contentAlignment = Alignment.Center,
    ) {
        if (f.isFile && f.ext in IMAGE_EXT) {
            AsyncImage(f, null, Modifier.size(size.dp), contentScale = ContentScale.Crop)
        } else if (f.isDirectory) {
            Icon(Icons.Filled.Folder, null, tint = androidx.compose.ui.graphics.Color(0xFFFFB300), modifier = Modifier.size((size * 0.6).dp))
        } else {
            Icon(f.iconFor(), null, tint = f.colorFor(), modifier = Modifier.size((size * 0.55).dp))
        }
    }
}

/** A file row with long-press actions: share, rename, delete, copy to Downloads, convert, details. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(f: File, state: AppState, onClick: () -> Unit, subtitleOverride: String? = null) {
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }

    Box {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = { menu = true })
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            FileIcon(f)
            Column(Modifier.weight(1f)) {
                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                val sub = subtitleOverride ?: if (f.isDirectory)
                    "${f.listFiles()?.size ?: 0} Elemente · ${formatDate(f.lastModified())}"
                else "${formatSize(f.length())} · ${formatDate(f.lastModified())}"
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(menu, { menu = false }) {
            if (f.isFile) {
                DropdownMenuItem({ Text("Öffnen mit …") }, { menu = false; openExternally(ctx, f) })
                DropdownMenuItem({ Text("Teilen") }, { menu = false; shareFile(ctx, f) })
                DropdownMenuItem({ Text("Konvertieren …") }, {
                    menu = false
                    state.convertPreset = android.net.Uri.fromFile(f)
                    state.stack.clear(); state.tab = 2
                })
            }
            DropdownMenuItem({ Text("Kopie in Download-Ordner") }, {
                menu = false
                val r = runCatching { copyRecursively(f, File(storageRoot, "Download").also { it.mkdirs() }) }
                toast(ctx, if (r.isSuccess) "Kopiert" else "Kopieren fehlgeschlagen")
                state.refresh()
            })
            DropdownMenuItem({ Text("Umbenennen") }, { menu = false; rename = true })
            DropdownMenuItem({ Text("Löschen") }, { menu = false; delete = true })
            DropdownMenuItem({ Text("Details") }, { menu = false; details = true })
        }
    }

    if (rename) {
        var name by remember { mutableStateOf(f.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text("Umbenennen") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    rename = false
                    val ok = name.isNotBlank() && !name.contains('/') && f.renameTo(File(f.parentFile, name))
                    toast(ctx, if (ok) "Umbenannt" else "Umbenennen fehlgeschlagen")
                    state.refresh()
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ rename = false }) { Text("Abbrechen") } },
        )
    }
    if (delete) {
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text("Löschen?") },
            text = { Text("„${f.name}“ wird endgültig gelöscht.") },
            confirmButton = {
                TextButton({
                    delete = false
                    val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
                    toast(ctx, if (ok) "Gelöscht" else "Löschen fehlgeschlagen")
                    state.refresh()
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton({ delete = false }) { Text("Abbrechen") } },
        )
    }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(f.name) },
            text = {
                Text(
                    "Pfad: ${f.parent}\n" +
                        (if (f.isFile) "Größe: ${formatSize(f.length())}\nTyp: ${mimeOf(f)}\n" else "") +
                        "Geändert: ${formatDate(f.lastModified())}"
                )
            },
            confirmButton = { TextButton({ details = false }) { Text("OK") } },
        )
    }
}
