#!/data/data/com.termux/files/usr/bin/sh
set -eu
cd "$(dirname "$0")"
gmusic_tools="${GMUSIC_TOOLS_DIR:-tools}"
if [ ! -f "$gmusic_tools/android.jar" ] && [ -f "/data/data/com.termux/files/home/pulse-player/tools/android.jar" ]; then
 gmusic_tools="/data/data/com.termux/files/home/pulse-player/tools"
fi
gmusic_keystore="tools/pulse.keystore"
for cand_ks in "$HOME/.local/share/gmusic-signing/pulse.keystore" "/data/data/com.termux/files/home/.local/share/gmusic-signing/pulse.keystore" "$gmusic_tools/pulse.keystore"; do
 if [ ! -f "$gmusic_keystore" ] && [ -f "$cand_ks" ]; then
  gmusic_keystore="$cand_ks"
 fi
done
if [ ! -f "$gmusic_keystore" ]; then
 echo '缺少原签名文件，已停止构建，避免生成无法覆盖更新的安装包。' >&2
 exit 1
fi
gmusic_password_file="${GMUSIC_SIGNING_PASSWORD_FILE:-tools/signing-password}"
if [ -z "${GMUSIC_SIGNING_PASSWORD_FILE:-}" ]; then
 for cand_pw in "$HOME/.local/share/gmusic-signing/signing-password" "/data/data/com.termux/files/home/.local/share/gmusic-signing/signing-password" "$gmusic_tools/signing-password"; do
  if [ ! -f "$gmusic_password_file" ] && [ -f "$cand_pw" ]; then
   gmusic_password_file="$cand_pw"
  fi
 done
fi
if [ ! -r "$gmusic_password_file" ]; then
 echo '缺少本地签名密码文件。请配置 tools/signing-password 或 GMUSIC_SIGNING_PASSWORD_FILE，勿将密码提交到仓库。' >&2
 exit 1
fi
gmusic_expected_cert=$(cat signing-certificate.sha256)
gmusic_actual_cert=$(keytool -exportcert -keystore "$gmusic_keystore" -storepass:file "$gmusic_password_file" -alias pulse | sha256sum | cut -d ' ' -f 1)
if [ "$gmusic_actual_cert" != "$gmusic_expected_cert" ]; then
 echo '签名与已发布版本不一致，已停止构建。请恢复原签名文件。' >&2
 exit 1
fi
mkdir -p build/generated build/classes build/dex build/native/lib/arm64-v8a
rm -f build/classes/cn/pulse/player/*.class build/native/lib/arm64-v8a/libgmusic_uac.so
gmusic_jni_inc="/usr/lib/jvm/java-21-openjdk-arm64/include"
if [ ! -d "$gmusic_jni_inc" ]; then
 gmusic_javac_bin=$(readlink -f "$(command -v javac)")
 gmusic_jni_inc="$(dirname "$(dirname "$gmusic_javac_bin")")/include"
fi
if [ -x /usr/bin/gcc ]; then
 gmusic_cc_inc=$(/usr/bin/gcc -print-file-name=include)
 /usr/bin/gcc -shared -fPIC -O2 -Wall -mno-outline-atomics -ffreestanding -nostdinc -isystem "$gmusic_cc_inc" -Ijni -I"$gmusic_jni_inc" -I"$gmusic_jni_inc/linux" -nostdlib -Wl,-soname,libgmusic_uac.so -Wl,--no-undefined -Wl,-z,max-page-size=16384 -o build/native/lib/arm64-v8a/libgmusic_uac.so jni/gmusic_uac.c /system/lib64/libc.so /system/lib64/libdl.so
else
 gmusic_cc_inc=$(clang -print-file-name=include)
 clang -shared -fPIC -O2 -Wall -mno-outline-atomics -ffreestanding -nostdinc -isystem "$gmusic_cc_inc" -Ijni -I"$gmusic_jni_inc" -I"$gmusic_jni_inc/linux" -nostdlib -Wl,-soname,libgmusic_uac.so -Wl,--no-undefined -Wl,-z,max-page-size=16384 -o build/native/lib/arm64-v8a/libgmusic_uac.so jni/gmusic_uac.c /system/lib64/libc.so /system/lib64/libdl.so
fi
aapt2 compile --dir res -o build/res.zip
aapt2 link -I "$gmusic_tools/android-res.jar" --manifest AndroidManifest.xml --java build/generated -o build/resources.apk build/res.zip
javac --release 8 -encoding UTF-8 -classpath "$gmusic_tools/android.jar" -d build/classes src/cn/pulse/player/*.java build/generated/cn/pulse/player/R.java
jar cf build/classes.jar -C build/classes .
java -Xmx512m -cp "$gmusic_tools/r8.jar" com.android.tools.r8.D8 --lib "$gmusic_tools/android.jar" --min-api 26 --output build/dex build/classes.jar
cp build/resources.apk build/unsigned.apk
jar uf build/unsigned.apk -C build/dex classes.dex
jar uf0 build/unsigned.apk -C build/native lib
zipalign -f -p 4 build/unsigned.apk build/aligned.apk
gmusic_version=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' AndroidManifest.xml | head -n 1)
apksigner sign --ks "$gmusic_keystore" --ks-pass "file:$gmusic_password_file" --out "build/G-music-${gmusic_version}.apk" build/aligned.apk
apksigner verify --verbose "build/G-music-${gmusic_version}.apk"
