package com.teest.filebrowser.backup

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitScreen
import com.teest.filebrowser.pluginapi.PathCallback
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtSize(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1048576L -> "%.0f KB".format(b / 1024f)
    b < 1073741824L -> "%.1f MB".format(b / 1048576f)
    else -> "%.2f GB".format(b / 1073741824f)
}

private fun fmtDate(ms: Long): String = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(ms))
private fun two(n: Int) = "%02d".format(n)

private fun when_(t: Task): String {
    val extra = buildList {
        if (t.trigger == 0 && t.wifiOnly) add("nur im WLAN")
        if (t.charging) add("nur beim Laden")
    }.joinToString(", ").let { if (it.isEmpty()) "" else " ($it)" }
    return if (t.trigger == 0) "Täglich um ${two(t.hour)}:${two(t.minute)}$extra"
    else "Bei WLAN, höchstens alle ${t.intervalHours} h$extra"
}

@Composable
fun BackupApp() {
    LaunchedEffect(Unit) { Kit.host.requestNotificationPermission() }
    KitScreen("Auto-Backup", actions = {
        IconButton({
            Backup.draftIsNew = true
            Backup.draft = Task(Backup.newId()).apply {
                name = "Backup ${Backup.tasks.size + 1}"
                target = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path + "/Backups"
            }
        }) { Icon(Icons.Filled.Add, "Neue Sicherung") }
    }) {
        if (Backup.tasks.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(Icons.Filled.Backup, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Noch keine Sicherung", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleMedium)
                Text("Wähle einen Ordner. Er wird automatisch als ZIP gesichert, täglich zu einer Uhrzeit oder sobald du im WLAN bist, wahlweise mit Passwort.",
                    Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Button({
                    Backup.draftIsNew = true
                    Backup.draft = Task(Backup.newId()).apply {
                        name = "Backup 1"
                        target = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).path + "/Backups"
                    }
                }, Modifier.padding(top = 16.dp)) { Text("Sicherung anlegen") }
                Text("Hinweis: Das Format RAR kann nicht erzeugt werden, es ist geschützt. Es wird ZIP mit AES-256 benutzt.",
                    Modifier.padding(top = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(Backup.tasks.toList(), key = { it.id }) { t -> TaskCard(t) }
                item {
                    Text("Hintergrund-Sicherungen laufen, wenn Android es zulässt (Energiesparen kann sie verschieben). Das ZIP-Format ist mit AES-256 verschlüsselt, " +
                        "das Passwort wird nur auf diesem Gerät in der App gespeichert. RAR kann nicht erstellt werden.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }
    Backup.draft?.let { EditDialog(it) }
}

@Composable
private fun TaskCard(t: Task) {
    val running = Backup.progress[t.id]
    var confirmDelete by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (t.password.isNotEmpty()) Icon(Icons.Filled.Lock, "Passwort", Modifier.padding(start = 6.dp).size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(when_(t), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                }
                Switch(t.enabled, { t.enabled = it; Backup.update(t) })
            }
            Text("${t.source}\n→ ${t.target}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (running != null) {
                LinearProgressIndicator(progress = { running }, Modifier.fillMaxWidth().padding(top = 12.dp))
                Text("Wird gesichert … ${(running * 100).toInt()} %", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
            } else if (t.lastRun > 0) {
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Top) {
                    Icon(if (t.lastOk) Icons.Filled.CheckCircle else Icons.Filled.Error, null, Modifier.size(18.dp),
                        tint = if (t.lastOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Text("${fmtDate(t.lastRun)} · ${t.lastMsg}" + if (t.lastOk && t.lastSize > 0) " · ${fmtSize(t.lastSize)}" else "",
                        Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text("Noch nicht gesichert", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (t.enabled && running == null) Text("Nächster Lauf frühestens: ${fmtDate(Backup.nextRun(t))}", Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (running != null) OutlinedButton({ Backup.cancel(t.id) }) { Text("Abbrechen") }
                else Button({ Thread { Backup.run(t, manual = true); Backup.schedule(t, true) }.start() }) { Text("Jetzt sichern") }
                Spacer(Modifier.weight(1f))
                IconButton({ Backup.draftIsNew = false; Backup.draft = Task(t.id).also { it.copyConfig(t) } }) { Icon(Icons.Filled.Edit, "Bearbeiten") }
                IconButton({ confirmDelete = true }) { Icon(Icons.Filled.Delete, "Löschen") }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Sicherung löschen?") },
        text = { Text("„${t.name}“ wird entfernt. Bereits erstellte ZIP-Dateien bleiben im Zielordner.") },
        confirmButton = { TextButton({ confirmDelete = false; Backup.remove(t) }) { Text("Löschen") } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Abbrechen") } },
    )
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, step: Int = 1, onChange: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ onChange(if (value - step < range.first) range.last else value - step) }) { Icon(Icons.Filled.Remove, "weniger") }
            Text(two(value), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.width(40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconButton({ onChange(if (value + step > range.last) range.first else value + step) }) { Icon(Icons.Filled.Add, "mehr") }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun SwitchLine(text: String, hint: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(text)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

@Composable
private fun FolderField(label: String, value: String, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onPick() }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.FolderOpen, null, tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value.ifEmpty { "Ordner wählen …" }, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (value.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        }
    }
}

@Composable
private fun EditDialog(d: Task) {
    var showPw by remember { mutableStateOf(false) }
    val chipRow = Modifier.fillMaxWidth()
    fun pick(initial: String, set: (String) -> Unit) {
        Kit.host.pickFolder(initial.ifEmpty { null }, object : PathCallback { override fun onPath(path: String) { set(path) } })
    }
    val ok = d.name.isNotBlank() && d.source.isNotEmpty() && d.target.isNotEmpty() && d.source != d.target
    AlertDialog(
        onDismissRequest = { Backup.draft = null },
        title = { Text(if (Backup.draftIsNew) "Neue Sicherung" else "Sicherung bearbeiten") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(d.name, { d.name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                Section("Ordner")
                FolderField("Diesen Ordner sichern", d.source) { pick(d.source) { d.source = it } }
                FolderField("Zielordner für die ZIP-Dateien", d.target) { pick(d.target) { d.target = it } }

                Section("Wann")
                Row(chipRow, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(d.trigger == 0, { d.trigger = 0 }, { Text("Zu einer Uhrzeit") })
                    FilterChip(d.trigger == 1, { d.trigger = 1 }, { Text("Bei WLAN") })
                }
                if (d.trigger == 0) {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Stepper("Stunde", d.hour, 0..23) { d.hour = it }
                        Text(":", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 18.dp))
                        Stepper("Minute", d.minute, 0..55, 5) { d.minute = it }
                    }
                    SwitchLine("Nur im WLAN", "Ohne WLAN wartet die Sicherung, bis eines da ist", d.wifiOnly) { d.wifiOnly = it }
                } else {
                    Text("Sobald du mit einem WLAN verbunden bist, höchstens einmal in diesem Abstand:", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
                    Row(chipRow.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(6, 12, 24, 48, 168).forEach { h ->
                            FilterChip(d.intervalHours == h, { d.intervalHours = h }, { Text(if (h == 168) "7 T" else if (h >= 24) "${h / 24} T" else "$h h") })
                        }
                    }
                }
                SwitchLine("Nur beim Laden", null, d.charging) { d.charging = it }

                Section("Archiv")
                OutlinedTextField(d.password, { d.password = it }, Modifier.fillMaxWidth(), label = { Text("Passwort (leer = keins)") }, singleLine = true,
                    visualTransformation = if (showPw) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = { IconButton({ showPw = !showPw }) { Icon(if (showPw) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Anzeigen") } })
                if (d.password.isNotEmpty()) Text("Mit Passwort wird das ZIP AES-256-verschlüsselt. Merke es dir gut: ohne Passwort lässt sich das Archiv nicht öffnen.",
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Kompression", Modifier.padding(top = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
                Row(chipRow, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Keine", "Normal", "Stark").forEachIndexed { i, l -> FilterChip(d.level == i, { d.level = i }, { Text(l) }) }
                }
                Text("Letzte Sicherungen behalten", Modifier.padding(top = 10.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
                Row(chipRow, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 3, 5, 10, 0).forEach { n -> FilterChip(d.keep == n, { d.keep = n }, { Text(if (n == 0) "Alle" else "$n") }) }
                }
                SwitchLine("Nur bei Änderungen", "Überspringen, wenn sich im Ordner nichts geändert hat", d.skipUnchanged) { d.skipUnchanged = it }
            }
        },
        confirmButton = {
            TextButton({
                if (Backup.draftIsNew) Backup.add(Task(d.id).also { it.copyConfig(d) })
                else Backup.tasks.firstOrNull { it.id == d.id }?.let { it.copyConfig(d); Backup.update(it) }
                Backup.draft = null
            }, enabled = ok) { Text("Speichern") }
        },
        dismissButton = { TextButton({ Backup.draft = null }) { Text("Abbrechen") } },
    )
}
