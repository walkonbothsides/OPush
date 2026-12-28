# KernelSU sources this file after extracting the module and provides KSU=true.
# Magisk uses the dedicated installer loaded by update-binary. KernelSU needs an
# active metamodule before a system replacement can be requested.

[ -r "$MODPATH/check_zygisk.sh" ] || abort "! 缺少 Zygisk 检查脚本"
. "$MODPATH/check_zygisk.sh"

CONFIG_DIR=/data/adb/opush_zygisk
CONFIG_FILE=$CONFIG_DIR/app.conf
DEVICE_CONFIG_FILE=$CONFIG_DIR/device.conf
DEFAULT_CONFIG=$MODPATH/defaults/app.conf
DEFAULT_DEVICE_CONFIG=$MODPATH/defaults/device.conf
OPlusCut_TARGET=/product/app/split-XiaomiServiceFrameworkCN
OPlusCut_REPLACE_TARGET=/system/product/app/split-XiaomiServiceFrameworkCN
OPlusCut_STATE_FILE=$CONFIG_DIR/OPlusCut.state
PREVIOUS_OPlusCut_REPLACE=false
REPLACE=''

if [ -r "$MODPATH/OPlusCut_guard.sh" ]; then
  . "$MODPATH/OPlusCut_guard.sh"
  # Listen from the very first line: presses during the (UI-lagged)
  # extraction phase must be captured for the mode prompts.
  OPlusCut_start_listener
else
  OPlusCut_should_enable_with_state() { return 1; }
  OPlusCut_save_state() { return 1; }
  OPlusCut_has_kernelsu_metamodule() { return 1; }
  OPlusCut_has_replace_marker() { return 1; }
  OPlusCut_cleanup_nested_product() { return 0; }
  OPlusCut_mark_image_replace() { return 2; }
  # A missing optional helper must leave the property-only module in spoof mode.
  OPlusCut_choose_mode() { MIPUSH_SELECTED_MODE=spoof; }
  OPlusCut_systemui_shared_uid1000() { return 1; }
  OPlusCut_confirm() { return 1; }
  OPlusCut_write_spoof_state() { return 0; }
fi

# The picker sets MIPUSH_SELECTED_MODE globally: command substitution does
# not reliably capture function stdout in the KSU installer environment.
OPlusCut_choose_mode "$OPlusCut_STATE_FILE" "$CONFIG_FILE"
MODE=$MIPUSH_SELECTED_MODE
OPlusCut_WANTED=false
case "$MODE" in cut|both) OPlusCut_WANTED=true ;; esac

