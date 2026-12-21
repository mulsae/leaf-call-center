#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
set -euo pipefail
cd "$(dirname "$0")"

sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
: "${sdk:?Set ANDROID_SDK_ROOT to your Android SDK directory}"
: "${KOTLIN_HOME:?Set KOTLIN_HOME to the extracted Kotlin 2.0.21 compiler directory}"
tools="${LEAF_BUILD_TOOLS:-$sdk/build-tools/35.0.0}"
platform="$sdk/platforms/android-35/android.jar"
kotlin_stdlib="$KOTLIN_HOME/lib/kotlin-stdlib.jar"
for file in "$tools/aapt" "$tools/aapt2" "$tools/d8" "$tools/zipalign" "$tools/apksigner" "$platform"; do
    if [[ ! -e "$file" ]]; then
        printf 'Missing %s. Install Android Platform 35 and Build Tools 35.0.0.\n' "$file" >&2
        exit 1
    fi
done
for file in "$KOTLIN_HOME/bin/kotlinc" "$kotlin_stdlib" "$KOTLIN_HOME/license/LICENSE.txt" "$KOTLIN_HOME/license/NOTICE.txt"; do
    if [[ ! -f "$file" ]]; then
        printf 'Missing %s. Set KOTLIN_HOME to the standalone Kotlin compiler.\n' "$file" >&2
        exit 1
    fi
done
if [[ -n "${JAVA_HOME:-}" ]]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi

mkdir -p build dist .local
work="$(mktemp -d "$PWD/build/apk.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/gen" "$work/classes" "$work/dex"

"$tools/aapt2" compile --dir app/src/main/res -o "$work/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest app/src/main/AndroidManifest.xml \
    --java "$work/gen" -o "$work/unsigned.apk" "$work/resources.zip"

sources=()
while IFS= read -r -d '' file; do
    sources+=("$file")
done < <(find "$work/gen" -name '*.java' -print0)
javac --release 8 -encoding UTF-8 -Xlint:all -classpath "$platform" -d "$work/classes" "${sources[@]}"
"$KOTLIN_HOME/bin/kotlinc" app/src/main/kotlin -jvm-target 1.8 \
    -classpath "$platform:$work/classes" -d "$work/classes"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --lib "$platform" --min-api 29 --output "$work/dex" "$work/classes.jar" "$kotlin_stdlib"
zip -q -j "$work/unsigned.apk" "$work/dex/classes.dex"
mkdir -p "$work/licenses/META-INF"
cp "$KOTLIN_HOME/license/LICENSE.txt" "$work/licenses/META-INF/KOTLIN-LICENSE.txt"
cp "$KOTLIN_HOME/license/NOTICE.txt" "$work/licenses/META-INF/KOTLIN-NOTICE.txt"
cp licenses/LUCIDE-LICENSE.txt "$work/licenses/META-INF/LUCIDE-LICENSE.txt"
(cd "$work/licenses" && zip -q "$work/unsigned.apk" META-INF/{KOTLIN-LICENSE,KOTLIN-NOTICE,LUCIDE-LICENSE}.txt)
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
version="$("$tools/aapt" dump badging "$work/aligned.apk" | sed -nE "s/^package:.* versionName='([^']+)'.*/\1/p")"
if [[ ! "$version" =~ ^[0-9][A-Za-z0-9._-]*$ ]]; then
    printf 'APK has an invalid versionName.\n' >&2
    exit 1
fi

keystore="${LEAF_KEYSTORE:-.local/debug.p12}"
alias="${LEAF_KEY_ALIAS:-leaf-call-center}"
password="${LEAF_KEY_PASS_FILE:-}"
output="dist/leaf-call-center-v$version-debug.apk"
if [[ -n "${LEAF_KEYSTORE:-}" ]]; then
    : "${password:?Set LEAF_KEY_PASS_FILE to your keystore password file}"
    output="dist/leaf-call-center-v$version.apk"
    pass="file:$password"
else
    if [[ ! -f "$keystore" ]]; then
        (umask 077; keytool -genkeypair -storetype PKCS12 -keystore "$keystore" \
            -alias "$alias" -storepass android -keypass android -dname 'CN=Leaf Call Center Debug' \
            -keyalg RSA -keysize 2048 -validity 10000)
    fi
    pass="pass:android"
fi
"$tools/apksigner" sign --ks "$keystore" --ks-key-alias "$alias" --ks-pass "$pass" \
    --v4-signing-enabled false --out "$work/signed.apk" "$work/aligned.apk"
"$tools/apksigner" verify --verbose "$work/signed.apk"
mv "$work/signed.apk" "$output"
printf 'Built %s\n' "$output"
