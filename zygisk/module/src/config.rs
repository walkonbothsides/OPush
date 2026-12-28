use std::fs;
use std::io;

pub const CONFIG_PATH: &str = "/data/adb/opush_zygisk/app.conf";
pub const DEVICE_CONFIG_PATH: &str = "/data/adb/opush_zygisk/device.conf";

pub const MCS_PACKAGE_NAME: &str = "com.coloros.mcs";
pub const HEYTAP_MCS_PACKAGE_NAME: &str = "com.heytap.mcs";

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Profile {
    Oplus,
    FindN6,
    Miui14,
    Os4,
}

#[derive(Clone, Copy)]
pub struct SpoofProps<'a> {
    pub system_properties: &'a [(&'a str, &'a str)],
    pub build_properties: &'a [(&'a str, &'a str)],
    pub build_version_properties: &'a [(&'a str, &'a str)],
}

#[derive(Clone, Debug, Default, Eq, PartialEq)]
pub struct OwnedSpoofProps {
    pub system_properties: Vec<(String, String)>,
    pub build_properties: Vec<(String, String)>,
    pub build_version_properties: Vec<(String, String)>,
}

impl OwnedSpoofProps {
    pub fn from_static(props: SpoofProps<'_>) -> Self {
        let copy = |slice: &[(&str, &str)]| -> Vec<(String, String)> {
            slice
                .iter()
                .map(|(k, v)| ((*k).to_owned(), (*v).to_owned()))
                .collect()
        };
        Self {
            system_properties: copy(props.system_properties),
            build_properties: copy(props.build_properties),
            build_version_properties: copy(props.build_version_properties),
        }
    }

    /// Leak into `'static` once inside the forked app process, never in companion.
    pub fn leak(self) -> SpoofProps<'static> {
        let leak_slice = |items: Vec<(String, String)>| -> &'static [(&'static str, &'static str)] {
            let pairs: Vec<(&'static str, &'static str)> = items
                .into_iter()
                .map(|(k, v)| {
                    (
                        Box::leak(k.into_boxed_str()) as &'static str,
                        Box::leak(v.into_boxed_str()) as &'static str,
                    )
                })
                .collect();
            Box::leak(pairs.into_boxed_slice())
        };
        SpoofProps {
            system_properties: leak_slice(self.system_properties),
            build_properties: leak_slice(self.build_properties),
            build_version_properties: leak_slice(self.build_version_properties),
        }
    }
}

pub fn mcs_marker_props() -> SpoofProps<'static> {
    SpoofProps {
        system_properties: &[("opush.zygisk.enabled", "true")],
        build_properties: &[],
        build_version_properties: &[],
    }
}

pub fn heytap_region_props() -> SpoofProps<'static> {
    SpoofProps {
        system_properties: &[
            ("ro.vendor.oplus.regionmark", "CN"),
            ("ro.oplus.regionmark", "CN"),
        ],
        build_properties: &[],
        build_version_properties: &[],
    }
}

/// Parse `profile=` from app.conf content. Defaults to `oplus`.
pub fn parse_profile(content: &str) -> Profile {
    content
        .lines()
        .find_map(|line| {
            let line = line.trim();
            if line.is_empty() || line.starts_with('#') {
                return None;
            }
            let (key, value) = line.split_once('=')?;
            if !key.trim().eq_ignore_ascii_case("profile") {
                return None;
            }
            Some(match value.trim().to_ascii_lowercase().as_str() {
                "find_n6" => Profile::FindN6,
                "miui14" => Profile::Miui14,
                "os4" => Profile::Os4,
                _ => Profile::Oplus,
            })
        })
        .unwrap_or(Profile::Oplus)
}

pub fn parse_observe_enabled(content: &str) -> bool {
    content
        .lines()
        .find_map(|line| {
            let line = line.trim();
            if line.is_empty() || line.starts_with('#') {
                return None;
            }
            let (key, value) = line.split_once('=')?;
            if !key.trim().eq_ignore_ascii_case("observe") {
                return None;
            }
            value.trim().to_ascii_lowercase().parse().ok()
        })
        .unwrap_or(false)
}

/// Master switch for device/build spoofing, parsed from the `spoof=` line in
/// app.conf. The installer writes off for cut-only installs. Defaults to on;
/// the framework marker prop (opush.zygisk.enabled) is not affected by this.
pub fn parse_spoof_enabled(content: &str) -> bool {
    content
        .lines()
        .find_map(|line| {
            let line = line.trim();
            if line.is_empty() || line.starts_with('#') {
                return None;
            }
            let (key, value) = line.split_once('=')?;
            if !key.trim().eq_ignore_ascii_case("spoof") {
                return None;
            }
            Some(matches!(
                value.trim().to_ascii_lowercase().as_str(),
                "on" | "true" | "1"
            ))
        })
        .unwrap_or(true)
}

