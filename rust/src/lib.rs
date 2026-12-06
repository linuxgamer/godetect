//! JNI bridge between the Android app and the tf2-demo-analyser library.
//!
//! The app owns all UI; this layer translates a file descriptor plus a JSON
//! config into a JSON result, mirroring the desktop CLI's JSON shape.
//!
//! The 3D player lives in `player.rs`; it exports a separate set of JNI
//! functions and is only called from the GLSurfaceView thread.

use std::collections::HashMap;
use std::fs::File;
use std::io::Read;
use std::os::unix::io::FromRawFd;
use std::panic::{self, AssertUnwindSafe};
use std::sync::atomic::Ordering;

use anyhow::{anyhow, Context};
use jni::objects::{JClass, JObjectArray, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;

use analysis_template::lib::algorithm::{
    analyse_bytes_with_settings_and_threads, get_algorithms,
};
use analysis_template::lib::general_settings::GeneralSettings;
use analysis_template::lib::parameters::Parameters;
use analysis_template::{get_average_progress, reset_progress, CANCEL_ANALYSIS, SILENT};

mod player;

// Bionic only gained `pthread_atfork` in API 28; the NDK's crtbegin provides a
// weak stub for older API levels, which is enough for this process (it never
// forks). An explicit strong definition here now collides with that stub:
// ld.lld: error: duplicate symbol: pthread_atfork. Keep one only if a toolchain
// without the stub reports an undefined reference.

fn panic_message(payload: &(dyn std::any::Any + Send)) -> String {
    payload
        .downcast_ref::<&str>()
        .map(|s| (*s).to_string())
        .or_else(|| payload.downcast_ref::<String>().cloned())
        .unwrap_or_else(|| "unknown panic".to_string())
}

fn throw(env: &mut JNIEnv, msg: &str) {
    let _ = env.throw_new("java/lang/RuntimeException", msg);
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_version<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    match env.new_string(concat!("demo-analysis-android ", env!("CARGO_PKG_VERSION"))) {
        Ok(s) => s.into_raw(),
        Err(e) => {
            throw(&mut env, &e.to_string());
            std::ptr::null_mut()
        }
    }
}

/// Algorithm registry for the settings UI: name, upstream default, the
/// parameter schema, and the upstream tooltip. The dev algorithms that write
/// files do not exist in this build.
#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_algorithmsJsonRaw<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let result = (|| -> anyhow::Result<jstring> {
        let mut algorithms = get_algorithms();
        let mut entries = Vec::with_capacity(algorithms.len());
        for algorithm in algorithms.iter_mut() {
            let name = algorithm.algorithm_name().to_string();
            let default = algorithm.default_enabled();
            let tooltip = algorithm.tooltip();
            let params = match algorithm.params() {
                Some(params) => {
                    let mut params = params.clone();
                    // The enabled flag is a separate switch in the app UI.
                    params.remove("enabled");
                    serde_json::to_value(params)?
                }
                None => serde_json::Value::Null,
            };
            entries.push(serde_json::json!({
                "name": name,
                "default": default,
                "params": params,
                "tooltip": tooltip,
            }));
        }
        Ok(env.new_string(serde_json::to_string(&entries)?)?.into_raw())
    })();
    match result {
        Ok(json) => json,
        Err(e) => {
            throw(&mut env, &format!("{e:#}"));
            std::ptr::null_mut()
        }
    }
}

/// Blocking call: reads the whole demo from `fd` (ownership is transferred, the
/// descriptor is closed before returning), runs the analysis on up to `threads`
/// worker threads and returns the detections JSON.
#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_analyse<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    fd: jint,
    algorithms: JObjectArray<'local>,
    config: JString<'local>,
    threads: jint,
) -> jstring {
    let result = run_analysis(&mut env, fd, &algorithms, &config, threads);
    match result {
        Ok(json) => json,
        Err(e) => {
            throw(&mut env, &format!("{e:#}"));
            std::ptr::null_mut()
        }
    }
}

