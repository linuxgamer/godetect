//! JNI bridge for the 3D player.
//!
//! The Kotlin side owns a GLSurfaceView and a Material UI. Every function here
//! except `native_snapshot` must be called on that view's GL thread:
//! `onSurfaceCreated`, `onDrawFrame`, or through `GLSurfaceView.queueEvent`.
//! That keeps the !Send player/GL state on one thread; the UI reads only the
//! plain JSON snapshot.

use std::cell::{Cell, RefCell};
#[cfg(target_os = "android")]
use std::ffi::{c_void, CString};
#[cfg(target_os = "android")]
use std::os::raw::c_char;
use std::path::PathBuf;
use std::sync::Mutex;
use std::time::Instant;

use analysis_template::player::{DemoPlayer, Marker, OpenRequest};
use analysis_template::util::helpers::set_tf2_dir_override;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jdouble, jfloat, jint, jlong, jstring};
use jni::JNIEnv;

thread_local! {
    static PLAYER: RefCell<Option<DemoPlayer>> = const { RefCell::new(None) };
    static GL: RefCell<Option<glow::Context>> = const { RefCell::new(None) };
    static LAST_FRAME: Cell<Option<Instant>> = const { Cell::new(None) };
    /// Last drawable size, for projecting players to screen space.
    static LAST_SIZE: Cell<(i32, i32)> = const { Cell::new((0, 0)) };
    /// Free-camera joystick axes plus the speed multiplier: (forward, side, up, speed).
    static FLY: Cell<(f32, f32, f32, f32)> = const { Cell::new((0.0, 0.0, 0.0, 1.0)) };
}

/// JSON the UI thread can read without touching the player. Replaced by the GL
/// thread after each frame; the UI only ever sees complete strings.
static SNAPSHOT: Mutex<String> = Mutex::new(String::new());

/// Interleaved stereo samples the GL thread produces for Android's AudioTrack.
static AUDIO_RING: Mutex<std::collections::VecDeque<f32>> =
    Mutex::new(std::collections::VecDeque::new());

fn set_snapshot(json: String) {
    if let Ok(mut slot) = SNAPSHOT.lock() {
        *slot = json;
    }
}

fn snapshot() -> String {
    SNAPSHOT.lock().map(|slot| slot.clone()).unwrap_or_default()
}

fn update_snapshot(player: &mut DemoPlayer) {
    let json = if let Some(error) = player.failure() {
        serde_json::json!({ "status": "failed", "error": error }).to_string()
    } else if let Some((label, progress)) = player.loading() {
        serde_json::json!({ "status": "loading", "label": label, "progress": progress }).to_string()
    } else if let Some(session) = player.session_mut() {
        let (width, height) = LAST_SIZE.with(|size| size.get());
        let state: serde_json::Value = serde_json::from_str(&session.mobile_state_json(width, height))
            .unwrap_or(serde_json::Value::Null);
        serde_json::json!({ "status": "ready", "state": state }).to_string()
    } else {
        serde_json::json!({ "status": "loading", "label": "Starting…", "progress": 0.0 }).to_string()
    };
    set_snapshot(json);
}

fn parse_markers(raw: &str) -> Vec<Marker> {
    let Ok(value) = serde_json::from_str::<serde_json::Value>(raw) else {
        return Vec::new();
    };
    let Some(items) = value.as_array() else {
        return Vec::new();
    };
    items
        .iter()
        .filter_map(|item| {
            let tick = item.get("tick")?.as_u64()? as u32;
            let steam_id = item
                .get("steam_id")
                .and_then(|value| value.as_u64().or_else(|| value.as_str()?.parse().ok()))
                .unwrap_or(0);
            Some(Marker {
                tick,
                label: item.get("label").and_then(|v| v.as_str()).unwrap_or_default().to_string(),
                steam_id,
                check: item.get("check").and_then(|v| v.as_str()).unwrap_or_default().to_string(),
                data: item.get("data").cloned().unwrap_or(serde_json::Value::Null),
            })
        })
        .collect()
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeInitGl<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        unsafe {
            let context = glow::Context::from_loader_function(|name| {
                let name = CString::new(name).expect("gl name");
                eglGetProcAddress(name.as_ptr())
            });
            GL.with(|slot| *slot.borrow_mut() = Some(context));
        }
        jni::sys::JNI_TRUE
    }
    #[cfg(not(target_os = "android"))]
    {
        jni::sys::JNI_FALSE
    }
}