/// Default spoof set for OPlus (OPPO / OnePlus / realme) CN devices.
///
/// Every value is copied from the CN factory firmware of the reference device
/// (OnePlus 15 / PLK110 / ColorOS 16.1 CN) extracted under `E:\OPlus`:
///   * `my_manifest_build.prop` -> `ro.build.version.oplusrom=V16.1.0`,
///     `ro.build.display.id`, `ro.build.version.ota`, `ro.product.*`
///   * `firmware/extract/my_region.img` -> `ro.oplus.pipeline.region=CN`,
///     `ro.vendor.oplus.regionmark=CN`, `ro.oplus.image.my_region.type=CN_all`
///
/// `ro.build.version.opporom` mirrors the `oplusrom` version because the
/// reference firmware only ships the newer `oplusrom` key; MCS 5.36.4 reads
/// both names (verified in `classes.dex`).
pub const OPLUS_SPOOF_PROPS: SpoofProps<'static> = SpoofProps {
    system_properties: &[
        ("ro.build.version.opporom", "V16.1.0"),
        ("ro.build.version.oplusrom", "V16.1.0"),
        ("ro.build.display.id", "PLK110_16.0.10.502(CN01)"),
        ("ro.build.version.ota", "PLK110_11.A.75_0750_202609100021"),
        ("ro.oplus.pipeline.region", "CN"),
        ("ro.oplus.regionmark", "CN"),
        ("ro.oppo.regionmark", "CN"),
        ("ro.vendor.oplus.regionmark", "CN"),
        ("ro.oplus.image.my_region.type", "CN_all"),
        ("persist.sys.oppo.region", "CN"),
        ("ro.product.brand", "OnePlus"),
        ("ro.product.manufacturer", "OnePlus"),
        ("ro.product.model", "PLK110"),
        ("ro.product.name", "PLK110"),
        ("ro.product.device", "OP60FFL1"),
        // Not present in the extracted partitions; kept for region-aware apps.
        ("persist.sys.oppo.regionrise", "1"),
        ("ro.oppo.screen.heteromorphism", "0"),
    ],
    build_properties: &[
        ("BRAND", "OnePlus"),
        ("MANUFACTURER", "OnePlus"),
        ("MODEL", "PLK110"),
        ("DEVICE", "OP60FFL1"),
        ("PRODUCT", "PLK110"),
    ],
    build_version_properties: &[],
};

/// Default spoof set for OPPO Find N6 (PLP110 / ColorOS 16.1 CN).
pub const FIND_N6_SPOOF_PROPS: SpoofProps<'static> = SpoofProps {
    system_properties: &[
        ("ro.build.version.opporom", "V16.1.0"),
        ("ro.build.version.oplusrom", "V16.1.0"),
        ("ro.build.display.id", "PLP110_16.0.9.400(CN01)"),
        ("ro.build.version.ota", "PLP110_11.A.39_0390_202606250856"),
        ("ro.oplus.pipeline.region", "CN"),
        ("ro.oplus.regionmark", "CN"),
        ("ro.oppo.regionmark", "CN"),
        ("ro.vendor.oplus.regionmark", "CN"),
        ("ro.oplus.image.my_region.type", "CN_all"),
        ("persist.sys.oppo.region", "CN"),
        ("ro.product.brand", "OPPO"),
        ("ro.product.manufacturer", "OPPO"),
        ("ro.product.model", "PLP110"),
        ("ro.product.name", "PLP110"),
        ("ro.product.device", "OP61A9L1"),
        // Not present in the extracted partitions; kept for region-aware apps.
        ("persist.sys.oppo.regionrise", "1"),
        ("ro.oppo.screen.heteromorphism", "0"),
    ],
    build_properties: &[
        ("BRAND", "OPPO"),
        ("MANUFACTURER", "OPPO"),
        ("MODEL", "PLP110"),
        ("DEVICE", "OP61A9L1"),
        ("PRODUCT", "PLP110"),
        ("DISPLAY", "PLP110_16.0.9.400(CN01)"),
    ],
    build_version_properties: &[],
};

