#!/system/bin/sh
# Migration of the exact legacy factory allowlist (v1.0.14 and older).
# Never treat a mixed or user-marked list as a factory default.
opush_migrate_legacy_app_rules() (
  cfg=$1
  [ -e "$cfg" ] || return 0
  if [ -L "$cfg" ] || [ ! -f "$cfg" ]; then
    ui_print "- OPush: 非普通配置文件，保留原有规则 / preserved non-regular config"
    return 0
  fi
  umask 077
  work=$(mktemp -d "${cfg%/*}/.opush-rules-migrate.XXXXXX") || return 1
  trap 'rm -rf "$work"' EXIT
  trap 'exit 1' HUP INT TERM
  cp "$cfg" "$work/original" || return 1
  chmod 600 "$work/original" || return 1
  # All non-comment, non-setting lines are considered rule candidates. A
  # deny/process/custom/unknown rule changes the digest and prevents migration.
  awk '{
    line=$0
    sub(/^[[:space:]]+/, "", line)
    sub(/[[:space:]]+$/, "", line)
    if (line != "" && substr(line,1,1) != "#" && index(line,"=") == 0) print line
  }' "$work/original" > "$work/rules" || return 1
  [ -s "$work/rules" ] || return 0

  # Explicit writes from the current APK/CLI carry this marker, even if the
  # selected packages happen to be the same as the old factory list.
  if awk '{
    line=tolower($0)
    if (line ~ /^[[:space:]]*rules_explicit[[:space:]]*=/) found=1
  } END { exit !found }' "$work/original"; then
    ui_print "- OPush: 保留用户编辑的目标应用；如有旧名单残留可自行调整 / preserved explicit rules"
    return 0
  fi
  if ! command -v sha256sum >/dev/null 2>&1; then
    ui_print "- OPush: 无法验证旧名单，已保留；请检查目标应用 / preserved unverified rules"
    return 0
  fi
  digest=$(sha256sum "$work/rules") || return 1
  digest=${digest%% *}
  # SHA256 of the 50 original package-only lines in their original order,
  # normalized to LF, from the v1.0.14 released defaults/app.conf.
  if [ "$digest" != 42a7cf863978b98a619b7e2ed00fce32b93c78991ee74089d97b049f747d24ca ] || \
    ! awk '{
      line=$0
      sub(/[[:space:]]+$/, "", line)
      if (line == "# OPush 伪装模块 default config") a=1
      if (line == "# Package list carried over from the MiPushZygisk compat list and pruned to") b=1
    } END { exit !(a && b) }' "$work/original"; then
    ui_print "- OPush: 保留已有或混合目标规则；请检查是否仍有旧默认应用 / preserved custom or mixed rules"
    return 0
  fi

  # Preserve all settings, comments and blank lines, including non-rule
  # settings added by users. Only remove the proven legacy rule lines.
  awk '{
    line=$0
    sub(/^[[:space:]]+/, "", line)
    sub(/[[:space:]]+$/, "", line)
    if (line == "" || substr(line,1,1) == "#" || index(line,"=") > 0) print $0
  }' "$work/original" > "$work/new" || return 1
  chmod 600 "$work/new" || return 1
  backup="$cfg.legacy-default-v1.0.14.bak"
  # Keep the original snapshot; never overwrite or follow a pre-existing
  # backup. A previous interrupted attempt can reuse its identical backup.
  if [ -e "$backup" ] || [ -L "$backup" ]; then
    if [ -L "$backup" ] || [ ! -f "$backup" ] || ! cmp -s "$work/original" "$backup"; then
      ui_print "- OPush: 备份已存在且不一致，保留旧配置 / preserved because backup differs"
      return 0
    fi
  elif ! ln "$work/original" "$backup"; then
    return 1
  fi
  # Do not overwrite a configuration edited while the installer was preparing
  # the migration. Rename the prepared file on the same filesystem atomically.
  if [ -L "$cfg" ] || [ ! -f "$cfg" ] || ! cmp -s "$work/original" "$cfg"; then
    ui_print "- OPush: 配置已变化，未迁移 / config changed, migration skipped"
    return 0
  fi
  mv -f "$work/new" "$cfg" || return 1
  ui_print "- OPush: 已备份并清除旧默认目标名单；原有设置保留 / removed backed-up legacy defaults"
  return 0
)
