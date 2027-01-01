//! Skalda Android native Rust core (`libskalda_core.so`).
//! Provides formula evaluation, R3 workspace parsing, ranked prefix search, Yrs CRDT merging,
//! Noise protocol readiness, and deterministic L0 Aura resolution over panic-safe JNI.

pub mod aura;
pub mod crdt;
pub mod formula;
pub mod r3_model;
pub mod search;

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

pub const ENGINE_VERSION: &str = "1.0.0-beta.1";

fn read_str(env: &mut JNIEnv, input: &JString) -> String {
    env.get_string(input).map(|s| s.into()).unwrap_or_default()
}

fn return_str(env: JNIEnv, value: String) -> jstring {
    env.new_string(value)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn run_safe<F>(env: JNIEnv, fallback: &str, f: F) -> jstring
where
    F: FnOnce(&mut JNIEnv) -> String,
{
    let mut env = env;
    let res = catch_unwind(AssertUnwindSafe(|| f(&mut env)));
    let out = match res {
        Ok(s) => s,
        Err(_) => fallback.to_string(),
    };
    return_str(env, out)
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeEngineVersion(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    run_safe(env, ENGINE_VERSION, |_| {
        let noise = if crdt::noise_ready() { "noise-xx" } else { "no-noise" };
        format!("Skalda Rust Core v{ENGINE_VERSION} (yrs 0.24, {noise})")
    })
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeEvalFormula(
    env: JNIEnv,
    _class: JClass,
    expr: JString,
    fields_json: JString,
) -> jstring {
    run_safe(env, "#ERROR", |env| {
        let expr_s = read_str(env, &expr);
        let fields_s = read_str(env, &fields_json);
        let fields: formula::FieldMap = serde_json::from_str(&fields_s).unwrap_or_default();
        formula::eval_display(&expr_s, &fields)
    })
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeEvalFormulasBatch(
    env: JNIEnv,
    _class: JClass,
    formulas_json: JString,
    fields_json: JString,
) -> jstring {
    run_safe(env, "{}", |env| {
        let formulas_s = read_str(env, &formulas_json);
        let fields_s = read_str(env, &fields_json);
        let formulas: formula::FieldMap = serde_json::from_str(&formulas_s).unwrap_or_default();
        let mut fields: formula::FieldMap = serde_json::from_str(&fields_s).unwrap_or_default();
        formula::update(&formulas, &mut fields);
        serde_json::to_string(&fields).unwrap_or_else(|_| "{}".into())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeSearchPages(
    env: JNIEnv,
    _class: JClass,
    docs_json: JString,
    query: JString,
    include_deleted: jni::sys::jboolean,
) -> jstring {
    run_safe(env, "[]", |env| {
        let docs_s = read_str(env, &docs_json);
        let query_s = read_str(env, &query);
        let docs: Vec<search::SearchDocument> = serde_json::from_str(&docs_s).unwrap_or_default();
        let hits = search::search_documents(&docs, &query_s, include_deleted != 0);
        serde_json::to_string(&hits).unwrap_or_else(|_| "[]".into())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeMergeCrdtUpdates(
    env: JNIEnv,
    _class: JClass,
    base_b64: JString,
    remote_b64: JString,
) -> jstring {
    run_safe(env, r#"{"ok":false,"text":"","update_base64":"","error":"panic"}"#, |env| {
        let base_s = read_str(env, &base_b64);
        let remote_s = read_str(env, &remote_b64);
        let result = crdt::merge_updates(&base_s, &remote_s);
        serde_json::to_string(&result)
            .unwrap_or_else(|_| r#"{"ok":false,"text":"","update_base64":"","error":"encode"}"#.into())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeParseR3Workspace(
    env: JNIEnv,
    _class: JClass,
    workspace_json: JString,
) -> jstring {
    run_safe(env, r#"{"valid":false,"total_pages":0,"active_pages":0,"deleted_pages":0,"trackers":0,"accent":0,"dark":false,"error":"panic"}"#, |env| {
        let json_s = read_str(env, &workspace_json);
        let summary = r3_model::summarize_workspace_json(&json_s);
        serde_json::to_string(&summary).unwrap_or_else(|_| r#"{"valid":false}"#.into())
    })
}

#[no_mangle]
pub extern "system" fn Java_com_skalda_core_rust_SkaldaRustBridge_nativeResolveAuraPalette(
    env: JNIEnv,
    _class: JClass,
    mode: JString,
    cover_spec: JString,
    accent_hex: JString,
) -> jstring {
    run_safe(env, r#"{"a":[62,108,146],"b":[104,150,184],"c":[76,104,128]}"#, |env| {
        let mode_s = read_str(env, &mode);
        let cover_s = read_str(env, &cover_spec);
        let accent_s = read_str(env, &accent_hex);
        let pal = aura::resolve_aura(&mode_s, &cover_s, &accent_s);
        serde_json::to_string(&pal)
            .unwrap_or_else(|_| r#"{"a":[62,108,146],"b":[104,150,184],"c":[76,104,128]}"#.into())
    })
}
