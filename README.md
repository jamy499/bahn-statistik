# Bahn-Statistik

Android-App zu Verspätungen und Ausfällen der Bahn in Deutschland.

- Die App lädt Monate direkt von Hugging Face und berechnet sie auf dem Handy (`rechner/`). GitHub liefert nur vorgefertigte Monate und App-Updates.
- Jeden Montag sieht GitHub nach, ob bei Hugging Face ein neuer Monat liegt. Wenn ja, werden die Daten berechnet, und eine neue APK entsteht unter **Releases**.
- Einmal einrichten: Unter **Settings > Secrets and variables > Actions** das Secret `APK_SCHLUESSEL` anlegen (Inhalt der Schlüsseldatei). Den Schlüssel nie ins Repository legen.
- Einstellungen: `einstellungen.json` ändern (`ab` = erster Monat, `region` = Bundesland oder `alle`, `busse`, `ice` = Zugnummern mit Fahrtverlauf). Danach rechnet GitHub neu.
- Testlauf: **Actions > Bahn-Statistik > Run workflow**, Monat und Region wählen. Das Ergebnis erscheint in der App als eigener Monat „Test“. Der nächste normale Lauf entfernt es wieder.

Daten: Deutsche Bahn, aufbereitet von [piebro/deutsche-bahn-data](https://huggingface.co/datasets/piebro/deutsche-bahn-data), CC BY 4.0. Orte aus dem Stationsverzeichnis der Deutschen Bahn über [db-stations](https://github.com/derhuerst/db-stations), CC BY 4.0. Kein offizielles Angebot der Deutschen Bahn. Schrift Barlow: SIL OFL 1.1.
