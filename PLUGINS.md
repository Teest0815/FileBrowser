# Eigene Plugins schreiben

Plugins sind Zusatzfunktionen, die in die App geladen werden (keine eigene App, kein Installieren über Android).
Der **Plugin-Store** (*Einstellungen → Plugin-Store*) lädt die offiziellen Plugins aus dem Release. Mit
**„Eigenes Plugin hinzufügen (APK) …“** kannst du eine selbst gebaute Plugin-APK aus deinem Speicher einbinden.

> **Sicherheit:** Ein Plugin läuft im Prozess der App und darf alles, was die App darf (alle Dateien, Internet).
> Die App warnt davor beim Hinzufügen. Füge nur Code hinzu, dem du vertraust.

## Wie ein Plugin aufgebaut ist

Ein Plugin ist eine normale Android-APK (nur wird sie **nicht installiert**). Sie braucht:

1. **Eine Klasse, die `PluginEntry` implementiert** (siehe `plugin-api/src/main/java/com/teest/filebrowser/pluginapi/Api.kt`).
2. **Im Manifest** drei `meta-data`-Einträge innerhalb von `<application>`:

   | Name | Bedeutung |
   |---|---|
   | `filebrowser.plugin.entry` | **Pflicht.** Voller Klassenname deiner `PluginEntry`-Klasse |
   | `filebrowser.plugin.name` | Anzeigename im Menü und im Store (sonst der App-Name) |
   | `filebrowser.plugin.description` | Beschreibung im Store |

3. Einen **eindeutigen Paketnamen** (`applicationId`). Er ist zugleich die ID des Plugins. Der Paketname der App und der
   offiziellen Plugins (`com.teest.filebrowser.*` außer deinem eigenen) ist gesperrt. Wer dieselbe ID noch einmal hinzufügt, ersetzt das Plugin.

Das Plugin erscheint danach im Menü der App. Ein **Neustart** ist nötig, wenn das Plugin schon einmal geladen war und du es ersetzt oder entfernst.

## Die Schnittstelle

Die Schnittstelle besteht aus **nur drei Typen** (`HostApi`, `PluginEntry`, `PathCallback`) in
`plugin-api/src/main/java/com/teest/filebrowser/pluginapi/Api.kt`.

* `PluginEntry` implementierst du: `createView` liefert den Bildschirm deines Plugins (ein normales Android-`View`), `onBack` behandelt
  die Zurück-Taste, `onRequest` bekommt Anfragen der App (z. B. `path` = eine Datei, die geöffnet werden soll).
* `HostApi` bekommst du von der App in `attach`: Theme-Farben (`colors()`), Bildschirmränder (`insets()`), `close()`, `toast()`,
  den Bildviewer (`openImages`), die Ordnerauswahl (`pickFolder`), eine Startbildschirm-Verknüpfung (`createShortcut`, auch mit einer Anfrage, die beim Öffnen an `onRequest` geht) und einen
  Vordergrunddienst (`serviceIntent()`, z. B. für Wiedergabe im Hintergrund).
* Über `nowPlaying()` / `control()` kann dein Plugin die schwebende Medienleiste der App füttern (Titel, Interpret, Spielt, Cover).

### Wichtige Regeln

* **Nur Android- und Java-Typen** in den Schnittstellen. Dein Plugin bringt seine eigene Kotlin-Standardbibliothek, Compose usw. mit
  (die App lädt Plugin-Klassen zuerst aus der Plugin-APK). Kotlin-Typen wie Funktionen (`(String) -> Unit`) oder `Pair` dürfen deshalb
  **nicht** über die Schnittstelle gehen. Dafür gibt es z. B. `PathCallback`.
* Die Klassen von **`com.teest.filebrowser.pluginapi`** dürfen **nicht** in deine APK gepackt werden: `compileOnly`, nicht `implementation`.
* Berechtigungen und Dienste kannst du nicht im Plugin-Manifest anfordern. Es gelten die der App (Dateizugriff, Internet, Kamera, Mikrofon,
  Benachrichtigungen, Vordergrunddienst für Medien).
* Ressourcen (`res/`) deiner APK stehen über `host.pluginResources()` zur Verfügung. Für Compose-Oberflächen siehe die Plugins
  `plugin-music` und `plugin-gallery` (Compose in einer `ComposeView`, eigener Lifecycle-Besitzer, Theme aus `colors()`).
* Wenn du R8/Minify benutzt, muss deine `PluginEntry`-Klasse erhalten bleiben (`-keep class deine.Entry { *; }`) und `-dontwarn com.teest.filebrowser.pluginapi.**`.

## Schnellstart: ein eigenes Plugin bauen

Das Modul **`plugin-hello`** in diesem Repository ist ein vollständiges, kleines Beispiel (nur normale Android-Views, kein Compose).
Seine fertige APK findest du im Release als `Plugin-Beispiel.apk`. Lade sie im Store über „Eigenes Plugin hinzufügen“, um es auszuprobieren.

Zum Bauen eines eigenen Plugins:

1. Dieses Repository klonen und das Modul `plugin-hello` kopieren, z. B. nach `plugin-meins`. In `settings.gradle.kts` ergänzen:
   `include(":plugin-meins")`.
2. In `plugin-meins/build.gradle.kts` `namespace` und `applicationId` ändern, im Manifest die drei `meta-data`-Einträge anpassen,
   die Klasse `Entry` umbenennen/umschreiben.
3. `gradle :plugin-meins:assembleRelease` baut `plugin-meins/build/outputs/apk/release/plugin-meins-release.apk`.
4. Die APK aufs Handy kopieren und im Plugin-Store über *Eigenes Plugin hinzufügen (APK) …* auswählen.

Außerhalb dieses Repositorys: ein normales Android-Projekt anlegen (minSdk 26), `Api.kt` mit dem Paket `com.teest.filebrowser.pluginapi`
in dein Projekt kopieren und **nicht** in die APK packen, oder die Datei als eigenes Modul mit `compileOnly` einbinden.

## Mindestbeispiel

```kotlin
class Entry : PluginEntry {
    private lateinit var host: HostApi
    override fun attach(app: Context, host: HostApi) { this.host = host }
    override fun createView(context: Context): View = TextView(context).apply {
        text = "Hallo!"; setTextColor(host.colors()[1]); setBackgroundColor(host.colors()[0])
    }
    override fun disposeView(view: View) {}
    override fun onBack() = false
    override fun onRequest(extras: Bundle) {}
    override fun nowPlaying(): Bundle? = null
    override fun control(command: String) {}
    override fun onServiceCommand(service: Service, intent: Intent?) = Service.START_NOT_STICKY
    override fun onServiceDestroy(service: Service) {}
}
```

```xml
<application>
    <meta-data android:name="filebrowser.plugin.entry" android:value="com.beispiel.meins.Entry" />
    <meta-data android:name="filebrowser.plugin.name" android:value="Mein Plugin" />
</application>
```
