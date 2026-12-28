use std::{fs, io, os::unix::net::UnixStream, sync::Once};

use android_logger::Config;
use log::{debug, error, warn, LevelFilter};

use crate::protocol::QueryResponse;

pub fn companion_handler(stream: &mut UnixStream) {
    static LOG_INIT: Once = Once::new();
    LOG_INIT.call_once(|| {
        android_logger::init_once(
            Config::default()
                .with_max_level(LevelFilter::Debug)
                .with_tag("OPlusZygiskServer"),
        );
    });

    let _ = crate::protocol::configure(stream);

    if let Err(err) = handle_query(stream) {
        error!("companion query failed: {err}");
        let fallback = crate::protocol::encode_response(&QueryResponse::Skip)
            .unwrap_or_else(|_| vec![crate::protocol::STATUS_REJECTED]);
        let _ = crate::protocol::write_frame(stream, crate::protocol::RESPONSE, &fallback);
    }
}

fn handle_query(stream: &mut UnixStream) -> io::Result<()> {
    let (kind, payload) = crate::protocol::read_frame(stream)?;
    if kind != crate::protocol::QUERY {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "unexpected request",
        ));
    }
    let (package_name, process_name) = crate::protocol::decode_query(&payload)?;

    let response = check_config(package_name, process_name)?;
    let encoded = crate::protocol::encode_response(&response)?;
    crate::protocol::write_frame(stream, crate::protocol::RESPONSE, &encoded)?;

    Ok(())
}

fn check_config(package_name: &str, process_name: &str) -> io::Result<QueryResponse> {
    let app_conf = match fs::read_to_string(crate::config::CONFIG_PATH) {
        Ok(content) => Some(content),
        Err(err) if err.kind() == io::ErrorKind::NotFound => None,
        Err(err) => return Err(err),
    };

    let request = crate::selection::requested_hook(app_conf.as_deref(), package_name, process_name);
    let request = match request {
        crate::selection::HookRequest::Skip(reason) => {
            debug!("query pkg={package_name} process={process_name} should_hook=false reason={reason}");
            return Ok(QueryResponse::Skip);
        }
        candidate => candidate,
    };

    // An unmatched app never needs to read packages.list. For a potential
    // hook, read a fresh device-wide inventory at each specialization so APK
    // installations/removals take effect without a stale companion cache.
    let mode = match fs::read_to_string("/data/system/packages.list") {
        Ok(packages) => crate::config::provider_mode(&packages),
        Err(err) => {
            warn!("read package inventory failed: {err}");
            crate::config::ProviderMode::Unknown
        }
    };
    match crate::selection::gate_hook(request, mode) {
        crate::selection::HookRequest::Skip(reason) => {
            debug!("query pkg={package_name} process={process_name} should_hook=false reason={reason}");
            Ok(QueryResponse::Skip)
        }
        crate::selection::HookRequest::HeytapRegion => {
            debug!("query pkg={package_name} process={process_name} should_hook=true profile=heytap_region");
            Ok(QueryResponse::Hook {
                observe: false,
                props: crate::config::OwnedSpoofProps::from_static(
                    crate::config::heytap_region_props(),
                ),
            })
        }
        crate::selection::HookRequest::Profile { profile, observe } => {
            let device_conf = match crate::config::load_device_config() {
                Ok(conf) => conf,
                Err(err) => {
                    warn!("read {} failed: {err}", crate::config::DEVICE_CONFIG_PATH);
                    None
                }
            };
            let props = crate::config::resolve_properties_owned(package_name, profile, device_conf.as_ref());
            debug!(
                "query pkg={package_name} process={process_name} should_hook=true profile={profile:?} device_conf={} observe={observe} sys={} build={} ver={}",
                device_conf.is_some(),
                props.system_properties.len(),
                props.build_properties.len(),
                props.build_version_properties.len()
            );
            Ok(QueryResponse::Hook { observe, props })
        }
    }
}
