#!/data/data/com.termux/files/usr/bin/sh
set -eu
cd "$(dirname "$0")/.."
gmusic_tools="${GMUSIC_TOOLS_DIR:-tools}"
if [ ! -f "$gmusic_tools/android.jar" ] && [ -f "/data/data/com.termux/files/home/pulse-player/tools/android.jar" ]; then
 gmusic_tools="/data/data/com.termux/files/home/pulse-player/tools"
fi
sh build.sh
mkdir -p build/check046-classes build/check046-dex build/check046-results
javac --release 8 -encoding UTF-8 -classpath "$gmusic_tools/android.jar:build/classes" -d build/check046-classes tests/DeviceSongIdentityCheck.java tests/DeviceLibraryCheck.java tests/DevicePlaybackRecoveryCheck.java tests/DeviceDataCheck.java tests/DeviceFavoritesCheck.java tests/DeviceQueueReorderCheck.java tests/DeviceVisualSettingsCheck.java tests/DeviceStaticThemeCheck.java tests/DeviceArtPreview.java tests/UsbExclusiveCheck.java
jar cf build/check046-tests.jar -C build/check046-classes .
[ ! -f build/check046-dex/classes.dex ] || chmod 600 build/check046-dex/classes.dex
java -Xmx512m -cp "$gmusic_tools/r8.jar" com.android.tools.r8.D8 --lib "$gmusic_tools/android.jar" --min-api 26 --output build/check046-dex build/classes.jar build/check046-tests.jar
chmod 400 build/check046-dex/classes.dex
for gmusic_check in DeviceSongIdentityCheck DeviceLibraryCheck DevicePlaybackRecoveryCheck DeviceDataCheck DeviceFavoritesCheck DeviceQueueReorderCheck DeviceVisualSettingsCheck DeviceStaticThemeCheck UsbExclusiveCheck; do
 CLASSPATH="$PWD/build/check046-dex/classes.dex" /system/bin/app_process /system/bin cn.pulse.player."$gmusic_check" "$PWD/build/check046-results"
done
python3 tests/static-package-check.py
