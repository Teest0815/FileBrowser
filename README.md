# Files – Dateimanager, Viewer & Konverter für Android

Dateimanager mit Zwei-Fenster-Ansicht, vielen eingebauten Viewern (PDF, Bilder, Dokumente, E-Books, Archive, Mail, STL, Code …),
Dateikonverter, Verknüpfungen auf der Startseite und Datei-Austausch per WLAN (QR-Code, im Browser – keine App auf dem Gegenüber nötig).

## Installieren

1. Unter **[Releases](../../releases/latest)** die Datei `FileBrowser.apk` herunterladen und öffnen.
2. Android fragt einmalig, ob dieser Quelle das Installieren erlaubt werden soll – bestätigen.

Die App ist für Android 8.0 (API 26) oder neuer gebaut.

## Updates

* Die App prüft beim Start auf neue Releases (abschaltbar unter *Einstellungen → Updates*) und installiert sie nach Bestätigung.
* Alle Versionen sind mit demselben Schlüssel signiert, ein Update wird daher **über** die alte Version installiert, ohne Datenverlust.

## Selbst bauen

```
gradle assembleRelease
```

Ohne eigenen Schlüssel wird mit dem Debug-Schlüssel signiert (solche Builds lassen sich nicht über die offiziellen Releases installieren).
Die GitHub-Action (`.github/workflows`) baut bei jedem Push und veröffentlicht den Build als Release `v1.<Build-Nr.>`.
Zum Signieren mit eigenem Schlüssel in den Repository-Secrets `KEYSTORE_B64` (Base64 der .jks), `KEYSTORE_PASSWORD`, `KEY_ALIAS` und `KEY_PASSWORD` hinterlegen.

## Plugins

Zusatzfunktionen (Musik-Player, 3D-Galerie) werden im **Plugin-Store** (*Einstellungen → Plugin-Store*) geladen und in die App eingebunden.
Eigene Plugins kannst du selbst schreiben und dort als APK hinzufügen – siehe **[PLUGINS.md](PLUGINS.md)**.

## Verwendete Bibliotheken

Jetpack Compose, Coil, Media3, Apache Commons Compress, XZ, junrar, PDFBox-Android, ZXing – jeweils unter ihren eigenen Lizenzen.
