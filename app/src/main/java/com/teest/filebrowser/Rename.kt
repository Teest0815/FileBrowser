package com.teest.filebrowser

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class RenameOpts(
    val mode: Int, val pattern: String, val start: Int, val digits: Int, val find: String, val replace: String,
    val caseMode: Int, val keepExt: Boolean,
)

/** The new name of file number [i] (0-based) – shared by the preview and the real rename. */
private fun newName(f: File, i: Int, o: RenameOpts): String {
    val ext = if (f.isFile && f.extension.isNotEmpty()) "." + f.extension else ""
    val base = if (o.keepExt && ext.isNotEmpty()) f.name.removeSuffix(ext) else f.name
    var out = when (o.mode) {
        0 -> o.pattern
            .replace("{n}", (o.start + i).toString().padStart(o.digits, '0'))
            .replace("{name}", base)
            .replace("{datum}", SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(f.lastModified())))
        1 -> if (o.find.isEmpty()) base else base.replace(o.find, o.replace, ignoreCase = true)
        else -> base
    }
    out = when (o.caseMode) {
        1 -> out.lowercase()
        2 -> out.uppercase()
        3 -> out.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }
        else -> out
    }
    return safeFileName(out) + if (o.keepExt) ext else ""
}

/** Renames many files at once: pattern with counter, search & replace, upper/lower case. */
@Composable
fun BulkRenameDialog(state: AppState, files: List<File>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val list = remember(files) { files.sortedBy { it.name.lowercase() } }
    var mode by remember { mutableIntStateOf(0) }
    var pattern by remember { mutableStateOf("{name}_{n}") }
    var start by remember { mutableStateOf("1") }
    var digits by remember { mutableStateOf("3") }
    var find by remember { mutableStateOf("") }
    var repl by remember { mutableStateOf("") }
    var caseMode by remember { mutableIntStateOf(0) }
    var keepExt by remember { mutableStateOf(true) }

    val opts = RenameOpts(mode, pattern, start.toIntOrNull() ?: 1, (digits.toIntOrNull() ?: 1).coerceIn(1, 8), find, repl, caseMode, keepExt)
    val names = list.mapIndexed { i, f -> newName(f, i, opts) }
    val clash = names.groupBy { it.lowercase() }.any { it.value.size > 1 } ||
        list.indices.any { i -> val t = File(list[i].parentFile, names[i]); t.exists() && list.none { it.absolutePath == t.absolutePath } }
    val changes = list.indices.count { names[it] != list[it].name }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${list.size} Dateien umbenennen") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(mode == 0, { mode = 0 }, { Text("Muster") })
                    FilterChip(mode == 1, { mode = 1 }, { Text("Suchen & Ersetzen") })
                    FilterChip(mode == 2, { mode = 2 }, { Text("Nur Groß/Klein") })
                }
                if (mode == 0) {
                    OutlinedTextField(pattern, { pattern = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Muster") },
                        supportingText = { Text("{n} Zähler · {name} alter Name · {datum} Änderungsdatum") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(start, { start = it.filter(Char::isDigit).take(6) }, Modifier.weight(1f), singleLine = true,
                            label = { Text("Start bei") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number))
                        OutlinedTextField(digits, { digits = it.filter(Char::isDigit).take(1) }, Modifier.weight(1f), singleLine = true,
                            label = { Text("Stellen") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number))
                    }
                }
                if (mode == 1) {
                    OutlinedTextField(find, { find = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Suchen") })
                    OutlinedTextField(repl, { repl = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Ersetzen durch") })
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(caseMode == 0, { caseMode = 0 }, { Text("Unverändert") })
                    FilterChip(caseMode == 1, { caseMode = if (caseMode == 1) 0 else 1 }, { Text("klein") })
                    FilterChip(caseMode == 2, { caseMode = if (caseMode == 2) 0 else 2 }, { Text("GROSS") })
                    FilterChip(caseMode == 3, { caseMode = if (caseMode == 3) 0 else 3 }, { Text("Wörter Groß") })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(keepExt, { keepExt = it }); Text("Dateiendung behalten", Modifier.padding(start = 10.dp))
                }
                Text("Vorschau", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                list.take(5).forEachIndexed { i, f ->
                    Column {
                        Text(f.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("→ " + names[i], maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (list.size > 5) Text("… und ${list.size - 5} weitere", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (clash) Text("Mehrere Dateien hätten denselben Namen, oder der Name ist schon vergeben. Ändere das Muster (z. B. {n} einbauen).", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton({
                // two steps (temporary names first), so names can swap without clashing
                val tmp = list.mapIndexed { i, f -> File(f.parentFile, ".rn_${System.nanoTime()}_$i").also { f.renameTo(it) } }
                var ok = 0
                tmp.forEachIndexed { i, t ->
                    val target = File(list[i].parentFile, names[i])
                    if (t.exists() && t.renameTo(target)) ok++ else if (t.exists()) t.renameTo(list[i])
                }
                toast(ctx, "$ok von ${list.size} umbenannt")
                state.selected.clear(); state.refresh(); onClose()
            }, enabled = !clash && changes > 0) { Text("Umbenennen") }
        },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
private fun SingleRename(state: AppState, f: File, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(f.name) }
    AlertDialog(
        onDismissRequest = onClose, title = { Text("Umbenennen") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = {
            TextButton({
                val ok = name.isNotBlank() && !name.contains('/') && f.renameTo(File(f.parentFile, name))
                toast(ctx, if (ok) "Umbenannt" else "Umbenennen fehlgeschlagen")
                state.selected.clear(); state.refresh(); onClose()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}