fn run_analysis(
    env: &mut JNIEnv,
    fd: jint,
    algorithms_array: &JObjectArray,
    config_str: &JString,
    threads: jint,
) -> anyhow::Result<jstring> {
    // SAFETY: the app hands the descriptor over via detachFd(), so this side
    // owns it from here on. File closes it on drop, including on early returns.
    let mut file = unsafe { File::from_raw_fd(fd) };

    let requested: Vec<String> = {
        let len = env.get_array_length(algorithms_array)?;
        (0..len)
            .map(|i| -> jni::errors::Result<String> {
                let element = env.get_object_array_element(algorithms_array, i)?;
                let name = JString::from(element);
                let java_str = env.get_string(&name)?;
                Ok(String::from(java_str))
            })
            .collect::<Result<Vec<_>, _>>()?
    };
    let config: HashMap<String, Parameters> = {
        let raw: String = env.get_string(config_str)?.into();
        serde_json::from_str(&raw).context("invalid config JSON")?
    };

    SILENT.store(true, Ordering::Relaxed);
    CANCEL_ANALYSIS.store(false, Ordering::Relaxed);

    let mut bytes = Vec::new();
    file.read_to_end(&mut bytes).context("reading demo file")?;

    let json = panic::catch_unwind(AssertUnwindSafe(|| -> anyhow::Result<String> {
        let mut algorithms = get_algorithms();
        if requested.is_empty() {
            algorithms.retain_mut(|a| a.default_enabled());
        } else {
            algorithms.retain(|a| requested.iter().any(|n| n == a.algorithm_name()));
        }
        if algorithms.is_empty() {
            return Err(anyhow!("no algorithms selected"));
        }
        for algorithm in algorithms.iter_mut() {
            if let Some(params) = config.get(algorithm.algorithm_name()) {
                if let Some(target) = algorithm.params() {
                    *target = params.clone();
                }
            }
        }
        let settings = GeneralSettings::from_config(&config);
        reset_progress(threads.max(1) as usize);

        let analyser = analyse_bytes_with_settings_and_threads(
            &bytes,
            algorithms,
            &settings,
            Some(threads.max(1) as usize),
        )
        .map_err(|e| {
            if CANCEL_ANALYSIS.load(Ordering::Relaxed) {
                anyhow!("analysis cancelled")
            } else {
                e
            }
        })?;

        // The header carries only the author's nick; expose their SteamID64
        // when exactly one known player has that nick.
        let author_steamid = analyser.header.as_ref().and_then(|header| {
            let matches: Vec<u64> = analyser
                .state
                .player_names
                .iter()
                .filter(|(_, name)| *name == &header.nick)
                .map(|(id, _)| *id)
                .collect();
            (matches.len() == 1).then_some(matches[0])
        });

        let analysis = serde_json::json!({
            "server_ip": analyser.header.as_ref().map_or("unknown".to_string(), |h| h.server.clone()),
            "duration": u32::from(analyser.tick),
            "author": analyser.header.as_ref().map_or("unknown".to_string(), |h| h.nick.clone()),
            "map": analyser.header.as_ref().map_or("unknown".to_string(), |h| h.map.clone()),
            "author_steamid": author_steamid,
            "players": analyser.state.player_names,
            "detections": analyser.detections,
            "parse_error": analyser.parse_error,
        });
        Ok(serde_json::to_string(&analysis)?)
    }))
    .map_err(|payload| anyhow!("analysis panicked: {}", panic_message(payload.as_ref())))??;

    Ok(env.new_string(&json)?.into_raw())
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_progressCurrent<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jint {
    get_average_progress().0 as jint
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_progressTotal<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jint {
    get_average_progress().1 as jint
}

/// Atomics persist across runs; reset them so a fresh scan starts from zero.
#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_resetProgress<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    CANCEL_ANALYSIS.store(false, Ordering::Relaxed);
    reset_progress(1);
}

/// Aborts a running analysis; the parser loop checks this flag between packets.
#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_DemoAnalysis_cancelAnalysis<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    CANCEL_ANALYSIS.store(true, Ordering::Relaxed);
}
