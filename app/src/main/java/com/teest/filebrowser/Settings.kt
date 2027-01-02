package com.teest.filebrowser

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.border
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class ThemeMode(val label: String) { System("Wie System"), Light("Hell"), Dark("Dunkel") }

class SettingsStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var themeMode by mutableStateOf(
        ThemeMode.entries.firstOrNull { it.name == prefs.getString("theme", "System") } ?: ThemeMode.System
    )
        private set

    var pdfFit by mutableStateOf(
        PdfFit.entries.firstOrNull { it.name == prefs.getString("pdfFit", "Page") } ?: PdfFit.Page
    )
        private set

    var showCovers by mutableStateOf(prefs.getBoolean("covers", true))
        private set

    fun chooseCovers(v: Boolean) {
        showCovers = v
        prefs.edit().putBoolean("covers", v).apply()
    }

    var textSize by mutableStateOf(prefs.getFloat("textSize", 13f))
        private set
    fun chooseTextSize(v: Float) { textSize = v; prefs.edit().putFloat("textSize", v).apply() }

    var lineNumbers by mutableStateOf(prefs.getBoolean("lineNumbers", true))
        private set
    fun chooseLineNumbers(v: Boolean) { lineNumbers = v; prefs.edit().putBoolean("lineNumbers", v).apply() }

    /** PDFs handed over by other apps (WhatsApp …) open in a small sheet from the bottom first */
    var quickPdf by mutableStateOf(prefs.getBoolean("quickPdf", true))
        private set
    fun chooseQuickPdf(v: Boolean) { quickPdf = v; prefs.edit().putBoolean("quickPdf", v).apply() }

    var pdfNight by mutableStateOf(prefs.getBoolean("pdfNight", false))
        private set
    fun choosePdfNight(v: Boolean) { pdfNight = v; prefs.edit().putBoolean("pdfNight", v).apply() }

    /** 0 list, 1 compact list, 2 grid */
    var listMode by mutableStateOf(prefs.getInt("listMode", 0))
        private set
    fun chooseListMode(v: Int) { listMode = v; prefs.edit().putInt("listMode", v).apply() }

    var swipeActions by mutableStateOf(prefs.getBoolean("swipe", false))
        private set
    fun chooseSwipe(v: Boolean) { swipeActions = v; prefs.edit().putBoolean("swipe", v).apply() }

    var glass by mutableStateOf(prefs.getBoolean("glass", true))
        private set
    fun chooseGlass(v: Boolean) { glass = v; prefs.edit().putBoolean("glass", v).apply() }

    var folderSizes by mutableStateOf(prefs.getBoolean("folderSizes", true))
        private set
    fun chooseFolderSizes(v: Boolean) { folderSizes = v; prefs.edit().putBoolean("folderSizes", v).apply() }

    /** order and visibility of the sections on the home screen */
    var homeOrder by mutableStateOf(prefs.getString("homeOrder", "pins,cats,quick,recent") ?: "pins,cats,quick,recent")
        private set
    var homeHidden by mutableStateOf(prefs.getString("homeHidden", "") ?: "")
        private set
    fun chooseHome(order: List<String>, hidden: Set<String>) {
        homeOrder = order.joinToString(","); homeHidden = hidden.joinToString(",")
        prefs.edit().putString("homeOrder", homeOrder).putString("homeHidden", homeHidden).apply()
    }

    var mediaBar by mutableStateOf(prefs.getBoolean("mediaBar", true))
        private set

    fun chooseMediaBar(v: Boolean) {
        mediaBar = v
        prefs.edit().putBoolean("mediaBar", v).apply()
    }

    var qrDetect by mutableStateOf(prefs.getBoolean("qr", true))
        private set

    var selectText by mutableStateOf(prefs.getBoolean("selText", true))
        private set

    var selectImageText by mutableStateOf(prefs.getBoolean("selImgText", true))
        private set

    fun chooseSelectImageText(v: Boolean) {
        selectImageText = v
        prefs.edit().putBoolean("selImgText", v).apply()
    }

    fun chooseSelectText(v: Boolean) {
        selectText = v
        prefs.edit().putBoolean("selText", v).apply()
    }

    fun chooseQr(v: Boolean) {
        qrDetect = v
        prefs.edit().putBoolean("qr", v).apply()
    }

    var autoUpdate by mutableStateOf(prefs.getBoolean("autoUpdate", true))
        private set

    fun chooseAutoUpdate(v: Boolean) {
        autoUpdate = v
        prefs.edit().putBoolean("autoUpdate", v).apply()
    }

    fun choosePdfFit(f: PdfFit) {
        pdfFit = f
        prefs.edit().putString("pdfFit", f.name).apply()
    }

    fun setTheme(m: ThemeMode) {
        themeMode = m
        prefs.edit().putString("theme", m.name).apply()
    }

    var style by mutableStateOf(
        ThemeStyle.entries.firstOrNull { it.name == prefs.getString("style", "Standard") } ?: ThemeStyle.Standard
    )
        private set

    fun chooseStyle(s: ThemeStyle) { style = s; prefs.edit().putString("style", s.name).apply() }

    private fun readColor(key: String, def: Color): Color? {
        val v = prefs.getString(key, null) ?: return def
        if (v == "Dynamic") return null
        Accent.entries.firstOrNull { it.name == v }?.let { return it.color }
        return v.toLongOrNull(16)?.let { Color(it.toInt()) } ?: def
    }
    private fun writeColor(key: String, c: Color?) =
        prefs.edit().putString(key, if (c == null) "Dynamic" else "%08X".format(c.toArgb())).apply()

    /** Standard style accent: null = dynamic colours from the wallpaper (Android 12+) */
    var standardAccent by mutableStateOf<Color?>(readColor("accent", Accent.Blue.color))
        private set
    fun chooseAccent(c: Color?) { standardAccent = c; writeColor("accent", c) }

    /** Nothing style accent (red by default) */
    var nothingAccent by mutableStateOf<Color>(readColor("nothingAccent", Accent.Red.color) ?: Accent.Red.color)
        private set
    fun chooseNothingAccent(c: Color) { nothingAccent = c; writeColor("nothingAccent", c) }

    val accent: Color? get() = if (style == ThemeStyle.Nothing) nothingAccent else standardAccent

    var showHidden: Boolean
        get() = prefs.getBoolean("hidden", false)
        set(v) { prefs.edit().putBoolean("hidden", v).apply() }

    var sortDesc: Boolean
        get() = prefs.getBoolean("sortDesc", false)
        set(v) { prefs.edit().putBoolean("sortDesc", v).apply() }

    var exportPath: String?
        get() = prefs.getString("exportDir", null)
        set(v) { prefs.edit().putString("exportDir", v).apply() }

    var sort: SortMode
        get() = SortMode.entries.firstOrNull { it.name == prefs.getString("sort", "Name") } ?: SortMode.Name
        set(v) { prefs.edit().putString("sort", v.name).apply() }
}