if [ "${KSU:-false}" = "true" ]; then
  if [ "$OPlusCut_WANTED" = true ] && ! OPlusCut_has_kernelsu_metamodule; then
    abort "! OPlusCut 需要已激活的 KernelSU 变形模块 / OPlusCut requires an active KernelSU metamodule. Install meta-overlayfs first, reboot and retry."
  fi

  if [ "$OPlusCut_WANTED" = true ]; then
    OPlusCut_cleanup_nested_product || \
      ui_print "- Warning: could not clean legacy nested product content"

    for previous_module_path in \
      "/data/adb/modules/opush_zygisk" \
      "/data/adb/modules_update/opush_zygisk"; do
      [ "$previous_module_path" = "${MODPATH:-}" ] && continue
      if OPlusCut_has_replace_marker "$previous_module_path"; then
        PREVIOUS_OPlusCut_REPLACE=true
        break
      fi
    done

    if ! OPlusCut_should_enable_with_state \
      "$OPlusCut_TARGET" "$OPlusCut_STATE_FILE" "$PREVIOUS_OPlusCut_REPLACE"; then
      ui_print "- OPlusCut 跳过: stock XMSF 路径/APK 不存在 / skipped: stock XMSF path unavailable"
      OPlusCut_WANTED=false
    elif OPlusCut_systemui_shared_uid1000; then
      # Safety gate: on ROMs where SystemUI shares uid 1000 with stock XMSF
      # (older MIUI/HyperOS ports), hiding the platform-signed stock package can
      # flip the shared user's seinfo and crash-loop SystemUI. Require explicit
      # consent; unattended installs skip OPlusCut instead.
      ui_print "! 警告: 此 ROM 的 SystemUI 与 stock XMSF 同在 uid 1000 共享用户 / WARNING: SystemUI shares the uid 1000 shared user."
      ui_print "! 隐藏 stock XMSF 可能翻转共享用户 seinfo 并导致 SystemUI 崩溃 / hiding stock XMSF may crash SystemUI."
      if OPlusCut_confirm 15; then
        ui_print "! 已按要求启用 OPlusCut; 若 SystemUI seinfo 翻转, 开机自愈将自动禁用 / enabled at your request; boot self-heal will auto-disable it."
      else
        ui_print "- 共享组安全门禁拦截, OPlusCut 已跳过 (伪装仍生效) / skipped by the shared-uid safety gate"
        OPlusCut_WANTED=false
      fi
    fi
  fi

  if [ "$OPlusCut_WANTED" = true ]; then
    # KernelSU normalizes system/product to product after processing REPLACE.
    # Declare the pre-normalization path to avoid product/product nesting.
    REPLACE="$OPlusCut_REPLACE_TARGET"
    rm -f "$MODPATH/system/product/app/split-XiaomiServiceFrameworkCN/.replace" \
      "$MODPATH/product/app/split-XiaomiServiceFrameworkCN/.replace"
    OPlusCut_mark_image_replace && OPlusCut_mark_status=0 || OPlusCut_mark_status=$?
    if [ "$OPlusCut_mark_status" -eq 2 ]; then
      ui_print "- OPlusCut: in-place metamodule detected; REPLACE marker is applied by the metamodule installer"
    elif [ "$OPlusCut_mark_status" -ne 0 ]; then
      abort "! OPlusCut could not mark the meta-overlayfs image replacement target"
    fi
    OPlusCut_save_state "$OPlusCut_STATE_FILE" enabled || \
      ui_print "- Warning: could not persist OPlusCut enabled state"
    ui_print "- OPlusCut 已启用 / enabled: $OPlusCut_TARGET"
  else
    REPLACE=''
    OPlusCut_save_state "$OPlusCut_STATE_FILE" disabled || \
      ui_print "- Warning: could not persist OPlusCut disabled state"
    rm -rf "$MODPATH/system/product/app/split-XiaomiServiceFrameworkCN"
    rm -f "$MODPATH/product/app/split-XiaomiServiceFrameworkCN/.replace"
    rmdir "$MODPATH/system/product/app" "$MODPATH/system/product" "$MODPATH/system" \
      "$MODPATH/product/app" "$MODPATH/product" 2>/dev/null || true
    [ "$MODE" = spoof ] && ui_print "- 只伪装模式: stock XMSF 未改动 / spoof-only: stock XMSF untouched"
  fi
fi

mkdir -p "$CONFIG_DIR"
chmod 700 "$CONFIG_DIR"

if [ ! -f "$CONFIG_FILE" ] && [ -f "$DEFAULT_CONFIG" ]; then
  cp "$DEFAULT_CONFIG" "$CONFIG_FILE"
  chmod 600 "$CONFIG_FILE"
fi

if [ ! -f "$DEVICE_CONFIG_FILE" ] && [ -f "$DEFAULT_DEVICE_CONFIG" ]; then
  cp "$DEFAULT_DEVICE_CONFIG" "$DEVICE_CONFIG_FILE"
  chmod 600 "$DEVICE_CONFIG_FILE"
fi

if [ -r "$MODPATH/defaults/migrate_app_rules.sh" ]; then
  . "$MODPATH/defaults/migrate_app_rules.sh"
  opush_migrate_legacy_app_rules "$CONFIG_FILE" || \
    ui_print "- OPush: 旧名单迁移失败，原配置保留；请检查目标应用 / migration failed, existing rules preserved"
fi

# Spoof master switch follows the selected mode; cut-only disables spoofing.
case "$MODE" in
  cut) OPlusCut_write_spoof_state "$CONFIG_FILE" off || \
    ui_print "- Warning: could not persist spoof=off" ;;
  *) OPlusCut_write_spoof_state "$CONFIG_FILE" on || \
    ui_print "- Warning: could not persist spoof=on" ;;
esac
