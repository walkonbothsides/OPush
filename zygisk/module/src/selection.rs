use crate::config::{self, Profile, ProviderMode};

/// Determine whether this process is requesting an eligible hook before
/// reading the package inventory. The provider gate is always applied next.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum HookRequest {
    Skip(&'static str),
    HeytapRegion,
    Profile { profile: Profile, observe: bool },
}

pub fn requested_hook(content: Option<&str>, package_name: &str, process_name: &str) -> HookRequest {
    if !content.map(config::parse_spoof_enabled).unwrap_or(true) {
        return HookRequest::Skip("spoof_off");
    }
    if package_name == config::HEYTAP_MCS_PACKAGE_NAME {
        return HookRequest::HeytapRegion;
    }
    if package_name == config::MCS_PACKAGE_NAME {
        return HookRequest::Skip("opush_marker");
    }
    let Some(content) = content else {
        return HookRequest::Skip("no_rules");
    };
    if !resolve_rule(content, package_name, process_name) {
        return HookRequest::Skip("rule_not_selected");
    }
    if pristine_legacy_default(content) {
        return HookRequest::Skip("legacy_default_rules");
    }
    HookRequest::Profile {
        profile: config::parse_profile(content),
        observe: config::parse_observe_enabled(content),
    }
}

/// The two modes are exclusive. Only a valid inventory containing OPush
/// enables ordinary configured profiles; only HeyTap without OPush enables
/// the isolated region hook. Never infer absence from a failed inventory.
pub fn gate_hook(request: HookRequest, mode: ProviderMode) -> HookRequest {
    match (request, mode) {
        (HookRequest::Skip(reason), _) => HookRequest::Skip(reason),
        (_, ProviderMode::Unknown) => HookRequest::Skip("package_inventory_invalid"),
        (HookRequest::HeytapRegion, ProviderMode::OfficialHeytap) => request,
        (HookRequest::HeytapRegion, _) => HookRequest::Skip("heytap_not_selected"),
        (HookRequest::Profile { .. }, ProviderMode::Opush) => request,
        (HookRequest::Profile { .. }, _) => HookRequest::Skip("opush_not_selected"),
    }
}

/// The installer migrates this exact inherited list, but a failed or deferred
/// migration must not make it silently active in OPush mode. The old file is
/// a comparison fixture only; it is never used as an allowlist.
fn pristine_legacy_default(content: &str) -> bool {
    const LEGACY: &str = include_str!("../../scripts/fixtures/legacy-app.conf");
    let mut header = false;
    let mut provenance = false;
    for line in content.lines() {
        let line = line.trim_end();
        if line == "# OPush 伪装模块 default config" {
            header = true;
        }
        if line == "# Package list carried over from the MiPushZygisk compat list and pruned to" {
            provenance = true;
        }
        if let Some((key, _)) = line.split_once('=') {
            if key.trim().eq_ignore_ascii_case("rules_explicit") {
                return false;
            }
        }
    }
    fn rules(text: &str) -> impl Iterator<Item = &str> {
        text.lines().map(str::trim).filter(|line| {
            !line.is_empty() && !line.starts_with('#') && !line.contains('=')
        })
    }
    header && provenance && rules(content).eq(rules(LEGACY))
}

fn is_setting_line(line: &str) -> bool {
    let Some((key, _)) = line.split_once('=') else {
        return false;
    };
    matches!(
        key.trim().to_ascii_lowercase().as_str(),
        "profile" | "observe" | "spoof" | "auto_scan" | "rules_explicit"
    )
}