pub const DEFAULT_SPOOF_PROPS: SpoofProps<'static> = SpoofProps {
    system_properties: &[
        ("ro.build.hw_emui_api_level", ""),
        ("ro.build.version.emui", ""),
        ("ro.vendor.build.emui", ""),
        ("ro.huawei.build.display.id", ""),
        ("ro.build.flyme.version", ""),
        ("ro.flyme.version.id", ""),
        ("ro.build.meizu.rom", ""),
        ("ro.build.version.opporom", ""),
        ("ro.build.version.oplusrom", ""),
        ("ro.coloros.version", ""),
        ("ro.vivo.os.name", ""),
        ("ro.vivo.os.version", ""),
        ("ro.funtouch.version", ""),
        ("ro.oneplus.version", ""),
        ("ro.oxygen.version", ""),
        ("ro.samsung.smd.version", ""),
        ("ro.build.scafe.version", ""),
        ("persist.sys.oppo.region", ""),
        ("ro.oppo.regionmark", ""),
        ("ro.hw.country", ""),
        ("ro.csc.countryiso_code", ""),
        ("gsm.vivo.countrycode", ""),
        ("persist.sys.oem.region", ""),
        ("ro.product.brand", "Xiaomi"),
        ("ro.product.manufacturer", "Xiaomi"),
        ("ro.product.model", "Redmi K30 5G"),
        ("ro.product.device", "picasso"),
        ("ro.product.name", "picasso"),
        ("ro.product.board", "picasso"),
        ("ro.product.cpu.abi", "arm64-v8a"),
        ("ro.product.cpu.abi2", "armeabi-v7a"),
        ("ro.product.cpu.abilist", "arm64-v8a,armeabi-v7a,armeabi"),
        ("ro.product.cpu.abilist32", "armeabi-v7a,armeabi"),
        ("ro.product.cpu.abilist64", "arm64-v8a"),
        ("ro.miui.ui.version.name", "V130"),
        ("ro.miui.ui.version.code", "13"),
        ("ro.miui.version.code_time", "1625587200"),
        ("ro.miui.build.region", "cn"),
        ("ro.miui.internal.storage", "/sdcard/"),
        ("ro.miui.cust_device", "picasso"),
        ("ro.miui.cust_variant", "cn"),
        ("ro.product.mod_device", "picasso"),
        ("ro.miui.has_gmscore", "1"),
        ("ro.miui.notch", "1"),
        ("ro.miui.has_security_keyboard", "1"),
        ("ro.fota.oem", "Xiaomi"),
        ("ro.rom.zone", "1"),
        ("ro.mi.development", "false"),
        ("ro.build.display.id", "SKQ1.211006.001 test-keys"),
        ("ro.build.id", "SKQ1.211006.001"),
        ("ro.build.version.incremental", "V13.0.5.0.SGICNXM"),
        ("ro.build.version.release", "12"),
        ("ro.build.version.security_patch", "2022-02-01"),
        ("ro.build.type", "user"),
        ("ro.build.user", "builder"),
        ("ro.build.host", "miui-build"),
        ("ro.build.tags", "release-keys"),
        (
            "ro.build.description",
            "picasso-user 12 SKQ1.211006.001 V13.0.5.0.SGICNXM release-keys",
        ),
        ("ro.build.product", "picasso"),
        (
            "ro.product.property_source_order",
            "odm,vendor,product,system_ext,system",
        ),
        ("ro.product.system.manufacturer", "Xiaomi"),
        ("ro.product.vendor.brand", "Xiaomi"),
        ("ro.product.vendor.manufacturer", "Xiaomi"),
        ("ro.miui.region", "CN"),
        ("ro.vendor.miui.region", "CN"),
        ("ro.product.locale", "zh-CN"),
        ("ro.product.locale.region", "CN"),
        ("ro.product.locale.language", "zh"),
        ("ro.product.country.region", "CN"),
        ("persist.sys.country", "CN"),
        ("persist.sys.miconnect.running", "1"),
        ("persist.sys.millet.handshake", "true"),
        ("persist.sys.brightmillet.enable", "true"),
        ("ro.miui.enable_cloud_verify", "true"),
        ("ro.vendor.radio.build_region", "cn"),
        ("ro.vendor.radio.build_profile", "miui"),
        ("sys.boot_completed", "1"),
    ],
    build_properties: &[
        ("BOARD", "picasso"),
        ("BRAND", "Xiaomi"),
        ("MANUFACTURER", "Xiaomi"),
        ("MODEL", "Redmi K30 5G"),
        ("DEVICE", "picasso"),
        ("PRODUCT", "picasso"),
        ("DISPLAY", "SKQ1.211006.001 test-keys"),
        ("CPU_ABI", "arm64-v8a"),
        ("CPU_ABI2", "armeabi-v7a"),
        (
            "FINGERPRINT",
            "Redmi/picasso/picasso:12/SKQ1.211006.001/V13.0.5.0.SGICNXM:user/release-keys",
        ),
        ("HOST", "miui-build"),
        ("ID", "SKQ1.211006.001"),
        ("TAGS", "release-keys"),
        ("TYPE", "user"),
        ("USER", "builder"),
    ],
    build_version_properties: &[
        ("INCREMENTAL", "V13.0.5.0.SGICNXM"),
        ("RELEASE", "12"),
        ("SECURITY_PATCH", "2022-02-01"),
    ],
};

/// A group of `key=value` device properties parsed from device.conf, owned so
/// it can outlive the file read. Split to mirror the three spoof categories.
#[derive(Default)]
struct PropSet {
    system: Vec<(String, String)>,
    build: Vec<(String, String)>,
    build_version: Vec<(String, String)>,
}

