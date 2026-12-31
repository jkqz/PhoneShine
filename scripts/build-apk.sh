#!/bin/bash
# Builds dist/PhoneShine.apk without the Android SDK. Needs: JDK 17+, aapt2, zipalign, apksigner (apt packages
# aapt, zipalign, apksigner) and the jars below in $LIBS. Run scripts/build-vpk.sh first: the APK carries the VPK.
set -e; cd "$(dirname "$0")/.."
LIBS=${LIBS:-$HOME/.cache/phoneshine}; B=build/host; mkdir -p "$LIBS" dist; rm -rf $B; mkdir -p $B/{gen,classes,dex,assets}
unset _JAVA_OPTIONS
get() { [ -s "$LIBS/$1" ] || { curl -fL -o "$LIBS/$1.part" "$2" && mv "$LIBS/$1.part" "$LIBS/$1"; }; }
M=https://repo1.maven.org/maven2
get android.jar $M/org/robolectric/android-all/16-robolectric-13921718-2/android-all-16-robolectric-13921718-2.jar
get r8.jar https://storage.googleapis.com/r8-releases/raw/8.13.17/r8.jar
get zxing.jar $M/com/google/zxing/core/3.5.3/core-3.5.3.jar
for a in api provider aidl shared; do get shizuku-$a.aar $M/dev/rikka/shizuku/$a/13.1.5/$a-13.1.5.aar
  unzip -qp "$LIBS/shizuku-$a.aar" classes.jar > $B/shizuku-$a.jar; done
FRAMEWORK=${FRAMEWORK:-/usr/share/android-framework-res/framework-res.apk} # apt package android-framework-res
VERSION=$(cat VERSION); CODE=$(cat VERSION_CODE)
cp dist/PhoneShine.vpk $B/assets/
aapt2 compile --dir host/res -o $B/res.zip
aapt2 link -o $B/base.apk -I "$FRAMEWORK" --manifest host/AndroidManifest.xml --java $B/gen --custom-package phoneshine.app \
  --min-sdk-version 29 --target-sdk-version 34 --version-code $CODE --version-name $VERSION -A $B/assets -0 vpk $B/res.zip
printf 'package phoneshine.app;\nfinal class BuildInfo { static final int CODE = %s; }\n' $CODE > $B/gen/BuildInfo.java
CP="$LIBS/android.jar:$LIBS/zxing.jar:$(ls $B/shizuku-*.jar | tr '\n' ':')"
# android.jar has only android.* classes; java.* comes from the JDK's Java 8 signatures.
javac -nowarn --release 8 -cp "$CP" -d $B/classes $(find host/core host/app $B/gen -name '*.java') 2>&1 | grep -vE 'Picked up|^warning|^[0-9]+ warning|^Note' || true
printf -- '-keep class phoneshine.app.** { *; }\n-keep class rikka.** { *; }\n-keep class moe.shizuku.** { *; }\n-keep class androidx.** { *; }\n-dontwarn **\n-dontobfuscate\n' > $B/rules.pro
java -cp "$LIBS/r8.jar" com.android.tools.r8.R8 --release --min-api 29 --lib "$LIBS/android.jar" --lib "$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")" --pg-conf $B/rules.pro --output $B/dex \
  $(find $B/classes -name '*.class') "$LIBS/zxing.jar" $B/shizuku-*.jar 2>&1 | grep -vE 'Picked up' || true
(cd $B/dex && zip -q ../base.apk classes*.dex)
zipalign -f -p 4 $B/base.apk $B/aligned.apk
KEY=${KEYSTORE:-$HOME/.cache/phoneshine/debug.keystore}
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass phoneshine -alias phoneshine -keyalg RSA -keysize 3072 -validity 20000 -dname CN=PhoneShine 2>/dev/null
apksigner sign --ks "$KEY" --ks-pass pass:${KEYPASS:-phoneshine} --out dist/PhoneShine.apk $B/aligned.apk
rm -f dist/PhoneShine.apk.idsig
apksigner verify --min-sdk-version 29 dist/PhoneShine.apk && ls -l dist/PhoneShine.apk
