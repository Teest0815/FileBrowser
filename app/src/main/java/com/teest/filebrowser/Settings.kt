package com.teest.filebrowser

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

enum class ThemeMode(val label: String) { System("Wie System"), Light("Hell"), Dark("Dunkel") }

class SettingsStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var themeMode by mutableStateOf(
        ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", "System") } ?: ThemeMode.System
    )
        private set

    fun setTheme(m: ThemeMode) {
        themeMode = m
        prefs.edit().putString("theme", m.name).apply()
    }

    var showHidden: Boolean
        get() = prefs.getBoolean("hidden", false)
        set(v) { prefs.edit().putBoolean("hidden", v).apply() }

    var sort: SortMode
        get() = SortMode.entries.firstOrNull { it.name == prefs.getString("sort", "Name") } ?: SortMode.Name
        set(v) { prefs.edit().putString("sort", v.name).apply() }
}

@Composable
private fun Section(title: String) {
    Text(title, Modifier.padding(start = 20.dp, top = 24.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(label, Modifier.padding(start = 4.dp))
    }
}

@Composable
fun SettingsScreen(state: AppState, recents: RecentStore) {
    val ctx = LocalContext.current
    val settings = state.settings
    val version = remember(ctx) {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Einstellungen", { state.pop() }) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            Section("Darstellung")
            ThemeMode.entries.forEach { m ->
                RadioRow(m.label, settings.themeMode == m) { settings.setTheme(m) }
            }

            Section("Dateiliste")
            Row(Modifier.fillMaxWidth().clickable { state.showHidden = !state.showHidden }
                .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Versteckte Dateien anzeigen")
                Switch(state.showHidden, { state.showHidden = it })
            }
            Text("Standard-Sortierung", Modifier.padding(start = 20.dp, top = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SortMode.entries.forEach { m -> RadioRow(m.label, state.sort == m) { state.sort = m } }

            Section("Daten")
            TextButton({ recents.clear(); state.refresh(); toast(ctx, "Verlauf gelöscht") },
                Modifier.padding(horizontal = 8.dp)) { Text("Zuletzt geöffnet löschen") }
            var cacheSize by remember { mutableStateOf(appCacheSize(ctx)) }
            TextButton({ clearAppCache(ctx); cacheSize = appCacheSize(ctx); toast(ctx, "Cache geleert") },
                Modifier.padding(horizontal = 8.dp)) { Text("Cache leeren (${formatSize(cacheSize)})") }
            TextButton({ state.pins.clear(); state.savePins(); toast(ctx, "Pins entfernt") },
                Modifier.padding(horizontal = 8.dp)) { Text("Alle angepinnten Dateien lösen") }

            Section("Über")
            Text("Files · Version $version", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
