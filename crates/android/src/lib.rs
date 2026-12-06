//! The JNI functions behind `io.github.xnick417x.hatch.engine.NativeBridge` in the Android
//! app. Each one turns Java strings into Rust ones, calls [`bridge`], and
//! hands back a JSON string, so this file holds no logic of its own.
//!
//! A panic never crosses into the JVM: it is caught and returned as an
//! error reply, since unwinding through a JNI frame is undefined behaviour.

pub mod bridge;
pub mod compress;
mod split;
pub mod tree;

use std::panic::{AssertUnwindSafe, catch_unwind};

use jni::JNIEnv;
use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jlongArray, jstring};

/// Runs `f`, turning a panic into an error reply.
fn guarded(f: impl FnOnce() -> String) -> String {
    match catch_unwind(AssertUnwindSafe(f)) {
        Ok(s) => s,
        Err(p) => {
            let what = p
                .downcast_ref::<&str>()
                .map(|s| s.to_string())
                .or_else(|| p.downcast_ref::<String>().cloned())
                .unwrap_or_else(|| "unknown".into());
            bridge::error(&anyhow::anyhow!(
                "HatchZip hit an internal error ({what}). Nothing more was changed"
            ))
        }
    }
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(Into::into).unwrap_or_default()
}

fn optional(env: &mut JNIEnv, s: &JString) -> Option<String> {
    (!s.is_null()).then(|| string(env, s))
}

