//! JNI bridge between Tov (Kotlin) and Brave's adblock-rust engine.
//!
//! Written for Tov; the filtering engine itself is the `adblock`
//! crate (MPL-2.0, see THIRD_PARTY_NOTICES.md at the repo root).
//!
//! Kotlin side: `com.example.byokchat.browser.AdBlockNative`.
//! An engine is referenced by an opaque `jlong` handle (a boxed
//! `SharedEngine`). Every export is panic-safe: a Rust panic is
//! caught and reported as "no decision" (0 / empty), never allowed
//! to unwind into the JVM. The Kotlin layer treats that as
//! fail-open, so a native fault degrades to no blocking instead of
//! a crash.

use std::collections::HashSet;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::RwLock;

use adblock::engine::Engine;
use adblock::lists::{FilterSet, ParseOptions, RuleTypes};
use adblock::request::Request;

use jni::objects::{JByteArray, JClass, JObjectArray, JString};
use jni::sys::{jint, jlong};
use jni::JNIEnv;

/// The engine behind a handle. Queries take the read lock, so many
/// `shouldInterceptRequest` threads can check in parallel; nothing
/// here ever needs the write lock after construction (a rule update
/// builds a fresh engine and swaps the handle on the Kotlin side).
struct SharedEngine {
    engine: RwLock<Engine>,
}

impl SharedEngine {
    fn new(engine: Engine) -> Self {
        SharedEngine {
            engine: RwLock::new(engine),
        }
    }

    fn read(&self) -> std::sync::RwLockReadGuard<'_, Engine> {
        // A poisoned lock only means some earlier call panicked
        // while holding it; the engine data is still usable.
        self.engine.read().unwrap_or_else(|e| e.into_inner())
    }
}

/// Leak a boxed engine and return its handle (0 is never valid).
fn into_handle(engine: Engine) -> jlong {
    Box::into_raw(Box::new(SharedEngine::new(engine))) as jlong
}

/// Borrow the engine behind a handle. The caller (Kotlin) owns the
/// handle and must not free it while calls are in flight; Tov never
/// frees a superseded engine for exactly that reason.
fn from_handle<'a>(handle: jlong) -> Option<&'a SharedEngine> {
    if handle == 0 {
        None
    } else {
        // SAFETY: handles only ever come from into_handle above.
        Some(unsafe { &*(handle as *const SharedEngine) })
    }
}

fn read_string(env: &mut JNIEnv, value: &JString) -> Option<String> {
    env.get_string(value).ok().map(String::from)
}

fn read_string_array(env: &mut JNIEnv, array: &JObjectArray) -> Vec<String> {
    let len = env.get_array_length(array).unwrap_or(0);
    let mut out = Vec::with_capacity(len.max(0) as usize);
    for i in 0..len {
        if let Ok(element) = env.get_object_array_element(array, i) {
            let jstr = JString::from(element);
            if let Some(s) = read_string(env, &jstr) {
                out.push(s);
            }
        }
    }
    out
}

/// Build a Java String[]; an empty array stands in for failure so
/// the Kotlin side never has to null-check the bridge.
fn write_string_array<'local>(env: &mut JNIEnv<'local>, values: &[String]) -> JObjectArray<'local> {
    let empty = |env: &mut JNIEnv<'local>| {
        env.new_object_array(0, "java/lang/String", jni::objects::JObject::null())
            .unwrap_or_else(|_| JObjectArray::from(jni::objects::JObject::null()))
    };
    let array = match env.new_object_array(
        values.len() as i32,
        "java/lang/String",
        jni::objects::JObject::null(),
    ) {
        Ok(array) => array,
        Err(_) => return empty(env),
    };
    for (i, value) in values.iter().enumerate() {
        match env.new_string(value) {
            Ok(jstr) => {
                let _ = env.set_object_array_element(&array, i as i32, &jstr);
            }
            Err(_) => return empty(env),
        }
    }
    array
}

/// Run `body`, turning any panic into `fallback`.
fn guarded<T>(fallback: T, body: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(body)).unwrap_or(fallback)
}

/// Build an engine from whole filter-list texts.
/// `mode`: 0 = all rules, 1 = cosmetic only, 2 = network only.
/// Returns a handle, or 0 when there is nothing to build from.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeBuild<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    list_texts: JObjectArray<'local>,
    mode: jint,
) -> jlong {
    guarded(0, || {
        let texts = read_string_array(&mut env, &list_texts);
        if texts.iter().all(|t| t.trim().is_empty()) {
            return 0;
        }
        let rule_types = match mode {
            1 => RuleTypes::CosmeticOnly,
            2 => RuleTypes::NetworkOnly,
            _ => RuleTypes::All,
        };
        let mut filter_set = FilterSet::new(false);
        for text in texts {
            filter_set.add_filter_list(
                text,
                ParseOptions {
                    rule_types,
                    ..ParseOptions::default()
                },
            );
        }
        into_handle(Engine::new_with_filter_set(filter_set))
    })
}

/// Reload an engine serialized by `nativeSerialize`.
/// Returns a handle, or 0 when the bytes are not a valid engine
/// (corrupt, truncated, or from an incompatible crate version);
/// the caller then rebuilds from the list texts.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeDeserialize<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    bytes: JByteArray<'local>,
) -> jlong {
    guarded(0, || {
        let data = match env.convert_byte_array(&bytes) {
            Ok(data) if !data.is_empty() => data,
            _ => return 0,
        };
        let mut engine = Engine::default();
        match engine.deserialize(&data) {
            Ok(()) => into_handle(engine),
            Err(_) => 0,
        }
    })
}