/** A settings group that folds open and closed, so the page stays short. */
@Composable
private fun SwitchRow(title: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun Group(title: String, startOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(startOpen) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary)
        val rot by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, androidx.compose.animation.core.tween(260), label = "arrow")
        Icon(Icons.Filled.ExpandMore, null, Modifier.graphicsLayer { rotationZ = rot }, tint = MaterialTheme.colorScheme.primary)
    }
    androidx.compose.animation.AnimatedVisibility(
        open,
        enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(280)) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(280)),
        exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(220)) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160)),
    ) { Column(Modifier.padding(bottom = 8.dp), content = content) }
    HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
}

@Composable
private fun SubHead(t: String) = Text(t, Modifier.padding(start = 20.dp, top = 12.dp, bottom = 2.dp),
    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun RadioRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick)
        Text(label, Modifier.padding(start = 4.dp))
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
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
            Group("Aussehen", startOpen = true) {
                ThemeStyle.entries.forEach { st ->
                    RadioRow(st.label + if (st == ThemeStyle.Nothing) " (weiß/schwarz mit Akzentfarbe, Punkte-Look)" else "", settings.style == st) { settings.chooseStyle(st) }
                }
                run {
                    val nothing = settings.style == ThemeStyle.Nothing
                    var customDialog by remember { mutableStateOf(false) }
                    Text("Akzentfarbe", Modifier.padding(start = 20.dp, top = 12.dp, bottom = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val current = if (nothing) settings.nothingAccent else settings.standardAccent
                        Accent.entries.forEach { a ->
                            val sel = current == a.color
                            androidx.compose.foundation.layout.Box(
                                Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape).background(a.color)
                                    .border(if (sel) 3.dp else 0.dp, MaterialTheme.colorScheme.onBackground, androidx.compose.foundation.shape.CircleShape)
                                    .clickable { if (nothing) settings.chooseNothingAccent(a.color) else settings.chooseAccent(a.color) },
                                contentAlignment = Alignment.Center,
                            ) { if (sel) Icon(Icons.Filled.Check, a.label, tint = Color.White) }
                        }
                        // own colour
                        val isCustom = current != null && Accent.entries.none { it.color == current }
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                                .background(if (isCustom) current!! else MaterialTheme.colorScheme.surfaceVariant)
                                .border(if (isCustom) 3.dp else 1.dp,
                                    if (isCustom) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.outline,
                                    androidx.compose.foundation.shape.CircleShape)
                                .clickable { customDialog = true },
                            contentAlignment = Alignment.Center,
                        ) { Text(if (isCustom) "✎" else "+", color = if (isCustom) Color.White else MaterialTheme.colorScheme.onSurface) }
                        if (customDialog) ColorPickerDialog(
                            current ?: Accent.Blue.color, { customDialog = false },
                        ) { c -> customDialog = false; if (nothing) settings.chooseNothingAccent(c) else settings.chooseAccent(c) }
                        if (!nothing && android.os.Build.VERSION.SDK_INT >= 31) {
                            val sel = settings.standardAccent == null
                            androidx.compose.foundation.layout.Box(
                                Modifier.height(44.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .border(if (sel) 3.dp else 0.dp, MaterialTheme.colorScheme.onBackground, androidx.compose.foundation.shape.RoundedCornerShape(22.dp))
                                    .clickable { settings.chooseAccent(null) }.padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) { Text("Dynamisch (Hintergrundbild)") }
                        }
                    }
                }
    SubHead("Hell / Dunkel")
                ThemeMode.entries.forEach { m ->
                    RadioRow(m.label, settings.themeMode == m) { settings.setTheme(m) }
                }

    SubHead("Glas-Effekt")
                SwitchRow("Milchglas-Effekt", "Menüs weichgezeichnet (ab Android 12), Seitenzahl und Speichern-Schalter im PDF halbtransparent", settings.glass) { settings.chooseGlass(it) }

    SubHead("PDF-Ansicht")
                PdfFit.entries.forEach { m ->
                    RadioRow(if (m == PdfFit.Height) "Höhe füllen" else "Ganze Seite zeigen (Standard)", settings.pdfFit == m) { settings.choosePdfFit(m) }
                }
                SwitchRow("PDFs von anderen Apps als Fenster", "PDFs aus WhatsApp & Co. erst in einem Fenster von unten zeigen, mit „Öffnen“-Knopf", settings.quickPdf) { settings.chooseQuickPdf(it) }

            }
            Group("Dateiliste") {
                Text("Ansicht", Modifier.padding(start = 20.dp, top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Liste", "Kompakt", "Raster").forEachIndexed { i, n ->
                        androidx.compose.material3.FilterChip(settings.listMode == i, { settings.chooseListMode(i) }, { Text(n) })
                    }
                }
                SwitchRow("Ordnergröße anzeigen", "Wird im Hintergrund berechnet", settings.folderSizes) { settings.chooseFolderSizes(it) }
                SwitchRow("Wischgesten in der Liste", "Nach rechts auswählen, nach links teilen. Verhindert das Wischen zwischen den zwei Ordner-Seiten auf einer Zeile.", settings.swipeActions) { settings.chooseSwipe(it) }
                Row(Modifier.fillMaxWidth().clickable { state.showHidden = !state.showHidden }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Versteckte Dateien anzeigen")
                    Switch(state.showHidden, { state.showHidden = it })
                }
                Row(Modifier.fillMaxWidth().clickable { settings.chooseCovers(!settings.showCovers) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Coverbilder bei Musik anzeigen")
                    Switch(settings.showCovers, { settings.chooseCovers(it) })
                }
                Row(Modifier.fillMaxWidth().clickable { settings.chooseSelectText(!settings.selectText) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Text in PDFs markieren")
                        Text("Langes Drücken markiert Text",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(settings.selectText, { settings.chooseSelectText(it) })
                }
                Row(Modifier.fillMaxWidth().clickable { settings.chooseSelectImageText(!settings.selectImageText) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Text in Bildern markieren")
                        Text("Der Text wird im Hintergrund erkannt (kostet etwas Akku)",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(settings.selectImageText, { settings.chooseSelectImageText(it) })
                }
                Row(Modifier.fillMaxWidth().clickable { settings.chooseQr(!settings.qrDetect) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("QR-Codes in Bildern und PDFs erkennen")
                    Switch(settings.qrDetect, { settings.chooseQr(it) })
                }
                Text("Standard-Sortierung", Modifier.padding(start = 20.dp, top = 12.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SortMode.entries.forEach { m -> RadioRow(m.label, state.sort == m) { state.sort = m } }
                Row(Modifier.fillMaxWidth().clickable { state.sortDesc = !state.sortDesc }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Umgekehrte Reihenfolge")
                    Switch(state.sortDesc, { state.sortDesc = it })
                }

            }
            Group("Startseite") {
                val keys = listOf("pins" to "Angepinnt", "cats" to "Kategorien", "quick" to "Schnellzugriff", "recent" to "Zuletzt geöffnet")
                val order = settings.homeOrder.split(',').filter { k -> keys.any { it.first == k } }.let { o -> o + keys.map { it.first }.filter { it !in o } }
                val hidden = settings.homeHidden.split(',').toSet()
                order.forEachIndexed { i, k ->
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(keys.first { it.first == k }.second, Modifier.weight(1f))
                        androidx.compose.material3.IconButton({ settings.chooseHome(order.toMutableList().also { it.add(i - 1, it.removeAt(i)) }, hidden) }, enabled = i > 0) {
                            Icon(Icons.Filled.ArrowUpward, "Nach oben")
                        }
                        androidx.compose.material3.IconButton({ settings.chooseHome(order.toMutableList().also { it.add(i + 1, it.removeAt(i)) }, hidden) }, enabled = i < order.lastIndex) {
                            Icon(Icons.Filled.ArrowDownward, "Nach unten")
                        }
                        Switch(k !in hidden, { on -> settings.chooseHome(order, if (on) hidden - k else hidden + k) })
                    }
                }
            }
            Group("Konvertieren") {
                Text("Export-Ordner", Modifier.padding(start = 20.dp, top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(state.exportDir.path, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodyLarge)
                Row(Modifier.padding(horizontal = 8.dp)) {
                    TextButton({
                        state.pickDir = if (state.exportDir.exists()) state.exportDir else state.volumes[0].root
                        state.folderPickCallback = null; state.stack.add(Screen.FolderPicker)
                    }) { Text("Ordner ändern") }
                    TextButton({ state.exportDir = defaultExportDir }) { Text("Zurücksetzen") }
                }

            }
            Group("Plugins & Medien") {
                Row(Modifier.fillMaxWidth().clickable { state.stack.add(Screen.Plugins) }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Plugin-Store")
                        Text("Zusatzfunktionen wie den Musik-Player installieren, aktualisieren oder entfernen",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val pctx = androidx.compose.ui.platform.LocalContext.current
                Row(Modifier.fillMaxWidth().clickable { settings.chooseMediaBar(!settings.mediaBar) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("Medienleiste")
                        Text("Zeigt die laufende Musik des Musik-Plugins als schwebende Leiste (nach unten wischen beendet sie)",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(settings.mediaBar, { settings.chooseMediaBar(it) })
                }
                }
            Group("KI") {
                Row(Modifier.fillMaxWidth().clickable {
                    if (PluginManager.installed(ctx, "ai")) { state.selected.clear(); state.stack.add(Screen.PluginView("ai")) } else state.stack.add(Screen.Plugins)
                }.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("KI-Funktionen")
                        Text(if (PluginManager.installed(ctx, "ai")) "NVIDIA-Key, Bildsuche und Übersetzen im Plugin öffnen"
                            else "Bildsuche, Übersetzen und sprechende Namen: Plugin im Plugin-Store installieren",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Group("Updates") {
                Row(Modifier.fillMaxWidth().clickable { settings.chooseAutoUpdate(!settings.autoUpdate) }
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Beim Start nach Updates suchen")
                    Switch(settings.autoUpdate, { settings.chooseAutoUpdate(it) })
                }
                TextButton({ state.updater.check(silent = false) }, Modifier.padding(horizontal = 8.dp), enabled = !state.updater.checking) {
                    Text(if (state.updater.checking) "Suche …" else "Jetzt nach Updates suchen")
                }
                state.updater.message?.let {
                    Text(it, Modifier.padding(horizontal = 20.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

            }
            Group("Daten") {
                TextButton({ recents.clear(); state.refresh(); toast(ctx, "Verlauf gelöscht") },
                    Modifier.padding(horizontal = 8.dp)) { Text("Zuletzt geöffnet löschen") }
                var cacheSize by remember { mutableStateOf(appCacheSize(ctx)) }
                TextButton({ clearAppCache(ctx); cacheSize = appCacheSize(ctx); toast(ctx, "Cache geleert") },
                    Modifier.padding(horizontal = 8.dp)) { Text("Cache leeren (${formatSize(cacheSize)})") }
                var sizes by remember { mutableStateOf<List<Pair<String, Long>>?>(null) }
                androidx.compose.runtime.LaunchedEffect(cacheSize) {
                    sizes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { appDataSizes(ctx) }
                }
                SubHead("Speicher der App" + (sizes?.let { s -> " (" + formatSize(s.sumOf { it.second }) + ")" } ?: ""))
                sizes?.forEach { (name, bytes) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(name, style = MaterialTheme.typography.bodyMedium)
                        Text(formatSize(bytes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                TextButton({
                    runCatching { aiService(ctx)?.clearIndex() }
                    scope.launch {
                        // the database is gone for good when the plugin is not there to empty it
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { if (aiService(ctx) == null) ctx.databaseList().filter { it.startsWith("ai_index") }.forEach { ctx.deleteDatabase(it) } }
                        cacheSize = appCacheSize(ctx); toast(ctx, "Bildindex geleert")
                    }
                }, Modifier.padding(horizontal = 8.dp)) { Text("Bildindex leeren") }
                TextButton({
                    runCatching { android.webkit.WebStorage.getInstance().deleteAllData(); android.webkit.CookieManager.getInstance().removeAllCookies(null) }
                    cacheSize = appCacheSize(ctx); toast(ctx, "Webseiten-Daten gelöscht")
                }, Modifier.padding(horizontal = 8.dp)) { Text("Webseiten-Daten löschen (Cookies, lokale Speicher)") }
                TextButton({ state.pins.clear(); state.savePins(); toast(ctx, "Pins entfernt") },
                    Modifier.padding(horizontal = 8.dp)) { Text("Alle angepinnten Dateien lösen") }

            }

            Text("Files · Version $version", Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Pick any colour: hue / saturation / brightness sliders or a hex code. */
private fun hsvColor(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
private fun hueColors() = (0..6).map { hsvColor(it * 60f, 1f, 1f) }

/** A slider whose bar shows the colours the value will produce. */
@Composable
private fun GradSlider(value: Float, colors: List<Color>, onChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(14.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(7.dp))
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(colors)))
        androidx.compose.material3.Slider(
            value, onChange, valueRange = valueRange,
            colors = androidx.compose.material3.SliderDefaults.colors(
                activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
                thumbColor = Color.White),
        )
    }
}

@Composable
fun ColorPickerDialog(initial: Color, onDismiss: () -> Unit, onPick: (Color) -> Unit) {
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial.toArgb(), it) } }
    var h by remember { mutableStateOf(hsv[0]) }
    var sat by remember { mutableStateOf(hsv[1]) }
    var v by remember { mutableStateOf(hsv[2]) }
    val color = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v)))
    var hex by remember { mutableStateOf("%06X".format(color.toArgb() and 0xFFFFFF)) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Eigene Farbe") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                androidx.compose.foundation.layout.Box(
                    Modifier.fillMaxWidth().height(56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(color))
                Text("Farbton", style = MaterialTheme.typography.labelMedium)
                GradSlider(h, hueColors(), { h = it; hex = "%06X".format(Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v))).toArgb() and 0xFFFFFF) }, valueRange = 0f..360f)
                Text("Sättigung", style = MaterialTheme.typography.labelMedium)
                GradSlider(sat, listOf(hsvColor(h, 0f, v), hsvColor(h, 1f, v)), { sat = it; hex = "%06X".format(Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v))).toArgb() and 0xFFFFFF) }, valueRange = 0f..1f)
                Text("Helligkeit", style = MaterialTheme.typography.labelMedium)
                GradSlider(v, listOf(hsvColor(h, sat, 0.15f), hsvColor(h, sat, 1f)), { v = it; hex = "%06X".format(Color(android.graphics.Color.HSVToColor(floatArrayOf(h, sat, v))).toArgb() and 0xFFFFFF) }, valueRange = 0.15f..1f)
                androidx.compose.material3.OutlinedTextField(
                    hex, { t ->
                        hex = t.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                        if (hex.length == 6) {
                            val tmp = FloatArray(3)
                            android.graphics.Color.colorToHSV(0xFF000000.toInt() or hex.toInt(16), tmp)
                            h = tmp[0]; sat = tmp[1]; v = tmp[2].coerceAtLeast(0.15f)
                        }
                    },
                    label = { Text("Hex") }, prefix = { Text("#") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton({ onPick(color) }) { Text("Übernehmen") } },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}
