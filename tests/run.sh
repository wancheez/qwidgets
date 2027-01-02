#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
json=${JSON_JAR:-build/tools/json-20240303.jar}
tools=${B216_BUILD_TOOLS:-build/tools/android-14}
platform=${ANDROID_JAR:-build/tools/android-34/android.jar}
xposed=${XPOSED_API:-build/tools/api-82.jar}
mkdir -p build/tests
javac --release 11 -encoding UTF-8 -cp "$json:$platform:$xposed" -d build/tests \
    app/src/main/java/ru/wancheez/b216widgets/*.java tests/*.java
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.StableReleaseTest
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.ClusterMediaTest
java -cp "build/tests:$json" ru.wancheez.b216widgets.CardLayoutTest
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.WidgetCatalogTest
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.WidgetEditorTest
java -ea -cp "build/tests:$json:$platform" ru.wancheez.b216widgets.SystemMetricsTest
java -ea -cp build/tests ru.wancheez.b216widgets.VehicleReadingsTest
java -ea -cp build/tests ru.wancheez.b216widgets.ClimatePresetTest
java -ea -cp build/tests ru.wancheez.b216widgets.ClimatePlatformTest
java -cp build/tests ru.wancheez.b216widgets.MediaPackagesTest
java -ea -cp build/tests ru.wancheez.b216widgets.AutoplayTest
java -ea -cp build/tests ru.wancheez.b216widgets.StockMusicTest
java -ea -cp build/tests ru.wancheez.b216widgets.NavigationTest
java -ea -cp "build/tests:$platform" ru.wancheez.b216widgets.ClimateThemeTest
java -ea -cp "build/tests:$json:$platform" ru.wancheez.b216widgets.StockWeatherTest

check_resources() {
    local apk=$1 entry resources
    shift
    resources=$("$tools/aapt" dump resources "$apk")
    for entry in "$@"; do
        [[ "$resources" == *":$entry:"* ]] || { echo "Missing $entry in $apk" >&2; exit 1; }
    done
}

# Limit the disassembly held in memory by the native callback checks.
dump_classes() {
    "$tools/dexdump" -d "$1" | LC_ALL=C awk -v pattern="$2" '
        /^Class #/ { header=$0; show=0 }
        /^  Class descriptor/ { show=($0 ~ pattern); if (show) print header }
        show'
}

check_firmware() {
    local dir=$1 service=$2
    local launcher="$dir/com.tinnove.launcher/WT_NewLauncher.apk"
    local climate="$dir/com.wt.airconditioner/WT_AirConditioner.apk"
    local vehicle="$dir/com.wt.vehiclecenter/WT_VehicleCenter8676.apk"
    local apks=("$launcher" "$climate" "$vehicle") hashes=()
    local apk bluetooth
    echo "Checking $dir"
    if [[ -f "$service" ]]; then apks+=("$service"); fi
    for apk in "${apks[@]}"; do
        hashes+=("$(sha256sum "$apk" | cut -d' ' -f1)")
    done
    bluetooth=$(java -ea -cp "build/tests:$platform:$xposed" ru.wancheez.b216widgets.FirmwareTest "${hashes[@]}")

    # Read all DEX files directly from each APK. Class placement can change across builds.
    "$tools/dexdump" "$launcher" | python3 tests/check_launcher_contract.py "$bluetooth"
    dump_classes "$climate" 'com/wt/airconditioner/|com/openos/skin/' |
        python3 tests/check_native_contract.py /dev/stdin
    dump_classes "$vehicle" 'com/wt/vehiclecenter/|com/openos/virtualcar/|androidx/lifecycle/' |
        python3 tests/check_vehicle_contract.py /dev/stdin
    if [[ -f "$service" ]]; then
        "$tools/dexdump" "$service" | python3 tests/check_cluster_contract.py
    else
        echo "Skipping cluster DEX check (missing $service)"
    fi

    check_resources "$launcher" drawable/weather_no_data_bg dimen/card_width dimen/card_height dimen/card_background_radius
    check_resources "$dir/com.autopai.theme.restheme/WT_ThemeResourcesTheme.apk" drawable/weather_no_data_bg
    check_resources "$climate" drawable/icon_seat_heat_3 drawable/icon_seat_vent_3 \
        drawable/icon_in_cycle_normal drawable/icon_rear_defrost_normal
    check_resources "$vehicle" drawable/ic_cockpit_wiper_normal
    echo "B216 card resources passed"
}

original=Q05-B216-dump/dump/apk
ota=Q05-B216-dump/B216-Update-20270101-152618-500/dump/apk
for dir in "$original" "$ota"; do
    if [[ ! -d "$dir" ]]; then
        echo "Skipping missing dump $dir"
        continue
    fi
    service="$dir/com.tinnove.systemservice/WT_SystemService.apk"
    if [[ "$dir" == "$original" ]]; then service=Q05-B216-dump/Music-B216/WT_SystemService.apk; fi
    check_firmware "$dir" "$service"
done
[[ -d "$original" || -d "$ota" ]] || { echo "No B216 dumps found" >&2; exit 1; }
