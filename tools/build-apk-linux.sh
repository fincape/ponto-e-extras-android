#!/usr/bin/env bash
# Compila e assina o APK do Ponto e Extras num Linux (sem Gradle):
# aapt2 -> javac -> d8 -> zip -> zipalign -> apksigner.
# Uso: tools/build-apk-linux.sh [-c VERSIONCODE] [-n VERSIONNAME]
# Antes de assinar, define a password da keystore:
#   export KEYSTORE_PASS='...'   (e KEY_PASS se for diferente)
# A keystore não está no repositório. Por omissão procura keystore/horas-extra.jks.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
MAIN="$ROOT/app/src/main"
SDK="${ANDROID_SDK_ROOT:-$HOME/android-sdk}"
# usa o build-tools mais recente instalado, salvo indicação contrária
BT_VER="${BUILD_TOOLS:-$(ls -1 "$SDK/build-tools" 2>/dev/null | sort -V | tail -1)}"
[ -n "$BT_VER" ] || { echo "nenhum build-tools em $SDK/build-tools" >&2; exit 1; }
BT="$SDK/build-tools/$BT_VER"
ANDROID_JAR="$SDK/platforms/android-34/android.jar"
KEYSTORE="${KEYSTORE:-$ROOT/keystore/horas-extra.jks}"
STOREPASS="${KEYSTORE_PASS:-}"
KEYPASS="${KEY_PASS:-$STOREPASS}"
VERSION_CODE=80
VERSION_NAME="6.0.7"

while getopts "c:n:" opt; do
  case $opt in
    c) VERSION_CODE="$OPTARG" ;;
    n) VERSION_NAME="$OPTARG" ;;
    *) echo "uso: $0 [-c versionCode] [-n versionName]" >&2; exit 2 ;;
  esac
done

[ -n "$STOREPASS" ] || { echo "ERRO: defina KEYSTORE_PASS (password da keystore)" >&2; exit 1; }

WORK="${TMPDIR:-/tmp}/horas-extra-build"
rm -rf "$WORK"; mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$WORK/assets-inline"

step() { printf '\n== %s\n' "$1"; }

for f in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$ANDROID_JAR"; do
  [ -e "$f" ] || { echo "falta ferramenta: $f" >&2; exit 1; }
done

step "1/7 aapt2 compile"
"$BT/aapt2" compile --dir "$MAIN/res" -o "$WORK/res.zip"

step "2/7 inline CSS+JS no index.html e aapt2 link"
python3 - "$MAIN" "$WORK/assets-inline" "$VERSION_NAME" <<'PY'
import re, sys, pathlib
main, outdir, version = sys.argv[1], sys.argv[2], sys.argv[3]
main = pathlib.Path(main)
html = (main/'assets/index.html').read_text(encoding='utf-8')
css = (main/'assets/css/app.css').read_text(encoding='utf-8')
link = '<link rel="stylesheet" href="css/app.css">'
if link not in html: raise SystemExit('nao encontrei a referencia ao app.css')
html = html.replace(link, '<style>\n' + css + '\n</style>')
html, n = re.subn(r'<span class="build-tag">[^<]*</span>',
                  '<span class="build-tag">' + version + '</span>', html)
if n != 1: raise SystemExit(f'build-tag inesperado (n={n})')
for f in ('core.js', 'store.js', 'drive-native.js', 'app.js'):
    tag = '<script src="js/' + f + '"></script>'
    if tag not in html: raise SystemExit('nao encontrei o script ' + f)
    code = (main/'assets/js'/f).read_text(encoding='utf-8')
    html = html.replace(tag, '<script>\n' + code + '\n</script>')
if 'HorasCore' not in html or '--surface-2' not in html:
    raise SystemExit('inlining incompleto')
p = pathlib.Path(outdir)/'index.html'
p.write_text(html, encoding='utf-8')
print(f'   index.html com {len(html)/1024:.1f} KB, sem ficheiros externos')
PY

"$BT/aapt2" link \
  -o "$WORK/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$MAIN/AndroidManifest.xml" \
  -A "$WORK/assets-inline" \
  --java "$WORK/gen" \
  --min-sdk-version 29 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  -R "$WORK/res.zip" \
  --auto-add-overlay

step "3/7 javac"
mapfile -t SOURCES < <(find "$MAIN/java" "$WORK/gen" -name '*.java')
echo "   ${#SOURCES[@]} ficheiros .java"
javac -encoding UTF-8 --release 11 -classpath "$ANDROID_JAR" -d "$WORK/classes" "${SOURCES[@]}"

step "4/7 jar + d8"
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
"$BT/d8" --lib "$ANDROID_JAR" --min-api 29 --output "$WORK/dex" "$WORK/classes.jar"

step "5/7 juntar classes.dex ao APK"
( cd "$WORK" && zip -q -j base.apk dex/classes.dex )

step "6/7 zipalign"
"$BT/zipalign" -f 4 "$WORK/base.apk" "$WORK/aligned.apk"

step "7/7 assinar"
if [ ! -f "$KEYSTORE" ]; then
  echo "   ERRO: keystore em falta: $KEYSTORE (tem de ser a mesma para atualizar)" >&2
  exit 1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "pass:$STOREPASS" \
  --key-pass "pass:$KEYPASS" \
  --out "$WORK/horas-extra.apk" "$WORK/aligned.apk"

APK_NAME="PontoEExtras-${VERSION_NAME}.apk"
mkdir -p "$ROOT/build"
cp -f "$WORK/horas-extra.apk" "$ROOT/build/$APK_NAME"

step "verificacao"
"$BT/apksigner" verify --print-certs "$ROOT/build/$APK_NAME" | head -5
python3 - "$ROOT/build/$APK_NAME" <<'PY'
import zipfile, sys
z = zipfile.ZipFile(sys.argv[1])
names = [n for n in z.namelist() if n.startswith('assets/')]
assert names == ['assets/index.html'], f'assets inesperados: {names}'
html = z.read('assets/index.html').decode('utf-8', 'replace')
assert 'HorasCore' in html and '--surface-2' in html
print(f'   assets ok: {names} · HTML {len(html)/1024:.1f} KB (CSS+JS incluidos)')
PY

SIZE=$(du -k "$ROOT/build/$APK_NAME" | cut -f1)
echo ""
echo "OK: $ROOT/build/$APK_NAME (${SIZE} KB)"
