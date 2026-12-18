#!/usr/bin/env bash
# Usage: bash sign-apk.sh release|preview INPUT.apk OUTPUT.apk
# Build separately so neither Gradle nor its dependencies get access to the key.
set -euo pipefail
set +x
umask 077
fail() { printf '%s\n' "$*" >&2; exit 1; }
[[ $# == 3 ]] || fail "Usage: sign-apk.sh release|preview input.apk output.apk"
case "$1" in
  release) expected_id=com.pocketlink.host ;;
  preview) expected_id=com.pocketlink.host.preview ;;
  *) fail "Unknown APK variant" ;;
esac
src=$2
out=$3
[[ -f "$src" ]] || fail "APK missing"
[[ ! -e "$out" && ! -L "$out" ]] || fail "Choose a new output file"
root=$(cd "$(dirname "$0")" && pwd)
pin=$(cat "$root/signing-cert.sha256")
[[ "$pin" =~ ^[0-9a-f]{64}$ ]] || fail "Invalid certificate pin"

# The password is never passed on the command line.
if [[ -z "${ANDROID_SIGNING_KEYSTORE:-}" && "${OSTYPE:-}" == darwin* && -z "${CI:-}" ]]; then
  ANDROID_SIGNING_KEYSTORE="$HOME/.pocketlink/android-signing/pocketlink-release.p12"
  ANDROID_SIGNING_PASSWORD=$(/usr/bin/security find-generic-password -s "PocketLink Android Release" -a pocketlink -w)
fi
[[ -f "${ANDROID_SIGNING_KEYSTORE:-}" && -n "${ANDROID_SIGNING_PASSWORD:-}" ]] || fail "Missing PocketLink signing credentials"
password=$ANDROID_SIGNING_PASSWORD
unset ANDROID_SIGNING_PASSWORD
# Reject the wrong certificate before signing, as well as after signing.
cert=$(PL_PASS="$password" keytool -exportcert -alias pocketlink -keystore "$ANDROID_SIGNING_KEYSTORE" \
  -storetype PKCS12 -storepass:env PL_PASS | shasum -a 256 | awk '{print $1}')
[[ "$cert" == "$pin" ]] || fail "Wrong signing key: expected the pinned PocketLink certificate"
meta=$(aapt dump badging "$src")
pkg=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$meta")
[[ "$pkg" == "$expected_id" ]] || fail "Unexpected application ID"
if grep -q '^application-debuggable' <<<"$meta"; then fail "Refusing to sign a debuggable APK"; fi
zipalign -c 4 "$src" >/dev/null || fail "APK is not aligned"
mkdir -p "$(dirname "$out")"
scratch=$(mktemp -d "$(dirname "$out")/.pl-sign.XXXXXXXX")
trap 'rm -f "$scratch/signed.apk" "$scratch/signed.apk.idsig"; rmdir "$scratch"' EXIT
PL_PASS="$password" apksigner sign --ks "$ANDROID_SIGNING_KEYSTORE" --ks-type PKCS12 \
  --ks-key-alias pocketlink --ks-pass env:PL_PASS --key-pass env:PL_PASS \
  --v4-signing-enabled false --out "$scratch/signed.apk" "$src"
unset password
facts=$(apksigner verify --print-certs "$scratch/signed.apk")
actual=$(awk '/^Signer #[0-9]+ certificate SHA-256 digest:/ {print $NF}' <<<"$facts")
[[ "$actual" == "$pin" ]] || fail "Unexpected APK certificate"
mv "$scratch/signed.apk" "$out"
printf 'Signed %s (%s), SHA-256 certificate %s\n' "$out" "$pkg" "$actual"