fn resolve_rule(content: &str, package_name: &str, process_name: &str) -> bool {
    if !crate::config::is_managed_package(package_name) {
        return false;
    }
    let mut package_allow = false;
    let mut package_deny = false;
    let mut process_allow = false;
    let mut process_deny = false;
    for line in content.lines() {
        let line = line.trim();
        if line.is_empty() || line.starts_with('#') || is_setting_line(line) {
            continue;
        }
        let denied = line.strip_prefix('-');
        let line = denied.unwrap_or(line);
        let matched = matches_line(line, package_name, process_name);
        if !matched {
            continue;
        }
        if line.contains('|') {
            if denied.is_some() {
                process_deny = true;
            } else {
                process_allow = true;
            }
        } else if denied.is_some() {
            package_deny = true;
        } else {
            package_allow = true;
        }
    }
    if process_deny || package_deny {
        return false;
    }
    process_allow || package_allow
}

fn matches_line(line: &str, package_name: &str, process_name: &str) -> bool {
    if !crate::config::is_managed_package(package_name) {
        return false;
    }

    let line = line.trim();
    if line.is_empty() || line.starts_with('#') {
        return false;
    }

    match line.split_once('|') {
        Some((package, process)) => {
            let package = package.trim();
            let process = process.trim();
            package == package_name
                && crate::config::is_managed_package(package)
                && (process.is_empty()
                    || (process == process_name
                        && crate::config::is_valid_process_name(package, process)))
        }
        None => line == package_name && crate::config::is_managed_package(line),
    }
}

#[cfg(test)]
mod tests {
    use super::{matches_line, resolve_rule};

    #[test]
    fn package_only_matches_all_processes() {
        assert!(matches_line(
            "com.example.app",
            "com.example.app",
            "com.example.app"
        ));
        assert!(matches_line(
            "com.example.app",
            "com.example.app",
            "com.example.app:push"
        ));
    }

    #[test]
    fn process_specific_line_matches_only_that_process() {
        assert!(matches_line(
            "com.example.app|com.example.app:push",
            "com.example.app",
            "com.example.app:push",
        ));
        assert!(!matches_line(
            "com.example.app|com.example.app:push",
            "com.example.app",
            "com.example.app",
        ));
    }

    #[test]
    fn syntactically_valid_vendor_lines_match() {
        assert!(matches_line(
            "com.xiaomi.smarthome",
            "com.xiaomi.smarthome",
            "com.xiaomi.smarthome"
        ));
        assert!(matches_line(
            "com.android.settings",
            "com.android.settings",
            "com.android.settings"
        ));
    }

    #[test]
    fn deny_rule_wins_over_allow_rule() {
        assert!(!resolve_rule(
            "com.example.app\n-com.example.app|com.example.app:push",
            "com.example.app",
            "com.example.app:push"
        ));
        assert!(resolve_rule(
            "com.example.app\n-com.example.app|com.example.app:other",
            "com.example.app",
            "com.example.app:push"
        ));
    }

    #[test]
    fn ignores_settings_lines_case_insensitively() {
        assert!(resolve_rule(
            "Profile=find_n6\nspoof = on\nobserve=true\nauto_scan=false\ncom.example.app",
            "com.example.app",
            "com.example.app"
        ));
    }


