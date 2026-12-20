#!/usr/bin/env bash
# Inspect a locally signed APK. No signing keys are required on the runner.
set -euo pipefail
export LC_ALL=C
fail() { echo "verify-release: $*" >&2; exit 1; }
[[ $# == 3 ]] || fail 'usage: verify-release.sh vX.Y.Z EXPECTED_SHA256 ASSET_DIR (from project root)'
tag=$1
hash=${2,,}
[[ $tag =~ ^v(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] || fail 'invalid tag'
[[ $hash =~ ^[a-f0-9]{64}$ ]] || fail 'invalid SHA-256'
version=${tag#v}
name="FluxDown-Bridge-$version"
apk="$3/$name.apk"
sums="$3/$name-SHA256SUMS.txt"
tools="${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Android SDK required}}/build-tools/37.0.0"
code=$(awk '$1 == "versionCode" {print $2}' app/build.gradle)
[[ $code =~ ^[1-9][0-9]*$ ]] || fail 'cannot determine versionCode'
[[ $(awk '$1 == "versionName" {print $2}' app/build.gradle) == "\"$version\"" ]] || fail 'tag differs from versionName'
printf '%s  %s.apk\n' "$hash" "$name" | cmp -s - "$sums" || fail 'unexpected checksum file'
[[ $(sha256sum -- "$apk" | cut -d' ' -f1) == "$hash" ]] || fail 'APK digest mismatch'

cert=035566fd7e2cd0dd3fa707ba347c79f2b0509c8a622f6cfc97f27640ce816996
signers=$("$tools/apksigner" verify --verbose --print-certs "$apk")
grep -Fxq 'Verified using v2 scheme (APK Signature Scheme v2): true' <<<"$signers" || fail 'APK v2 signature missing'
[[ $(awk '/certificate SHA-256 digest:/ && !/Source Stamp/ {print $NF}' <<<"$signers") == "$cert" ]] || fail 'unexpected signing certificate'
badging=$("$tools/aapt2" dump badging "$apk")
expected="package: name='com.galbrena.fluxdownbridge' versionCode='$code' versionName='$version'"
[[ $badging == "$expected"* ]] || fail 'unexpected package or version'
if grep -q '^application-debuggable' <<<"$badging"; then fail 'debuggable APK'; fi
printf 'Verified %s (versionCode %s)\n' "$name" "$code"