impl PropSet {
    fn is_empty(&self) -> bool {
        self.system.is_empty() && self.build.is_empty() && self.build_version.is_empty()
    }
}

/// Parsed device.conf: explicit overrides on top of the selected profile plus
/// optional per-package patches.
pub struct DeviceConfig {
    global: PropSet,
    packages: Vec<(String, PropSet)>,
}

impl DeviceConfig {
    fn is_empty(&self) -> bool {
        self.global.is_empty() && self.packages.iter().all(|(_, set)| set.is_empty())
    }
}

/// Which `[section]` the parser is currently filling.
enum Section {
    Skip,
    GlobalSystem,
    GlobalBuild,
    GlobalBuildVersion,
    PackageSystem(usize),
    PackageBuild(usize),
    PackageBuildVersion(usize),
}

/// Load device.conf from disk on demand (called by the root companion so
/// updates take effect on the next target app cold start without rebooting).
pub fn load_device_config() -> io::Result<Option<DeviceConfig>> {
    match fs::read_to_string(DEVICE_CONFIG_PATH) {
        Ok(content) => {
            let parsed = parse_device_config(&content);
            Ok((!parsed.is_empty()).then_some(parsed))
        }
        Err(err) if err.kind() == io::ErrorKind::NotFound => Ok(None),
        Err(err) => Err(err),
    }
}

fn parse_device_config(content: &str) -> DeviceConfig {
    let mut config = DeviceConfig {
        global: PropSet::default(),
        packages: Vec::new(),
    };
    let mut section = Section::Skip;

    for line in content.lines() {
        let line = line.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }

        if let Some(header) = line.strip_prefix('[').and_then(|s| s.strip_suffix(']')) {
            section = resolve_section(header.trim(), &mut config);
            continue;
        }

        let Some((key, value)) = line.split_once('=') else {
            continue;
        };
        let key = key.trim();
        let value = value.trim();
        if key.is_empty() {
            continue;
        }

        let target = match section {
            Section::Skip => continue,
            Section::GlobalSystem => &mut config.global.system,
            Section::GlobalBuild => &mut config.global.build,
            Section::GlobalBuildVersion => &mut config.global.build_version,
            Section::PackageSystem(idx) => &mut config.packages[idx].1.system,
            Section::PackageBuild(idx) => &mut config.packages[idx].1.build,
            Section::PackageBuildVersion(idx) => &mut config.packages[idx].1.build_version,
        };
        upsert(target, key, value);
    }

    config
}

/// Map a `[header]` to the section it selects, creating a package entry when
/// the header uses the `pkg:section` form. Unknown headers are skipped.
fn resolve_section(header: &str, config: &mut DeviceConfig) -> Section {
    match header {
        "system" => return Section::GlobalSystem,
        "build" => return Section::GlobalBuild,
        "build.version" => return Section::GlobalBuildVersion,
        _ => {}
    }

    let Some((pkg, sub)) = header.rsplit_once(':') else {
        return Section::Skip;
    };
    let pkg = pkg.trim();
    if pkg.is_empty() {
        return Section::Skip;
    }
    let idx = package_index(config, pkg);
    match sub.trim() {
        "system" => Section::PackageSystem(idx),
        "build" => Section::PackageBuild(idx),
        "build.version" => Section::PackageBuildVersion(idx),
        _ => Section::Skip,
    }
}

fn package_index(config: &mut DeviceConfig, pkg: &str) -> usize {
    if let Some(idx) = config.packages.iter().position(|(name, _)| name == pkg) {
        idx
    } else {
        config.packages.push((pkg.to_owned(), PropSet::default()));
        config.packages.len() - 1
    }
}

/// Insert or replace a key, so later lines override earlier ones in a section.
fn upsert(target: &mut Vec<(String, String)>, key: &str, value: &str) {
    if let Some(slot) = target.iter_mut().find(|(k, _)| k == key) {
        slot.1 = value.to_owned();
    } else {
        target.push((key.to_owned(), value.to_owned()));
    }
}

/// Identifies stock OnePlus 15 (PLK110) fields shipped in default device.conf
/// so existing installs keep working when switched to `profile=find_n6`.
fn is_stock_oplus_identity(key: &str, value: &str) -> bool {
    matches!(
        (key, value),
        (
            "ro.product.brand" | "ro.product.manufacturer" | "BRAND" | "MANUFACTURER",
            "OnePlus"
        ) | (
            "ro.product.model" | "ro.product.name" | "MODEL" | "PRODUCT",
            "PLK110"
        ) | ("ro.product.device" | "DEVICE", "OP60FFL1")
    ) || (matches!(key, "ro.build.display.id" | "ro.build.version.ota" | "DISPLAY")
        && value.starts_with("PLK110_"))
}