fn give(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn longs(env: &mut JNIEnv, values: &[i64]) -> jlongArray {
    let Ok(array) = env.new_long_array(values.len() as i32) else {
        return std::ptr::null_mut();
    };
    if env.set_long_array_region(&array, 0, values).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_init<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    state_dir: JString<'l>,
) -> jstring {
    let dir = string(&mut env, &state_dir);
    let out = guarded(|| bridge::ok(bridge::init(&dir)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_locate<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
) -> jstring {
    let path = string(&mut env, &path);
    let out = guarded(|| bridge::reply(bridge::locate(&path)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_progressOf<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
) -> jstring {
    let path = string(&mut env, &path);
    let out = guarded(|| bridge::reply(bridge::progress_of(&path)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_readsNew<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
) -> jlong {
    bridge::reads_new()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_readsGet<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) -> jlongArray {
    let v = bridge::reads_get(id);
    longs(&mut env, &v)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_readsFree<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) {
    bridge::reads_free(id);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_open<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    path: JString<'l>,
    password: JString<'l>,
    reads: jlong,
) -> jstring {
    let path = string(&mut env, &path);
    let password = optional(&mut env, &password);
    let out = guarded(|| bridge::reply(bridge::open(&path, password, reads)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_list<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    dir: JString<'l>,
) -> jstring {
    let dir = string(&mut env, &dir);
    let out = guarded(|| bridge::reply(bridge::list(handle, &dir)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_search<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    query: JString<'l>,
    limit: jint,
) -> jstring {
    let query = string(&mut env, &query);
    let limit = usize::try_from(limit).unwrap_or(0);
    let out = guarded(|| bridge::reply(bridge::search(handle, &query, limit)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_close<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
) {
    bridge::close(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_plan<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    output: JString<'l>,
    keep_archive: jboolean,
    keep_free: jlong,
) -> jstring {
    let output = string(&mut env, &output);
    let keep_free = u64::try_from(keep_free).unwrap_or(0);
    let out =
        guarded(|| bridge::reply(bridge::plan(handle, &output, keep_archive != 0, keep_free)));
    give(&mut env, out)
}

/// Calls back into `io.github.xnick417x.hatch.engine.NativeListener` from the task's own
/// thread, which is attached to the JVM for as long as the task runs.
struct JniListener<'a, 'l> {
    env: &'a mut JNIEnv<'l>,
    target: GlobalRef,
}

impl JniListener<'_, '_> {
    /// Calls a method taking one argument and returning a string or null.
    /// An exception thrown by the app is cleared and read as null, which
    /// every caller treats as "the person gave up".
    fn call_for_string(&mut self, name: &str, sig: &str, arg: Arg) -> Option<String> {
        let target = self.target.as_obj();
        let got: jni::errors::Result<Option<String>> = self.env.with_local_frame(8, |env| {
            let value = match &arg {
                Arg::Text(s) => {
                    let s = env.new_string(s)?;
                    env.call_method(target, name, sig, &[JValue::Object(&s)])?
                }
                Arg::Flag(b) => env.call_method(target, name, sig, &[JValue::Bool((*b).into())])?,
            };
            let obj = value.l()?;
            if obj.is_null() {
                return Ok(None);
            }
            let s = JString::from(obj);
            Ok(Some(env.get_string(&s)?.into()))
        });
        match got {
            Ok(v) => v,
            Err(_) => {
                self.clear();
                None
            }
        }
    }

    fn clear(&mut self) {
        if self.env.exception_check().unwrap_or(false) {
            let _ = self.env.exception_describe();
            let _ = self.env.exception_clear();
        }
    }

    fn finished(&mut self) {
        let target = self.target.as_obj();
        if self
            .env
            .call_method(target, "onFinished", "()V", &[])
            .is_err()
        {
            self.clear();
        }
    }
}

enum Arg {
    Text(String),
    Flag(bool),
}

impl bridge::Listener for JniListener<'_, '_> {
    fn update(&mut self, json: &str) {
        let target = self.target.as_obj();
        let r: jni::errors::Result<()> = self.env.with_local_frame(4, |env| {
            let s = env.new_string(json)?;
            env.call_method(
                target,
                "onUpdate",
                "(Ljava/lang/String;)V",
                &[JValue::Object(&s)],
            )?;
            Ok(())
        });
        if r.is_err() {
            self.clear();
        }
    }

    fn ask_password(&mut self, wrong: bool) -> Option<String> {
        self.call_for_string("askPassword", "(Z)Ljava/lang/String;", Arg::Flag(wrong))
    }

    fn confirm_replace(&mut self, question: &str) -> Option<String> {
        self.call_for_string(
            "confirmReplace",
            "(Ljava/lang/String;)Ljava/lang/String;",
            Arg::Text(question.to_string()),
        )
    }
}

/// Starts a task on its own thread and returns `{"ok": id}` at once. The
/// listener hears every update, may be asked for a password or about files
/// in the way, and always hears `onFinished` last.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_start<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    request: JString<'l>,
    listener: JObject<'l>,
) -> jstring {
    let request = string(&mut env, &request);
    let started = (|| -> anyhow::Result<i64> {
        let request = bridge::parse_request(&request)?;
        let vm = env.get_java_vm()?;
        let target = env.new_global_ref(&listener)?;
        let (id, state) = bridge::task_new();
        std::thread::Builder::new()
            .name(format!("hatch-task-{id}"))
            .spawn(move || {
                let Ok(mut env) = vm.attach_current_thread() else {
                    state
                        .running
                        .store(false, std::sync::atomic::Ordering::Release);
                    return;
                };
                let mut listener = JniListener {
                    env: &mut env,
                    target,
                };
                let ran = catch_unwind(AssertUnwindSafe(|| {
                    bridge::task_run(&request, &state, &mut listener)
                }));
                if ran.is_err() {
                    state
                        .running
                        .store(false, std::sync::atomic::Ordering::Release);
                    bridge::Listener::update(
                        &mut listener,
                        &serde_json::json!({
                            "type": "failed",
                            "message": "HatchZip hit an internal error. Run it again to continue from where it stopped.",
                            "resumable": true,
                        })
                        .to_string(),
                    );
                }
                listener.finished();
            })?;
        Ok(id)
    })();
    let out = bridge::reply(started);
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_progress<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) -> jlongArray {
    let v = bridge::task_progress(id);
    longs(&mut env, &v)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_stop<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) {
    bridge::task_stop(id);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_free<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) {
    bridge::task_free(id);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_compressNew<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
) -> jlong {
    compress::op_new()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_compressProgress<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) -> jlongArray {
    let v = compress::op_progress(id);
    longs(&mut env, &v)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_compressStop<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) {
    compress::op_stop(id);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_compressFree<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    id: jlong,
) {
    compress::op_free(id);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_compressRun<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    request: JString<'l>,
    op_id: jlong,
) -> jstring {
    let req = string(&mut env, &request);
    let out = guarded(|| bridge::reply(compress::compress_run(&req, op_id)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_extractExtra<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    archive: JString<'l>,
    output_dir: JString<'l>,
    op_id: jlong,
) -> jstring {
    let archive = string(&mut env, &archive);
    let output_dir = string(&mut env, &output_dir);
    let out = guarded(|| bridge::reply(compress::extract_extra(&archive, &output_dir, op_id)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_extractEntry<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    entry_path: JString<'l>,
    dest_path: JString<'l>,
) -> jstring {
    let entry = string(&mut env, &entry_path);
    let dest = string(&mut env, &dest_path);
    let out = guarded(|| bridge::reply(bridge::extract_entry(handle, &entry, &dest)));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_xnick417x_hatch_engine_NativeBridge_extractFolder<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    folder_path: JString<'l>,
    dest_dir: JString<'l>,
) -> jstring {
    let folder = string(&mut env, &folder_path);
    let dest = string(&mut env, &dest_dir);
    let out = guarded(|| bridge::reply(bridge::extract_folder(handle, &folder, &dest)));
    give(&mut env, out)
}
