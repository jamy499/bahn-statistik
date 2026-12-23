#!/usr/bin/env bash
# Baut die APK ohne Gradle. Aufruf: bauen.sh DATEN_ORDNER VERSION AUSGABE.apk
# Umgebung: SCHLUESSEL (Keystore-Datei), REPO (name/repository, optional)
set -euo pipefail
DATEN=$(realpath "$1"); VERSION=$2; AUS=$(realpath -m "$3"); HIER=$(cd "$(dirname "$0")" && pwd); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
# Ubuntu-Pakete: aapt apksigner zipalign dalvik-exchange libandroid-23-java
JAR=/usr/lib/android-sdk/platforms/android-23/android.jar
mkdir -p "$T/assets/daten" "$T/klassen" "$T/dex"
cp "$HIER"/../web/* "$T/assets/"
python3 - "$DATEN" "$T/assets" "$VERSION" "${REPO:-}" <<'PY'
import json, shutil, sys
d, a, v, repo = sys.argv[1:]
j = json.load(open(d + '/monate.json', encoding='utf-8')); m = [x for x in j['monate'] if x['id'] != 'test'][-1]
shutil.copytree(f"{d}/{m['id']}", f"{a}/daten/{m['id']}")
json.dump({'app': int(v), 'monate': [m]}, open(a + '/daten/monate.json', 'w', encoding='utf-8'), ensure_ascii=False)
json.dump({'repo': repo, 'version': int(v)}, open(a + '/quelle.json', 'w'))
print('Eingebaut:', m['name'])
PY
javac -nowarn -source 8 -target 8 -encoding UTF-8 -classpath "$JAR" -d "$T/klassen" $(find "$HIER/src" -name '*.java')
dalvik-exchange --dex --min-sdk-version=26 --output="$T/dex/classes.dex" "$T/klassen"
/usr/bin/aapt package -f -M "$HIER/AndroidManifest.xml" -S "$HIER/res" -A "$T/assets" -I "$JAR" --min-sdk-version 26 --target-sdk-version 34 \
  --version-code "$VERSION" --version-name "1.$VERSION" -0 arsc -0 jz -0 woff2 -F "$T/roh.apk"
(cd "$T/dex" && /usr/bin/aapt add "$T/roh.apk" classes.dex >/dev/null)
/usr/bin/zipalign -f 4 "$T/roh.apk" "$T/fertig.apk"
/usr/bin/apksigner sign --ks "$SCHLUESSEL" --ks-type PKCS12 --ks-pass pass:bahnstatistik --out "$AUS" "$T/fertig.apk"
rm -f "$AUS.idsig"; /usr/bin/apksigner verify --min-sdk-version 26 "$AUS"; ls -la "$AUS"