#[cfg(target_os = "android")]
#[link(name = "EGL")]
extern "C" {
    fn eglGetProcAddress(name: *const c_char) -> *const c_void;
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeOpen<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    demo: JString<'local>,
    tf2_dir: JString<'local>,
    markers: JString<'local>,
    tick: jint,
    steam_id: jlong,
) {
    let demo: String = match env.get_string(&demo) {
        Ok(value) => value.into(),
        Err(error) => {
            set_snapshot(serde_json::json!({ "status": "failed", "error": error.to_string() }).to_string());
            return;
        }
    };
    let tf2_dir: String = env.get_string(&tf2_dir).map(Into::into).unwrap_or_default();
    let markers: String = env.get_string(&markers).map(Into::into).unwrap_or_default();

    set_tf2_dir_override(if tf2_dir.is_empty() { None } else { Some(PathBuf::from(tf2_dir)) });
    let request = OpenRequest {
        demo: PathBuf::from(demo),
        tick: (tick >= 0).then_some(tick as u32),
        steam_id: (steam_id != 0).then_some(steam_id as u64),
        markers: parse_markers(&markers),
    };
    PLAYER.with(|slot| {
        *slot.borrow_mut() = Some(DemoPlayer::open(request));
    });
    LAST_FRAME.with(|last| last.set(None));
    set_snapshot(serde_json::json!({ "status": "loading", "label": "Opening demo…", "progress": 0.0 }).to_string());
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativePoll<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    PLAYER.with(|slot| {
        let mut slot = slot.borrow_mut();
        let Some(player) = slot.as_mut() else { return };
        player.poll();
        update_snapshot(player);
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeRender<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    width: jint,
    height: jint,
) {
    let seconds = LAST_FRAME.with(|last| {
        let now = Instant::now();
        let seconds = last.get().map_or(0.0, |previous| (now - previous).as_secs_f32());
        last.set(Some(now));
        seconds
    });
    LAST_SIZE.with(|size| size.set((width, height)));

    PLAYER.with(|slot| {
        let mut slot = slot.borrow_mut();
        let Some(player) = slot.as_mut() else { return };
        player.poll();
        let Some(session) = player.session_mut() else {
            update_snapshot(player);
            return;
        };
        let (forward, side, up, speed) = FLY.with(|fly| fly.get());
        session.mobile_fly(forward, side, up, seconds, speed);
        let mut rendered = false;
        GL.with(|gl| {
            let gl = gl.borrow();
            let Some(gl) = gl.as_ref() else { return };
            if let Err(error) = session.mobile_render(gl, None, width, height, seconds) {
                set_snapshot(serde_json::json!({ "status": "failed", "error": error }).to_string());
            } else {
                rendered = true;
            }
        });
        if rendered {
            // Produce roughly the audio this frame covered. While paused the
            // ring is kept empty so resuming does not replay a backlog of
            // silence (which made sound lag the picture by about a second).
            if session.mobile_is_playing() {
                let frames = ((seconds * 48_000.0) as usize).clamp(0, 4096);
                if frames > 0 {
                    let mut block = vec![0.0f32; frames * 2];
                    session.mobile_audio_fill(&mut block);
                    if let Ok(mut ring) = AUDIO_RING.lock() {
                        ring.extend(block);
                        while ring.len() > 12_000 {
                            ring.pop_front();
                        }
                    }
                }
            } else if let Ok(mut ring) = AUDIO_RING.lock() {
                ring.clear();
            }
        }
        update_snapshot(player);
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeAudioRead<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    buffer: jni::objects::JFloatArray<'local>,
) -> jint {
    let length = env.get_array_length(&buffer).unwrap_or(0) as usize;
    if length == 0 {
        return 0;
    }
    let mut samples = vec![0.0f32; length];
    let mut written = 0;
    if let Ok(mut ring) = AUDIO_RING.lock() {
        while written < length {
            match ring.pop_front() {
                Some(sample) => {
                    samples[written] = sample;
                    written += 1;
                }
                None => break,
            }
        }
    }
    if written > 0 {
        let _ = env.set_float_array_region(&buffer, 0, &samples[..written]);
    }
    written as jint
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSnapshot<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    match env.new_string(snapshot()) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeMarkers<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let markers = PLAYER.with(|slot| {
        let mut slot = slot.borrow_mut();
        slot.as_mut()
            .and_then(|player| player.session_mut().map(|session| session.mobile_markers_json()))
            .unwrap_or_else(|| "[]".to_string())
    });
    match env.new_string(markers) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetTick<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    tick: jdouble,
) {
    // Drop queued audio on a seek so it does not play the previous position.
    if let Ok(mut ring) = AUDIO_RING.lock() {
        ring.clear();
    }
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_tick(tick);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetPlaying<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    playing: jboolean,
) {
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_playing(playing != 0);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetSpeed<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    index: jint,
) {
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_speed_index(index.max(0) as usize);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetCamera<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    mode: JString<'local>,
    steam_id: jlong,
) {
    let mode: String = env.get_string(&mode).map(Into::into).unwrap_or_default();
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_camera(&mode, steam_id.max(0) as u64);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeLook<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    dx: jfloat,
    dy: jfloat,
) {
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_look(dx, dy);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeZoom<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    factor: jfloat,
) {
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_zoom(factor);
        }
    });
}

/// Free-camera joystick axes in -1..1 (forward, side, up) and a speed multiplier.
#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetRenderScale<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    scale: jfloat,
) {
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_render_scale(scale);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetVoiceChat<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    enabled: jboolean,
) {
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_voice_chat(enabled != 0);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetGlow<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    mode: JString<'local>,
) {
    let mode: String = env.get_string(&mode).map(Into::into).unwrap_or_default();
    PLAYER.with(|slot| {
        if let Some(session) = slot.borrow_mut().as_mut().and_then(|player| player.session_mut()) {
            session.mobile_set_glow(&mode);
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeSetFly<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    forward: jfloat,
    side: jfloat,
    up: jfloat,
    speed: jfloat,
) {
    FLY.with(|fly| {
        fly.set((
            forward.clamp(-1.0, 1.0),
            side.clamp(-1.0, 1.0),
            up.clamp(-1.0, 1.0),
            speed.clamp(0.1, 16.0),
        ))
    });
}

#[no_mangle]
pub extern "system" fn Java_dev_godetect_tf2demo_PlayerBridge_nativeDestroy<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
) {
    PLAYER.with(|slot| {
        if let Some(mut player) = slot.borrow_mut().take() {
            GL.with(|gl| {
                if let Some(gl) = gl.borrow().as_ref() {
                    player.destroy(gl);
                }
            });
        }
    });
    GL.with(|slot| *slot.borrow_mut() = None);
    LAST_FRAME.with(|last| last.set(None));
    LAST_SIZE.with(|size| size.set((0, 0)));
    FLY.with(|fly| fly.set((0.0, 0.0, 0.0, 1.0)));
    set_snapshot(String::new());
}
