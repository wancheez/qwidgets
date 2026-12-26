#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
json=${JSON_JAR:-build/tools/json-20240303.jar}
tools=${B216_BUILD_TOOLS:-build/tools/android-14}
platform=${ANDROID_JAR:-build/tools/android-34/android.jar}
mkdir -p build/tests
javac --release 11 -cp "$json:$platform" -d build/tests \
    app/src/main/java/ru/wancheez/b216widgets/{ClusterMediaFilter,StableRelease,CardLayout,WidgetCatalog,WidgetSpec,WiperState,ClimatePreset,ClimateApply,ClimatePlatform,CabinReading,VehicleReadings,ClimateTheme,Navigation,MediaPackages,MusicOptions,SourceChoice,CoverTransition,Autoplay,SkipPress,WeatherForecast,WeatherCities,StockWeatherData}.java \
    tests/{ClusterMediaTest,VehicleReadingsTest,StableReleaseTest,CardLayoutTest,WidgetCatalogTest,ClimatePresetTest,ClimatePlatformTest,ClimateThemeTest,NavigationTest,MediaPackagesTest,StockMusicTest,AutoplayTest,StockWeatherTest}.java
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.StableReleaseTest
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.ClusterMediaTest
java -cp "build/tests:$json" ru.wancheez.b216widgets.CardLayoutTest
java -ea -cp "build/tests:$json" ru.wancheez.b216widgets.WidgetCatalogTest
java -ea -cp build/tests ru.wancheez.b216widgets.VehicleReadingsTest
java -ea -cp build/tests ru.wancheez.b216widgets.ClimatePresetTest
java -ea -cp build/tests ru.wancheez.b216widgets.ClimatePlatformTest
java -cp build/tests ru.wancheez.b216widgets.MediaPackagesTest
java -ea -cp build/tests ru.wancheez.b216widgets.AutoplayTest
java -ea -cp build/tests ru.wancheez.b216widgets.StockMusicTest
java -ea -cp build/tests ru.wancheez.b216widgets.NavigationTest
java -ea -cp "build/tests:$platform" ru.wancheez.b216widgets.ClimateThemeTest
"$tools/dexdump" -d Q05-B216-dump/dump/apk/com.wt.airconditioner/WT_AirConditioner.apk |
    python3 tests/check_native_contract.py /dev/stdin
"$tools/dexdump" -d Q05-B216-dump/dump/apk/com.wt.vehiclecenter/WT_VehicleCenter8676.apk |
    awk '/Class #/{header=$0} /Class descriptor/{print header; show=($0 ~ /com\/wt\/vehiclecenter\/|com\/openos\/virtualcar\/|androidx\/lifecycle\//)} show' |
    python3 tests/check_vehicle_contract.py /dev/stdin
java -ea -cp "build/tests:$json:$platform" ru.wancheez.b216widgets.StockWeatherTest
unzip -p Q05-B216-dump/dump/apk/com.tinnove.launcher/WT_NewLauncher.apk classes3.dex > build/tests/launcher.dex
unzip -p Q05-B216-dump/dump/apk/com.tinnove.launcher/WT_NewLauncher.apk classes4.dex > build/tests/navigation.dex
unzip -p Q05-B216-dump/dump/apk/com.tinnove.launcher/WT_NewLauncher.apk classes.dex > build/tests/compat.dex
"$tools/dexdump" build/tests/compat.dex build/tests/launcher.dex build/tests/navigation.dex | python3 tests/check_launcher_contract.py

service=Q05-B216-dump/Music-B216/WT_SystemService.apk
if [[ -f "$service" ]]; then
    unzip -p "$service" classes2.dex > build/tests/cluster.dex
    "$tools/dexdump" build/tests/cluster.dex | python3 tests/check_cluster_contract.py
else
    echo "Skipping cluster DEX check (missing $service)"
fi

# Both the launcher and the B216 theme package must expose the weather card base layer.
for apk in Q05-B216-dump/dump/apk/{com.tinnove.launcher/WT_NewLauncher,com.autopai.theme.restheme/WT_ThemeResourcesTheme}.apk; do
    resources=$("$tools/aapt" dump resources "$apk")
    for entry in drawable/weather_no_data_bg; do
        [[ "$resources" == *":$entry:"* ]] || { echo "Missing $entry in $apk" >&2; exit 1; }
    done
done
echo "B216 launcher and theme card resources passed"
