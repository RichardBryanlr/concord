#!/usr/bin/env bash
# Gera build/concord.apk só com o Android SDK e o JDK (sem Gradle).
# Assina com ~/.android/debug.keystore: atualizar o app instalado exige esse mesmo arquivo.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
SDK="$(cygpath -m "$SDK" 2>/dev/null || echo "$SDK")"
JAR="$SDK/platforms/android-35/android.jar"
BT="$SDK/build-tools/35.0.0"
OUT=../build
rm -rf "$OUT" && mkdir -p "$OUT/gen" "$OUT/classes"

"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
# VERSION_CODE e VERSION_NAME (opcionais) trocam a versão do manifesto; o GitHub usa para cada release
VERSION=()
[ -n "${VERSION_CODE:-}" ] && VERSION+=(--version-code "$VERSION_CODE")
[ -n "${VERSION_NAME:-}" ] && VERSION+=(--version-name "$VERSION_NAME")
[ ${#VERSION[@]} -gt 0 ] && VERSION+=(--replace-version)
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java "$OUT/gen" -o "$OUT/base.apk" "${VERSION[@]}" "$OUT/res.zip"
javac -Xlint:-options -encoding UTF-8 --release 17 -cp "$JAR" -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$JAR" --output "$OUT" $(find "$OUT/classes" -name '*.class')
(cd "$OUT" && jar uf base.apk classes.dex)
"$BT/zipalign" -f -P 16 4 "$OUT/base.apk" "$OUT/concord.apk"
java -jar "$BT/lib/apksigner.jar" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android "$OUT/concord.apk"
echo "Pronto: build/concord.apk"