/// Serialize an engine for fast reload. Empty array on failure.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeSerialize<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> JByteArray<'local> {
    let fallback = env
        .byte_array_from_slice(&[])
        .unwrap_or_else(|_| JByteArray::from(jni::objects::JObject::null()));
    guarded(fallback, || {
            let shared = match from_handle(handle) {
                Some(shared) => shared,
                None => return env.byte_array_from_slice(&[]).unwrap_or_else(|_| {
                    JByteArray::from(jni::objects::JObject::null())
                }),
            };
            let data = shared.read().serialize();
            env.byte_array_from_slice(&data).unwrap_or_else(|_| {
                JByteArray::from(jni::objects::JObject::null())
            })
        },
    )
}

/// Free an engine handle. Tov currently leaks superseded engines
/// instead of calling this (requests may still be in flight on the
/// old handle); it exists for completeness and tests.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeFree<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) {
    guarded((), || {
        if handle != 0 {
            // SAFETY: handles only ever come from into_handle, and
            // the caller guarantees no call is in flight.
            drop(unsafe { Box::from_raw(handle as *mut SharedEngine) });
        }
    })
}

// Bit flags returned by nativeCheck.
const CHECK_MATCHED: jint = 1;
const CHECK_IMPORTANT: jint = 2;
const CHECK_EXCEPTION: jint = 4;

/// Check one network request. Returns a bitmask of CHECK_* flags,
/// or -1 when the request could not be judged at all (bad URL, no
/// engine). Blocking decision on the Kotlin side:
/// important, or matched without an exception.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeCheck<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    url: JString<'local>,
    source_url: JString<'local>,
    request_type: JString<'local>,
    method: JString<'local>,
) -> jint {
    guarded(-1, || {
        let shared = match from_handle(handle) {
            Some(shared) => shared,
            None => return -1,
        };
        let url = match read_string(&mut env, &url) {
            Some(url) if !url.is_empty() => url,
            _ => return -1,
        };
        let source_url = read_string(&mut env, &source_url).unwrap_or_default();
        // An unknown source still parses: fall back to the request
        // URL itself, which reads as first-party.
        let source_url = if source_url.is_empty() {
            url.clone()
        } else {
            source_url
        };
        let request_type = read_string(&mut env, &request_type)
            .filter(|t| !t.is_empty())
            .unwrap_or_else(|| "other".to_string());
        let method = read_string(&mut env, &method)
            .filter(|m| !m.is_empty())
            .unwrap_or_else(|| "get".to_string());
        let request = match Request::new(&url, &source_url, &request_type, &method) {
            Ok(request) => request,
            Err(_) => return -1,
        };
        let result = shared.read().check_network_request(&request);
        let mut flags = 0;
        if result.filter.is_some() {
            flags |= CHECK_MATCHED;
        }
        if result.important {
            flags |= CHECK_IMPORTANT;
        }
        if result.exception.is_some() {
            flags |= CHECK_EXCEPTION;
        }
        flags
    })
}

/// Cosmetic resources for one page URL, as a 4-element String[]:
/// [0] "1" when a $generichide exception applies, else "0";
/// [1] hide selectors, one per line;
/// [2] procedural/action filters, one JSON object per line;
/// [3] generic-rule exceptions, one selector per line (pass back
///     to nativeHiddenSelectors).
/// Scriptlets are deliberately not exposed: Tov does not inject
/// list-provided JavaScript into pages.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeUrlCosmetic<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    url: JString<'local>,
) -> JObjectArray<'local> {
    let fallback = write_string_array(&mut env, &[]);
    guarded(fallback, || {
        let shared = match from_handle(handle) {
            Some(shared) => shared,
            None => return write_string_array(&mut env, &[]),
        };
        let url = match read_string(&mut env, &url) {
            Some(url) if !url.is_empty() => url,
            _ => return write_string_array(&mut env, &[]),
        };
        let resources = shared.read().url_cosmetic_resources(&url);
        let mut hide: Vec<String> = resources.hide_selectors.into_iter().collect();
        hide.sort();
        let mut procedural: Vec<String> = resources.procedural_actions.into_iter().collect();
        procedural.sort();
        let mut exceptions: Vec<String> = resources.exceptions.into_iter().collect();
        exceptions.sort();
        write_string_array(
            &mut env,
            &[
                if resources.generichide {
                    "1".to_string()
                } else {
                    "0".to_string()
                },
                hide.join("\n"),
                procedural.join("\n"),
                exceptions.join("\n"),
            ],
        )
    })
}

/// Generic hide selectors matching the classes/ids actually present
/// in the page, honouring the exceptions from nativeUrlCosmetic.
#[no_mangle]
pub extern "system" fn Java_com_example_byokchat_browser_AdBlockNative_nativeHiddenSelectors<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    classes: JObjectArray<'local>,
    ids: JObjectArray<'local>,
    exceptions: JObjectArray<'local>,
) -> JObjectArray<'local> {
    let fallback = write_string_array(&mut env, &[]);
    guarded(fallback, || {
        let shared = match from_handle(handle) {
            Some(shared) => shared,
            None => return write_string_array(&mut env, &[]),
        };
        let classes = read_string_array(&mut env, &classes);
        let ids = read_string_array(&mut env, &ids);
        let exceptions: HashSet<String> =
            read_string_array(&mut env, &exceptions).into_iter().collect();
        let selectors = shared
            .read()
            .hidden_class_id_selectors(classes.iter(), ids.iter(), &exceptions);
        write_string_array(&mut env, &selectors)
    })
}
