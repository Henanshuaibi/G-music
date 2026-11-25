#!/data/data/com.termux/files/usr/bin/sh
set -eu
cd "$(dirname "$0")/.."
sh build.sh
mkdir -p build/check034-classes build/check034-dex
javac --release 8 -encoding UTF-8 -classpath tools/android.jar:build/classes -d build/check034-classes tests/DeviceSongIdentityCheck.java tests/DeviceLibraryCheck.java tests/DevicePlaybackRecoveryCheck.java tests/DeviceDataCheck.java tests/DeviceFavoritesCheck.java tests/DeviceQueueReorderCheck.java tests/DeviceVisualSettingsCheck.java tests/DeviceArtPreview.java tests/UsbExclusiveCheck.java
jar cf build/check034-tests.jar -C build/check034-classes .
[ ! -f build/check034-dex/classes.dex ] || chmod 600 build/check034-dex/classes.dex
java -Xmx512m -cp tools/r8.jar com.android.tools.r8.D8 --lib tools/android.jar --min-api 26 --output build/check034-dex build/classes.jar build/check034-tests.jar
chmod 400 build/check034-dex/classes.dex
for gmusic_check in DeviceSongIdentityCheck DeviceLibraryCheck DevicePlaybackRecoveryCheck DeviceDataCheck DeviceFavoritesCheck DeviceQueueReorderCheck DeviceVisualSettingsCheck UsbExclusiveCheck; do
 CLASSPATH="$PWD/build/check034-dex/classes.dex" /system/bin/app_process /system/bin cn.pulse.player."$gmusic_check" "$PWD/build/check034-results"
done
python3 tests/static-package-check.py
