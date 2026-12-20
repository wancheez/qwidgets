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

build_module() {
    local source=$1 out=$2
    mkdir -p "$out/classes" "$out/dex"
    javac --release 11 -encoding UTF-8 -cp "$platform:$xposed" -d "$out/classes" \
        "$source/java/ru/wancheez/b216widgets/"*.java
    "$tools/d8" --min-api 34 --lib "$platform" --classpath "$xposed" \
        --output "$out/dex" "$out/classes/ru/wancheez/b216widgets/"*.class
    "$tools/aapt" package -I "$platform" -M "$source/AndroidManifest.xml" \
        -A "$source/assets" -S "$source/res" -F "$out/module.apk"
    jar ufM "$out/module.apk" -C "$out/dex" .
    if [[ -d "$out/bundle" ]]; then
        jar ufM "$out/module.apk" -C "$out/bundle" assets
    fi
    "$tools/zipalign" 4 "$out/module.apk" "$out/aligned.apk"
    "$tools/apksigner" sign --ks "$keys/release.p12" --ks-key-alias b216widgets \
        --ks-pass "file:$keys/password" --out "$out/signed.apk" "$out/aligned.apk"
    "$tools/apksigner" verify --print-certs "$out/signed.apk"
    "$tools/zipalign" -c 4 "$out/signed.apk"
}

if [[ "$version" == *-* ]]; then
    # Build exactly the last stable tree, changing only Android's install code.
    # An equal code permits replacement without uninstalling or consuming the next code.
    tag=$(git describe --tags --abbrev=0 --match 'v[0-9]*' --exclude '*-*' HEAD)
    [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
    stable="$work/stable/$src"
    mkdir -p "$work/stable" "$work/bundle/assets"
    git archive "$tag" "$src" | tar -x -C "$work/stable"
    grep -Fq "android:versionName=\"${tag#v}\"" "$stable/AndroidManifest.xml"
    code=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' "$src/AndroidManifest.xml")
    [[ "$code" =~ ^[0-9]+$ ]]
    sed -i "s/android:versionCode=\"[0-9]*\"/android:versionCode=\"$code\"/" "$stable/AndroidManifest.xml"
    echo "Bundling stable QWidgets ${tag#v} for $version"
    build_module "$stable" "$work/stable"
    apk="$work/bundle/assets/rollback.apk"
    mv "$work/stable/signed.apk" "$apk"
    printf 'version=%s\nsize=%s\nsha256=%s\n' "${tag#v}" "$(stat -c %s "$apk")" \
        "$(sha256sum "$apk" | cut -d' ' -f1)" > "$work/bundle/assets/rollback.properties"
fi

build_module "$src" "$work"
mv "$work/signed.apk" "${B216_OUTPUT_DIR:-build}/QWidgets-$version.apk"