/// Merge a profile base with global device.conf overrides and an optional
/// per-package patch (patch wins over global, global wins over profile base).
/// Under `FindN6`, unmodified stock PLK110 identity entries in the global
/// section are skipped so upgraded default configs don't shadow Find N6.
fn merge_section_owned(
    mut base: Vec<(String, String)>,
    global: &[(String, String)],
    patch: Option<&[(String, String)]>,
    profile: Profile,
) -> Vec<(String, String)> {
    fn apply(
        out: &mut Vec<(String, String)>,
        overrides: &[(String, String)],
        skip_stock_oplus: bool,
    ) {
        for (key, value) in overrides {
            if skip_stock_oplus && is_stock_oplus_identity(key, value) {
                continue;
            }
            if let Some(slot) = out.iter_mut().find(|(name, _)| name == key) {
                slot.1 = value.clone();
            } else {
                out.push((key.clone(), value.clone()));
            }
        }
    }
    apply(&mut base, global, profile == Profile::FindN6);
    if let Some(overrides) = patch {
        apply(&mut base, overrides, false);
    }
    base
}

/// Device-wide PackageManager inventory, not the enabled state of a single user.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum ProviderMode {
    Opush,
    OfficialHeytap,
    NoProvider,
    Unknown,
}

/// Classify a fresh, complete-looking packages.list snapshot. A read error,
/// empty/truncated snapshot or malformed record must not establish absence.
pub fn provider_mode(packages: &str) -> ProviderMode {
    if !packages.ends_with('\n') {
        return ProviderMode::Unknown;
    }
    let mut opush = false;
    let mut heytap = false;
    let mut records = 0usize;
    for line in packages.lines() {
        if line.trim().is_empty() {
            continue;
        }
        let mut fields = line.split_whitespace();
        let (Some(package), Some(uid)) = (fields.next(), fields.next()) else {
            return ProviderMode::Unknown;
        };
        // Allow single-component platform names such as android. Only the
        // exact two provider package IDs control the mode.
        let mut parts = package.split('.');
        if !parts.next().is_some_and(is_package_head)
            || !parts.all(|part| !part.is_empty() && part.bytes().all(is_package_char))
            || uid.parse::<u32>().is_err()
        {
            return ProviderMode::Unknown;
        }
        records += 1;
        match package {
            MCS_PACKAGE_NAME => opush = true,
            HEYTAP_MCS_PACKAGE_NAME => heytap = true,
            _ => {}
        }
    }
    if records == 0 {
        ProviderMode::Unknown
    } else if opush {
        ProviderMode::Opush
    } else if heytap {
        ProviderMode::OfficialHeytap
    } else {
        ProviderMode::NoProvider
    }
}

pub fn resolve_properties_owned(
    pkg: &str,
    profile: Profile,
    config: Option<&DeviceConfig>,
) -> OwnedSpoofProps {
    if pkg == MCS_PACKAGE_NAME {
        return OwnedSpoofProps::from_static(mcs_marker_props());
    }
    if pkg == HEYTAP_MCS_PACKAGE_NAME {
        return OwnedSpoofProps::from_static(heytap_region_props());
    }
    let base = profile_defaults_owned(profile);
    let Some(config) = config else {
        return base;
    };

    let patch = config
        .packages
        .iter()
        .find(|(name, _)| name == pkg)
        .map(|(_, set)| set);

    OwnedSpoofProps {
        system_properties: merge_section_owned(
            base.system_properties,
            config.global.system.as_slice(),
            patch.map(|p| p.system.as_slice()),
            profile,
        ),
        build_properties: merge_section_owned(
            base.build_properties,
            config.global.build.as_slice(),
            patch.map(|p| p.build.as_slice()),
            profile,
        ),
        build_version_properties: merge_section_owned(
            base.build_version_properties,
            config.global.build_version.as_slice(),
            patch.map(|p| p.build_version.as_slice()),
            profile,
        ),
    }
}

