# Bahn-Statistik

Android-App zu Verspätungen und Ausfällen der Bahn in Deutschland.

- Die App lädt Monate direkt von Hugging Face und berechnet sie auf dem Handy (`rechner/`). GitHub liefert nur vorgefertigte Monate und App-Updates.
- Beim Hochladen von Änderungen baut GitHub eine neue APK unter **Releases**. Gerechnet wird nur, wenn die Automatik an ist oder ein Lauf gestartet wird.
- Steuern lässt sich das in der App unter „Daten“ mit einem Fine-grained Token (nur dieses Repository, nur „Actions: Read and write“) oder auf GitHub über **Run workflow**.
- Einmal einrichten: Unter **Settings > Secrets and variables > Actions** das Secret `APK_SCHLUESSEL` anlegen (Inhalt der Schlüsseldatei). Den Schlüssel nie ins Repository legen.
- Einstellungen stehen in `einstellungen.json`. Ein Testlauf erscheint in der App als eigener Monat „Test“, der nächste normale Lauf entfernt ihn wieder.

Daten: Deutsche Bahn, aufbereitet von [piebro/deutsche-bahn-data](https://huggingface.co/datasets/piebro/deutsche-bahn-data), CC BY 4.0. Orte aus dem Stationsverzeichnis der Deutschen Bahn über [db-stations](https://github.com/derhuerst/db-stations), CC BY 4.0. Kein offizielles Angebot der Deutschen Bahn. Schrift Barlow: SIL OFL 1.1.
