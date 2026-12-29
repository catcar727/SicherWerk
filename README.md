# SicherWerk

Sichert Fotos und Videos vom Handy automatisch auf den eigenen Server im Heimnetz (SMB). Android-App ohne Gradle, Oberfläche als WebView in `assets/`.

## Verteilen
Neue Versionen gehen nur noch über Google Play (interner Test, nie öffentlich). Ablauf: [CLAUDE.md](CLAUDE.md).

## Zwei Fassungen
Gleiche App-ID, gleicher Signaturschlüssel. Unterschiede stehen nur in `play/` und `direkt/`, die Oberfläche erkennt die Direkt-Fassung an der Brücke `U`.
- `play`: AAB für Google Play ohne eigenen Updater. Version in `version.txt`, Versionscode 100000 + Haupt × 1000 + Neben.
- `direkt`: APK mit eigenem Updater über `latest.json` und `apk/`, bei 1.18 (19) eingefroren. Zeigt den Hinweis auf den Umzug (`umzug.js`, `Umzug.java`).

## Bauen
`./build.sh play` oder `./build.sh direkt`. Die nötigen Variablen stehen oben im Skript, das Ergebnis liegt in `build/`.
`tools/umzugtest/test.py` prüft im Emulator den Umstieg von 1.17 samt echter Sicherung (Workflow `umzugtest.yml`).

Datenschutz: [DATENSCHUTZ.md](DATENSCHUTZ.md)