fn profile_defaults_owned(profile: Profile) -> OwnedSpoofProps {
    match profile {
        Profile::Oplus => return OwnedSpoofProps::from_static(OPLUS_SPOOF_PROPS),
        Profile::FindN6 => return OwnedSpoofProps::from_static(FIND_N6_SPOOF_PROPS),
        Profile::Miui14 => return OwnedSpoofProps::from_static(DEFAULT_SPOOF_PROPS),
        Profile::Os4 => {}
    }
    let mut props = OwnedSpoofProps::from_static(DEFAULT_SPOOF_PROPS);
    let set = |items: &mut Vec<(String, String)>, key: &str, value: &str| {
        if let Some(item) = items.iter_mut().find(|(name, _)| name == key) {
            item.1 = value.to_owned();
        } else {
            items.push((key.to_owned(), value.to_owned()));
        }
    };
    set(&mut props.system_properties, "ro.product.model", "25113PN0EC");
    set(&mut props.system_properties, "ro.product.device", "pudding");
    set(&mut props.system_properties, "ro.product.name", "pudding");
    set(&mut props.system_properties, "ro.product.board", "canoe");
    set(&mut props.system_properties, "ro.product.marketname", "Xiaomi 17");
    set(&mut props.system_properties, "ro.product.cpu.abi2", "");
    set(&mut props.system_properties, "ro.product.cpu.abilist", "arm64-v8a");
    set(&mut props.system_properties, "ro.product.cpu.abilist32", "");
    set(&mut props.system_properties, "ro.miui.ui.version.name", "V816");
    set(&mut props.system_properties, "ro.miui.ui.version.code", "816");
    set(&mut props.system_properties, "ro.miui.version.code_time", "");
    set(&mut props.system_properties, "ro.miui.cust_device", "pudding");
    set(
        &mut props.system_properties,
        "ro.miui.cust_variant",
        "cn_chinatelecom",
    );
    set(&mut props.system_properties, "ro.miui.cust_hardware", "V1");
    set(&mut props.system_properties, "ro.product.mod_device", "pudding");
    set(
        &mut props.system_properties,
        "ro.build.display.id",
        "CP2A.260605.016",
    );
    set(&mut props.system_properties, "ro.build.id", "CP2A.260605.016");
    set(
        &mut props.system_properties,
        "ro.build.version.incremental",
        "OS4.0.0.9.XPCCNXM",
    );
    set(&mut props.system_properties, "ro.build.version.release", "17");
    set(&mut props.system_properties, "ro.build.version.sdk", "37");
    set(
        &mut props.system_properties,
        "ro.build.version.security_patch",
        "2026-08-01",
    );
    set(
        &mut props.system_properties,
        "ro.build.description",
        "pudding-user 17 CP2A.260605.016 OS4.0.0.9.XPCCNXM release-keys",
    );
    set(&mut props.system_properties, "ro.build.product", "pudding");
    set(
        &mut props.system_properties,
        "ro.build.fingerprint",
        "Xiaomi/pudding/pudding:17/CP2A.260605.016/OS4.0.0.9.XPCCNXM:user/release-keys",
    );
    set(&mut props.build_properties, "BOARD", "canoe");
    set(&mut props.build_properties, "MODEL", "25113PN0EC");
    set(&mut props.build_properties, "DEVICE", "pudding");
    set(&mut props.build_properties, "PRODUCT", "pudding");
    set(&mut props.build_properties, "DISPLAY", "CP2A.260605.016");
    set(&mut props.build_properties, "CPU_ABI2", "");
    set(
        &mut props.build_properties,
        "FINGERPRINT",
        "Xiaomi/pudding/pudding:17/CP2A.260605.016/OS4.0.0.9.XPCCNXM:user/release-keys",
    );
    set(&mut props.build_properties, "ID", "CP2A.260605.016");
    set(
        &mut props.build_version_properties,
        "INCREMENTAL",
        "OS4.0.0.9.XPCCNXM",
    );
    set(&mut props.build_version_properties, "RELEASE", "17");
    set(&mut props.build_version_properties, "SDK", "37");
    set(
        &mut props.build_version_properties,
        "SECURITY_PATCH",
        "2026-08-01",
    );
    props
}

pub fn is_managed_package(package_name: &str) -> bool {
    let package_name = package_name.trim();
    // Package filtering is an explicit caller policy. Native Zygisk only
    // validates the identity syntax so Xiaomi and other vendor packages remain
    // configurable when the user intentionally includes them.
    package_name != "android" && is_android_package_name(package_name)
}

pub fn is_valid_process_name(package_name: &str, process_name: &str) -> bool {
    let process_name = process_name.trim();
    if process_name == package_name {
        return true;
    }
    process_name
        .strip_prefix(package_name)
        .and_then(|suffix| suffix.strip_prefix(':'))
        .is_some_and(is_process_suffix)
}

fn is_android_package_name(value: &str) -> bool {
    let mut parts = value.split('.');
    let Some(first) = parts.next() else {
        return false;
    };
    if !is_package_head(first) {
        return false;
    }
    let mut has_suffix = false;
    for part in parts {
        has_suffix = true;
        if part.is_empty() || !part.bytes().all(is_package_char) {
            return false;
        }
    }
    has_suffix
}

fn is_package_head(value: &str) -> bool {
    let mut bytes = value.bytes();
    matches!(bytes.next(), Some(b'a'..=b'z' | b'A'..=b'Z')) && bytes.all(is_package_char)
}

fn is_package_char(value: u8) -> bool {
    matches!(value, b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'_')
}

fn is_process_suffix(value: &str) -> bool {
    !value.is_empty()
        && value
            .bytes()
            .all(|byte| is_package_char(byte) || matches!(byte, b'.' | b'-'))
}

