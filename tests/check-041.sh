#!/data/data/com.termux/files/usr/bin/sh
set -eu
cd "$(dirname "$0")/.."
sh build.sh
mkdir -p build/check041-classes build/check041-dex
javac --release 8 -encoding UTF-8 -classpath tools/android.jar:build/classes -d build/check041-classes tests/DeviceSongIdentityCheck.java tests/DeviceLibraryCheck.java tests/DevicePlaybackRecoveryCheck.java tests/DeviceDataCheck.java tests/DeviceFavoritesCheck.java tests/DeviceQueueReorderCheck.java tests/DeviceVisualSettingsCheck.java tests/DeviceArtPreview.java tests/UsbExclusiveCheck.java
jar cf build/check041-tests.jar -C build/check041-classes .
[ ! -f build/check041-dex/classes.dex ] || chmod 600 build/check041-dex/classes.dex
java -Xmx512m -cp tools/r8.jar com.android.tools.r8.D8 --lib tools/android.jar --min-api 26 --output build/check041-dex build/classes.jar build/check041-tests.jar
chmod 400 build/check041-dex/classes.dex
for gmusic_check in DeviceSongIdentityCheck DeviceLibraryCheck DevicePlaybackRecoveryCheck DeviceDataCheck DeviceFavoritesCheck DeviceQueueReorderCheck DeviceVisualSettingsCheck UsbExclusiveCheck; do
 CLASSPATH="$PWD/build/check041-dex/classes.dex" /system/bin/app_process /system/bin cn.pulse.player."$gmusic_check" "$PWD/build/check041-results"
done
python3 tests/static-package-check.py
