#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT HUP INT TERM
ui_print() { printf '%s\n' "$*"; }
. "$ROOT/magisk/defaults/migrate_app_rules.sh"
legacy="$ROOT/scripts/fixtures/legacy-app.conf"
cfg="$TMP/app.conf"
backup="$cfg.legacy-default-v1.0.14.bak"

# Fresh installs have no package rules and keep official region recovery on.
if grep -Eq '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' "$ROOT/magisk/defaults/app.conf"; then
  exit 1
fi
cp "$ROOT/magisk/defaults/app.conf" "$cfg"
opush_migrate_legacy_app_rules "$cfg"
cmp "$cfg" "$ROOT/magisk/defaults/app.conf"
[ ! -e "$backup" ]

# The complete old factory list can be removed while preserving original
# settings, arbitrary non-rule metadata and comments.
cp "$legacy" "$cfg"
printf 'spoof=off\ncustom_setting=keep\n# custom note\n' >> "$cfg"
cp "$cfg" "$TMP/expected-backup"
opush_migrate_legacy_app_rules "$cfg"
cmp "$backup" "$TMP/expected-backup"
grep -Fx 'profile=oplus' "$cfg"
grep -Fx 'observe=false' "$cfg"
grep -Fx 'spoof=off' "$cfg"
grep -Fx 'custom_setting=keep' "$cfg"
grep -Fx '# custom note' "$cfg"
if grep -Eq '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' "$cfg"; then exit 1; fi
cp "$cfg" "$TMP/after"
opush_migrate_legacy_app_rules "$cfg"
cmp "$cfg" "$TMP/after"
cmp "$backup" "$TMP/expected-backup"

# An interrupted prior migration can reuse an identical backup safely.
cp "$TMP/expected-backup" "$cfg"
opush_migrate_legacy_app_rules "$cfg"
cmp "$cfg" "$TMP/after"
cmp "$backup" "$TMP/expected-backup"

# A changed/explicit/rule-mixed file is never overwritten, even with a
# previously existing backup. Use fresh subdirectories to test independently.
for kind in mixed process deny changed explicit header reordered; do
  mkdir "$TMP/$kind"
  target="$TMP/$kind/app.conf"
  cp "$legacy" "$target"
  case "$kind" in
    mixed) printf 'com.example.custom\n' >> "$target" ;;
    process) printf 'com.example.custom|com.example.custom:push\n' >> "$target" ;;
    deny) printf '%s\n' '-air.tv.douyu.android' >> "$target" ;;
    changed) sed -i '/^air\.tv\.douyu\.android$/d' "$target" ;;
    explicit) printf 'rules_explicit=true\n' >> "$target" ;;
    header) sed -i '/^# Package list carried over/d' "$target" ;;
    reordered) sed -i '/^air.tv.douyu.android$/d' "$target"; printf 'air.tv.douyu.android\n' >> "$target" ;;
  esac
  cp "$target" "$target.before"
  opush_migrate_legacy_app_rules "$target"
  cmp "$target" "$target.before"
  [ ! -e "$target.legacy-default-v1.0.14.bak" ]
done

# Never replace a different pre-existing backup.
mkdir "$TMP/conflict"
target="$TMP/conflict/app.conf"
cp "$legacy" "$target"
printf 'previous backup\n' > "$target.legacy-default-v1.0.14.bak"
opush_migrate_legacy_app_rules "$target"
cmp "$target" "$legacy"
grep -Fx 'previous backup' "$target.legacy-default-v1.0.14.bak"

# The CLI records explicit edits; its existing model/observe controls do not
# automatically insert default target rules.
mkdir "$TMP/cli"
cp "$ROOT/magisk/defaults/app.conf" "$TMP/cli/app.conf"
sed "s|^CONFIG_DIR=.*$|CONFIG_DIR=$TMP/cli|" "$ROOT/magisk/bin/mipushctl" > "$TMP/cli.sh"
sh "$TMP/cli.sh" enable com.example.explicit
grep -Fx 'rules_explicit=true' "$TMP/cli/app.conf"
grep -Fx 'com.example.explicit' "$TMP/cli/app.conf"
sh "$TMP/cli.sh" disable com.example.explicit
[ "$(grep -c '^rules_explicit=true$' "$TMP/cli/app.conf")" -eq 1 ]
grep -Fx -- '-com.example.explicit' "$TMP/cli/app.conf"

# Exercise Magisk's real on_install path, including its selective extraction
# of defaults/*, using only a synthetic ZIP and temporary config directory.
mkdir -p "$TMP/magisk-payload/zygisk" "$TMP/magisk-config" "$TMP/magisk-module" "$TMP/magisk-tmp"
cp -R "$ROOT/magisk/defaults" "$ROOT/magisk/bin" "$TMP/magisk-payload/"
printf 'test-only, never executed\n' > "$TMP/magisk-payload/zygisk/test.so"
(cd "$TMP/magisk-payload" && zip -q -r "$TMP/magisk.zip" defaults bin zygisk)
cp "$legacy" "$TMP/magisk-config/app.conf"
printf 'ro.oplus.regionmark=TEST\n' > "$TMP/magisk-config/device.conf"
sed "s|^CONFIG_DIR=.*$|CONFIG_DIR=$TMP/magisk-config|" \
    "$ROOT/magisk/install.sh" > "$TMP/magisk-install.sh"
(
  MODPATH="$TMP/magisk-module"
  TMPDIR="$TMP/magisk-tmp"
  ZIPFILE="$TMP/magisk.zip"
  . "$TMP/magisk-install.sh"
  on_install
  cmp "$legacy" "$CONFIG_FILE.legacy-default-v1.0.14.bak"
  grep -Fx 'ro.oplus.regionmark=TEST' "$DEVICE_CONFIG_FILE"
  if grep -Eq '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$' "$CONFIG_FILE"; then exit 1; fi
  cp "$CONFIG_FILE" "$TMP/magisk.after"
  on_install
  cmp "$CONFIG_FILE" "$TMP/magisk.after"
  cmp "$legacy" "$CONFIG_FILE.legacy-default-v1.0.14.bak"
)
echo 'Legacy rule migration, explicit CLI and Magisk entrypoint tests passed'