    #[test]
    fn official_only_legacy_defaults_cannot_activate_model_spoof() {
        use super::{gate_hook, requested_hook, HookRequest};
        use crate::config::{provider_mode, heytap_region_props};
        let config = include_str!("../../scripts/fixtures/legacy-app.conf");
        let inventory = provider_mode("android 1000\ncom.heytap.mcs 10001\n");
        let opush = provider_mode("android 1000\ncom.coloros.mcs 10002\n");
        let mixed = format!("{config}com.example.custom\n");
        let explicitly_selected = format!("{config}rules_explicit=true\n");
        for (pkg, process) in [
            ("air.tv.douyu.android", "air.tv.douyu.android"),
            ("com.tencent.mobileqq", "com.tencent.mobileqq:push"),
        ] {
            // A pristine legacy file is inert even if an installer could not
            // complete the disk migration; explicit and mixed edits survive.
            let legacy = requested_hook(Some(config), pkg, process);
            assert_eq!(legacy, HookRequest::Skip("legacy_default_rules"));
            assert_eq!(gate_hook(legacy, opush), HookRequest::Skip("legacy_default_rules"));
            for content in [&mixed, &explicitly_selected] {
                let candidate = requested_hook(Some(content), pkg, process);
                assert!(matches!(candidate, HookRequest::Profile { .. }));
                assert_eq!(gate_hook(candidate, inventory), HookRequest::Skip("opush_not_selected"));
                assert!(matches!(gate_hook(candidate, opush), HookRequest::Profile { .. }));
            }
        }
        let region = requested_hook(Some(config), "com.heytap.mcs", "com.heytap.mcs");
        assert_eq!(gate_hook(region, inventory), HookRequest::HeytapRegion);
        let props = heytap_region_props();
        assert_eq!(props.system_properties, &[("ro.vendor.oplus.regionmark", "CN"),
            ("ro.oplus.regionmark", "CN")]);
        assert!(props.build_properties.is_empty());
        assert!(props.build_version_properties.is_empty());
    }

    #[test]
    fn new_default_is_empty_and_missing_config_keeps_only_official_region_hook() {
        use super::{gate_hook, requested_hook, HookRequest};
        use crate::config::{ProviderMode, parse_spoof_enabled, parse_profile, Profile};
        let default = include_str!("../../magisk/defaults/app.conf");
        assert_eq!(parse_profile(default), Profile::Oplus);
        assert!(parse_spoof_enabled(default));
        for line in default.lines() {
            let line = line.trim();
            assert!(line.is_empty() || line.starts_with('#') || line.contains('='), "{line}");
        }
        for config in [None, Some(default)] {
            assert_eq!(gate_hook(requested_hook(config, "com.heytap.mcs", "com.heytap.mcs"),
                ProviderMode::OfficialHeytap), HookRequest::HeytapRegion);
            assert!(matches!(gate_hook(requested_hook(config, "com.example.app",
                "com.example.app"), ProviderMode::Opush), HookRequest::Skip(_)));
        }
    }

    #[test]
    fn opush_explicit_rules_work_but_heytap_is_not_hooked_in_that_mode() {
        use super::{gate_hook, requested_hook, HookRequest};
        use crate::config::{ProviderMode, Profile};
        let config = "profile=find_n6\nobserve=true\nrules_explicit=true\ncom.example.app\n";
        let explicit = requested_hook(Some(config), "com.example.app", "com.example.app:push");
        assert_eq!(gate_hook(explicit, ProviderMode::Opush),
            HookRequest::Profile { profile: Profile::FindN6, observe: true });
        assert!(matches!(gate_hook(requested_hook(Some(config), "com.heytap.mcs", "com.heytap.mcs"),
            ProviderMode::Opush), HookRequest::Skip(_)));
        assert!(matches!(gate_hook(explicit, ProviderMode::NoProvider), HookRequest::Skip(_)));
    }

    #[test]
    fn bad_inventory_and_master_off_fail_closed_for_both_modes() {
        use super::{gate_hook, requested_hook, HookRequest};
        use crate::config::ProviderMode;
        let explicit = requested_hook(Some("com.example.app\n"), "com.example.app", "com.example.app");
        let region = requested_hook(None, "com.heytap.mcs", "com.heytap.mcs");
        assert_eq!(gate_hook(explicit, ProviderMode::Unknown), HookRequest::Skip("package_inventory_invalid"));
        assert_eq!(gate_hook(region, ProviderMode::Unknown), HookRequest::Skip("package_inventory_invalid"));
        let off = "spoof=off\ncom.example.app\n";
        assert_eq!(requested_hook(Some(off), "com.heytap.mcs", "com.heytap.mcs"),
            HookRequest::Skip("spoof_off"));
        assert_eq!(requested_hook(Some(off), "com.example.app", "com.example.app"),
            HookRequest::Skip("spoof_off"));
    }
}
