#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

tools=${B216_BUILD_TOOLS:-build/tools/android-14}
platform=${ANDROID_JAR:-build/tools/android-34/android.jar}
xposed=${XPOSED_API:-build/tools/api-82.jar}
keys=${B216_KEY_DIR:-"$HOME/.local/share/b216widgets"}
src=app/src/main
version=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$src/AndroidManifest.xml")
mkdir -p build
work=$(mktemp -d build/tmp.XXXXXXXX)
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/dex"
jsch=${QWIDGETS_JSCH_JAR:-build/tools/jsch-0.2.24.jar}
if [[ ! -f "$jsch" ]]; then
    mkdir -p "$(dirname "$jsch")"
    curl -fsSL https://repo.maven.apache.org/maven2/com/github/mwiede/jsch/0.2.24/jsch-0.2.24.jar -o "$jsch"
fi
echo "a5a1780b951e7f0e746e95617ea73c082c495ae6179912196f00a28daea101fd  $jsch" | shasum -a 256 -c -
python3 - "$jsch" "$work/jsch.jar" <<'JSCH'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as src, zipfile.ZipFile(sys.argv[2], "w") as dst:
    for name in src.namelist():
        if name.startswith("com/") and name.endswith(".class"):
            dst.writestr(name, src.read(name).replace(b"\x01\x00\x10MethodParameters", b"\x01\x00\x10UnusedParameters"))
JSCH
signer=$(keytool -exportcert -keystore "$keys/release.p12" -alias b216widgets -storepass:file "$keys/password" | shasum -a 256 | cut -d' ' -f1)
cat > "$work/BuildSigner.java" <<JAVA
package ru.wancheez.b216widgets;
public final class BuildSigner {
    public static final String SHA256 = "$signer";
    private BuildSigner() {}
}
JAVA
javac --release 11 -encoding UTF-8 -cp "$platform:$xposed:$work/jsch.jar" -d "$work/classes" \
    "$work/BuildSigner.java" "$src/java/ru/wancheez/b216widgets/"*.java "$src/java/ru/q05local/"*/*.java
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --min-api 34 --lib "$platform" --classpath "$xposed" \
    --output "$work/dex" "$work/classes.jar" "$work/jsch.jar"
"$tools/aapt" package -I "$platform" -M "$src/AndroidManifest.xml" \
    -A "$src/assets" -S "$src/res" -F "$work/module.apk"
jar ufM "$work/module.apk" -C "$work/dex" .
"$tools/zipalign" 4 "$work/module.apk" "$work/aligned.apk"
"$tools/apksigner" sign --ks "$keys/release.p12" --ks-key-alias b216widgets \
    --ks-pass "file:$keys/password" --out "$work/signed.apk" "$work/aligned.apk"
"$tools/apksigner" verify --print-certs "$work/signed.apk"
"$tools/zipalign" -c 4 "$work/signed.apk"
mv "$work/signed.apk" "build/QWidgets-$version.apk"
