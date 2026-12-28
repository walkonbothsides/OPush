#!/bin/sh
set -eu

ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT HUP INT TERM

MODPATH=$TMP_DIR/module
mkdir -p "$MODPATH"
cp -R "$ROOT/magisk/." "$MODPATH/"
sed "s|^CONFIG_DIR=.*$|CONFIG_DIR=$TMP_DIR/config|" \
    "$ROOT/magisk/customize.sh" > "$TMP_DIR/customize.sh"

KSU=true
ui_print() { echo "$*"; }
abort() { echo "$*" >&2; exit 1; }

sed "s|/data/adb/modules/|$TMP_DIR/modules/|g" "$ROOT/magisk/check_zygisk.sh" > "$MODPATH/check_zygisk.sh"
magisk() { echo "value=$zygisk_enabled"; }
zygisk_enabled=0
if ( . "$TMP_DIR/customize.sh" ); then exit 1; fi
[ ! -e "$TMP_DIR/config" ]
zygisk_enabled=1
( . "$MODPATH/check_zygisk.sh" )
zygisk_enabled=0
provider="$TMP_DIR/modules/zygisksu"
mkdir -p "$provider"
touch "$provider/module.prop"
for flag in disable remove; do
  touch "$provider/$flag"
  if ( . "$MODPATH/check_zygisk.sh" ); then exit 1; fi
  rm "$provider/$flag"
done

. "$TMP_DIR/customize.sh"
[ "$MODE" = spoof ]
[ -z "$REPLACE" ]
[ -z "$(find "$MODPATH" -name .replace -print)" ]
cmp "$ROOT/magisk/defaults/app.conf" "$CONFIG_FILE"
cmp "$ROOT/magisk/defaults/device.conf" "$DEVICE_CONFIG_FILE"

printf 'profile=oplus\nspoof=off\ncom.example.client\n' > "$CONFIG_FILE"
printf 'ro.oplus.regionmark=TEST\n' > "$DEVICE_CONFIG_FILE"
cp "$CONFIG_FILE" "$TMP_DIR/app.before"
cp "$DEVICE_CONFIG_FILE" "$TMP_DIR/device.before"
. "$TMP_DIR/customize.sh"
cmp "$TMP_DIR/app.before" "$CONFIG_FILE"
cmp "$TMP_DIR/device.before" "$DEVICE_CONFIG_FILE"

# The real KernelSU entrypoint invokes the migration on an old installation,
# reuses the existing backup on repeat, and leaves device.conf intact.
cp "$ROOT/scripts/fixtures/legacy-app.conf" "$CONFIG_FILE"
cp "$CONFIG_FILE" "$TMP_DIR/legacy.before"
. "$TMP_DIR/customize.sh"
cmp "$TMP_DIR/legacy.before" "$CONFIG_FILE.legacy-default-v1.0.14.bak"
cmp "$TMP_DIR/device.before" "$DEVICE_CONFIG_FILE"
if grep -Eq '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' "$CONFIG_FILE"; then exit 1; fi
cp "$CONFIG_FILE" "$TMP_DIR/migrated.before"
. "$TMP_DIR/customize.sh"
cmp "$TMP_DIR/migrated.before" "$CONFIG_FILE"
cmp "$TMP_DIR/legacy.before" "$CONFIG_FILE.legacy-default-v1.0.14.bak"

echo 'KernelSU property-only installer tests passed'