#[cfg(test)]
mod tests {
    use super::{
        is_managed_package, is_valid_process_name, parse_device_config, parse_observe_enabled,
        parse_profile, parse_spoof_enabled, resolve_properties_owned, Profile,
    };

    fn find<'a>(props: &'a [(String, String)], key: &str) -> Option<&'a str> {
        props
            .iter()
            .find(|(k, _)| k == key)
            .map(|(_, v)| v.as_str())
    }

    fn has_pair(props: &[(String, String)], key: &str, value: &str) -> bool {
        find(props, key) == Some(value)
    }

    #[test]
    fn switches_model_with_installed_defaults() {
        let defaults = include_str!("../../magisk/defaults/device.conf");
        let config = parse_device_config(defaults);
        let package = "com.example.app";
        for source in [None, Some(&config)] {
            let props = resolve_properties_owned(package, parse_profile("profile=find_n6"), source);
            assert!(has_pair(&props.system_properties, "ro.product.brand", "OPPO"));
            assert!(has_pair(
                &props.system_properties,
                "ro.product.manufacturer",
                "OPPO"
            ));
            assert!(has_pair(&props.system_properties, "ro.product.model", "PLP110"));
            assert!(has_pair(&props.system_properties, "ro.product.name", "PLP110"));
            assert!(has_pair(
                &props.system_properties,
                "ro.product.device",
                "OP61A9L1"
            ));
            assert!(has_pair(
                &props.system_properties,
                "ro.build.display.id",
                "PLP110_16.0.9.400(CN01)"
            ));
            assert!(has_pair(
                &props.system_properties,
                "ro.build.version.ota",
                "PLP110_11.A.39_0390_202606250856"
            ));
            assert!(has_pair(&props.build_properties, "BRAND", "OPPO"));
            assert!(has_pair(&props.build_properties, "MODEL", "PLP110"));
            assert!(has_pair(&props.build_properties, "DEVICE", "OP61A9L1"));
            assert!(has_pair(
                &props.build_properties,
                "DISPLAY",
                "PLP110_16.0.9.400(CN01)"
            ));
            assert!(!props
                .system_properties
                .iter()
                .any(|(_, value)| value.contains("PLK110") || value == "OP60FFL1"));
            assert!(!props
                .build_properties
                .iter()
                .any(|(_, value)| value.contains("PLK110") || value == "OP60FFL1"));
            assert!(!props
                .system_properties
                .iter()
                .any(|(key, _)| key == "opush.zygisk.enabled"));

            let original = resolve_properties_owned(package, parse_profile(""), source);
            assert!(has_pair(&original.build_properties, "MODEL", "PLK110"));
            assert!(has_pair(&original.build_properties, "DEVICE", "OP60FFL1"));
        }
    }

    #[test]
    fn custom_global_override_wins_under_find_n6() {
        let config = parse_device_config(
            "\
[system]
ro.product.model=PLP120
ro.product.marketname=OPPO Find N6
[build]
MODEL=PLP120
[com.other.app:build]
MODEL=PLK110
",
        );
        let global = resolve_properties_owned("com.example.app", Profile::FindN6, Some(&config));
        assert!(has_pair(&global.system_properties, "ro.product.model", "PLP120"));
        assert!(has_pair(
            &global.system_properties,
            "ro.product.marketname",
            "OPPO Find N6"
        ));
        assert!(has_pair(&global.build_properties, "MODEL", "PLP120"));

        let patched = resolve_properties_owned("com.other.app", Profile::FindN6, Some(&config));
        assert!(has_pair(&patched.build_properties, "MODEL", "PLK110"));
    }

    #[test]
    fn parses_settings_case_insensitively() {
        assert_eq!(parse_profile("Profile=Find_N6"), Profile::FindN6);
        assert_eq!(parse_profile("# profile=find_n6\nprofile = os4"), Profile::Os4);
        assert!(parse_observe_enabled("Observe = True"));
        assert!(!parse_observe_enabled("# observe=true"));
        assert!(!parse_spoof_enabled("Spoof=OFF"));
        assert!(parse_spoof_enabled(""));
    }

    #[test]
    fn opush_only_receives_module_marker() {
        let props = resolve_properties_owned("com.coloros.mcs", Profile::FindN6, None);
        assert_eq!(
            props.system_properties,
            vec![("opush.zygisk.enabled".to_owned(), "true".to_owned())]
        );
        assert!(props.build_properties.is_empty());
        assert!(props.build_version_properties.is_empty());
    }

    #[test]
    fn provider_inventory_uses_exact_device_wide_packages() {
        use super::{provider_mode, ProviderMode};
        assert_eq!(provider_mode("com.heytap.mcs 10001\ncom.coloros.mcs.demo 10002\n"),
            ProviderMode::OfficialHeytap);
        assert_eq!(provider_mode("com.heytap.mcs 10001\ncom.coloros.mcs 1010002\n"),
            ProviderMode::Opush);
        assert_eq!(provider_mode("com.coloros.mcs 10002\ncom.heytap.mcs 10001\n"),
            ProviderMode::Opush);
        assert_eq!(provider_mode("android 1000\ncom.coloros.mcs 10002\n"),
            ProviderMode::Opush);
        assert_eq!(provider_mode("android 1000\ncom.example.app 10003\n"),
            ProviderMode::NoProvider);
    }

    #[test]
    fn provider_inventory_rejects_missing_truncated_or_malformed_snapshots() {
        use super::{provider_mode, ProviderMode};
        for invalid in ["", "\n", "com.heytap.mcs 10001", "com.heytap.mcs\n",
                        "com.heytap.mcs invalid\n", "com.heytap.mcs 10001\npartial\n",
                        "com.coloros.mcs 10002\nnot-a-package 10003\n"] {
            assert_eq!(provider_mode(invalid), ProviderMode::Unknown, "{invalid:?}");
        }
    }

    #[test]
    fn heytap_mcs_only_overrides_market_region() {
        let props = resolve_properties_owned("com.heytap.mcs", Profile::FindN6, None);
        assert_eq!(
            props.system_properties,
            vec![
                ("ro.vendor.oplus.regionmark".to_owned(), "CN".to_owned()),
                ("ro.oplus.regionmark".to_owned(), "CN".to_owned()),
            ]
        );
        assert!(props.build_properties.is_empty());
        assert!(props.build_version_properties.is_empty());
    }

    #[test]
    fn parses_global_sections_by_category() {
        let config = parse_device_config(
            "\
[system]
ro.product.model=Redmi K30 5G
ro.product.brand=Xiaomi
[build]
MODEL=Redmi K30 5G
[build.version]
RELEASE=12
",
        );
        assert_eq!(
            find(&config.global.system, "ro.product.model"),
            Some("Redmi K30 5G")
        );
        assert_eq!(
            find(&config.global.system, "ro.product.brand"),
            Some("Xiaomi")
        );
        assert_eq!(find(&config.global.build, "MODEL"), Some("Redmi K30 5G"));
        assert_eq!(find(&config.global.build_version, "RELEASE"), Some("12"));
        assert!(config.packages.is_empty());
    }

    #[test]
    fn parses_per_package_patch_sections() {
        let config = parse_device_config(
            "\
[system]
ro.product.model=Redmi K30 5G
[com.example.app:system]
ro.product.model=Pixel 8
[com.example.app:build]
MODEL=Pixel 8
",
        );
        assert_eq!(config.packages.len(), 1);
        let (name, set) = &config.packages[0];
        assert_eq!(name, "com.example.app");
        assert_eq!(find(&set.system, "ro.product.model"), Some("Pixel 8"));
        assert_eq!(find(&set.build, "MODEL"), Some("Pixel 8"));
        // global stays untouched by the patch
        assert_eq!(
            find(&config.global.system, "ro.product.model"),
            Some("Redmi K30 5G")
        );
    }

    #[test]
    fn ignores_comments_blank_lines_and_unknown_sections() {
        let config = parse_device_config(
            "\
# a comment

[bogus]
ignored=1
[system]
ro.product.model=Redmi K30 5G
malformed line without equals
=novalue
",
        );
        assert_eq!(
            find(&config.global.system, "ro.product.model"),
            Some("Redmi K30 5G")
        );
        assert_eq!(config.global.system.len(), 1);
        assert!(config.global.build.is_empty());
    }

    #[test]
    fn later_duplicate_keys_override_earlier_ones() {
        let config = parse_device_config(
            "\
[system]
ro.product.model=First
ro.product.model=Second
",
        );
        assert_eq!(
            find(&config.global.system, "ro.product.model"),
            Some("Second")
        );
        assert_eq!(config.global.system.len(), 1);
    }

    #[test]
    fn empty_content_yields_empty_config() {
        let config = parse_device_config("# only comments\n\n");
        assert!(config.is_empty());
    }

    #[test]
    fn validates_package_identity_without_vendor_blacklist() {
        assert!(!is_managed_package("android"));
        assert!(is_managed_package("com.android.settings"));
        assert!(is_managed_package("com.miui.securitycenter"));
        assert!(is_managed_package("com.xiaomi.smarthome"));
        assert!(is_managed_package("com.mipay.wallet"));
        assert!(is_managed_package("com.example.app"));
    }

    #[test]
    fn validates_process_names_for_package() {
        assert!(is_valid_process_name("com.example.app", "com.example.app"));
        assert!(is_valid_process_name(
            "com.example.app",
            "com.example.app:push"
        ));
        assert!(!is_valid_process_name(
            "com.example.app",
            "com.other.app:push"
        ));
    }
}
