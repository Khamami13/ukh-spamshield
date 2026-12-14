//! Jembatan JNI. Kotlin: com.ukhtech.spamshield.NativeCore
//! shouldBlock(number, known, prefixesCsv, tagsCsv, unknownMode) -> "DECISION|reason|normalized"
//! tagsCsv format: "nomor=label;nomor=label" (label tanpa ';' dan '=').

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use spamshield_core::{evaluate, Rules, Tag, UnknownMode};

fn get_string(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s)
        .map(|v| v.into())
        .unwrap_or_default()
}

#[no_mangle]
pub extern "system" fn Java_com_ukhtech_spamshield_NativeCore_shouldBlock(
    mut env: JNIEnv,
    _class: JClass,
    number: JString,
    known: bool,
    prefixes_csv: JString,
    tags_csv: JString,
    unknown_mode: JString,
) -> jstring {
    let number = get_string(&mut env, &number);
    let prefixes_csv = get_string(&mut env, &prefixes_csv);
    let tags_csv = get_string(&mut env, &tags_csv);
    let unknown_mode = get_string(&mut env, &unknown_mode);

    let rules = Rules {
        blocked_prefixes: prefixes_csv
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect(),
        whitelist: Vec::new(),
        tags: tags_csv
            .split(';')
            .filter_map(|pair| {
                let (n, l) = pair.split_once('=')?;
                Some(Tag {
                    number: n.trim().to_string(),
                    label: l.trim().to_string(),
                })
            })
            .collect(),
        unknown_mode: match unknown_mode.as_str() {
            "REJECT" => UnknownMode::Reject,
            "ALLOW" => UnknownMode::Allow,
            _ => UnknownMode::Silence,
        },
    };

    let v = evaluate(&number, known, &rules);
    let out = format!("{}|{}|{}", v.decision.as_str(), v.reason, v.normalized);
    match env.new_string(out) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
