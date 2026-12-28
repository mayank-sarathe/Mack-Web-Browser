//! C ABI over brave/adblock-rust (MPL-2.0). JNI glue lives in ../src/main/cpp/shields.c.
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::resources::{PermissionMask, Resource};
use adblock::Engine;
use std::ffi::{c_char, CStr, CString};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Mutex, MutexGuard, PoisonError};

pub struct Handle(Mutex<Engine>);

/// A panic inside adblock-rust (on a hostile address or list line) must not take the browser down: it stops here and the call
/// gives its "nothing" answer (allow, no CSS, no engine). Every exported function that does real work goes through this, because
/// a panic may not unwind into C. Needs `panic = "unwind"` (Cargo.toml). It does not catch a stack overflow or a failed allocation.
fn guard<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(fallback)
}

/// The engine of `h`. A caught panic leaves the lock marked as poisoned; the engine is used anyway, so one bad address does not
/// switch blocking off until the next start.
unsafe fn lock<'a>(h: *mut Handle) -> MutexGuard<'a, Engine> {
    (*h).0.lock().unwrap_or_else(PoisonError::into_inner)
}

fn boxed(e: Engine) -> *mut Handle {
    Box::into_raw(Box::new(Handle(Mutex::new(e))))
}

unsafe fn s<'a>(p: *const c_char) -> &'a str {
    if p.is_null() { "" } else { CStr::from_ptr(p).to_str().unwrap_or("") }
}

/// Build an engine from newline-separated Adblock Plus rules.
#[no_mangle]
pub unsafe extern "C" fn mdx_engine_new(rules: *const c_char) -> *mut Handle {
    guard(std::ptr::null_mut(), || {
        let mut set = FilterSet::new(false);
        set.add_filter_list(s(rules).to_owned(), ParseOptions::default());
        boxed(Engine::new_with_filter_set(set))
    })
}

/// Like `mdx_engine_new`, but the rules carry permission bit 0, so they may use a resource that asks for it (the trusted click
/// scriptlet). Only the click rules of uBlock's own cookie list are ever compiled this way.
#[no_mangle]
pub unsafe extern "C" fn mdx_engine_new_trusted(rules: *const c_char) -> *mut Handle {
    guard(std::ptr::null_mut(), || {
        let mut set = FilterSet::new(false);
        set.add_filter_list(s(rules).to_owned(), ParseOptions { permissions: PermissionMask::from_bits(1), ..Default::default() });
        boxed(Engine::new_with_filter_set(set))
    })
}

#[no_mangle]
pub unsafe extern "C" fn mdx_engine_free(h: *mut Handle) {
    if !h.is_null() { guard((), || drop(Box::from_raw(h))); }
}

/// 1 = block, 0 = allow.
#[no_mangle]
pub unsafe extern "C" fn mdx_check(h: *mut Handle, url: *const c_char, source: *const c_char, rtype: *const c_char) -> i32 {
    if h.is_null() { return 0; }
    guard(0, || {
        let Ok(req) = Request::new(s(url), s(source), s(rtype), "GET") else { return 0 };
        lock(h).check_network_request(&req).should_block() as i32
    })
}

/// Newline-joined CSS selectors to hide on `url`. Free with `mdx_str_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_cosmetic(h: *mut Handle, url: *const c_char) -> *mut c_char {
    if h.is_null() { return std::ptr::null_mut(); }
    guard(std::ptr::null_mut(), || {
        let r = lock(h).url_cosmetic_resources(s(url));
        let mut v: Vec<&String> = r.hide_selectors.iter().collect();
        v.sort();
        let joined = v.iter().map(|x| x.as_str()).collect::<Vec<_>>().join("\n");
        CString::new(joined.replace('\0', "")).map(CString::into_raw).unwrap_or(std::ptr::null_mut())
    })
}

/// Newline-joined generic selectors that apply to a page of `url` carrying these `classes` and `ids` (newline separated).
/// Generic `##.class` / `###id` rules are only handed out against what a page really has; the page's exceptions and
/// `$generichide` are honoured. Free with `mdx_str_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_class_id(h: *mut Handle, url: *const c_char, classes: *const c_char, ids: *const c_char) -> *mut c_char {
    if h.is_null() { return std::ptr::null_mut(); }
    guard(std::ptr::null_mut(), || {
        let e = lock(h);
        let r = e.url_cosmetic_resources(s(url));
        if r.generichide { return std::ptr::null_mut(); }
        let mut v = e.hidden_class_id_selectors(s(classes).lines(), s(ids).lines(), &r.exceptions);
        v.sort();
        CString::new(v.join("\n").replace('\0', "")).map(CString::into_raw).unwrap_or(std::ptr::null_mut())
    })
}

/// The `##selector:style(...)` rules of `url`, one `selector<TAB>style` per line. The caller decides which styles it applies.
/// Free with `mdx_str_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_style_rules(h: *mut Handle, url: *const c_char) -> *mut c_char {
    if h.is_null() { return std::ptr::null_mut(); }
    guard(std::ptr::null_mut(), || {
        let mut v: Vec<String> = lock(h).url_cosmetic_resources(s(url)).procedural_actions.iter().filter_map(|j| style_rule(j)).collect();
        v.sort();
        CString::new(v.join("\n").replace('\0', "")).map(CString::into_raw).unwrap_or(std::ptr::null_mut())
    })
}

/// A plain CSS selector with a `style` action, from the engine's JSON; `None` for anything procedural.
fn style_rule(json: &str) -> Option<String> {
    let j: serde_json::Value = serde_json::from_str(json).ok()?;
    let [op] = j["selector"].as_array()?.as_slice() else { return None };
    if op["type"] != "css-selector" || j["action"]["type"] != "style" { return None; }
    let (selector, style) = (op["arg"].as_str()?, j["action"]["arg"].as_str()?);
    if selector.contains(['\t', '\n', '\r']) || style.contains(['\t', '\n', '\r']) { return None; }
    Some(format!("{selector}\t{style}"))
}

#[no_mangle]
pub unsafe extern "C" fn mdx_str_free(p: *mut c_char) {
    if !p.is_null() { drop(CString::from_raw(p)); }
}

/// Compiled engine as bytes (fast to reload than re-parsing lists). Free with `mdx_buf_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_serialize(h: *mut Handle, len: *mut usize) -> *mut u8 {
    if h.is_null() { return std::ptr::null_mut(); }
    guard(std::ptr::null_mut(), || {
        let v = lock(h).serialize().into_boxed_slice();
        *len = v.len();
        Box::into_raw(v) as *mut u8
    })
}

#[no_mangle]
pub unsafe extern "C" fn mdx_buf_free(p: *mut u8, len: usize) {
    if !p.is_null() { drop(Box::from_raw(std::slice::from_raw_parts_mut(p, len))); }
}

/// Null when the bytes are not a valid engine (stale or corrupt cache).
#[no_mangle]
pub unsafe extern "C" fn mdx_deserialize(p: *const u8, len: usize) -> *mut Handle {
    if p.is_null() { return std::ptr::null_mut(); }
    guard(std::ptr::null_mut(), || {
        let mut e = Engine::default();
        if e.deserialize(std::slice::from_raw_parts(p, len)).is_err() { return std::ptr::null_mut(); }
        boxed(e)
    })
}

/// Loads uBlock-Origin-style resources (scriptlets and redirect bodies) from a JSON array of `Resource`s.
/// Resources are not part of a serialised engine, so this runs after every new/deserialize. Returns the count, or -1 on bad JSON.
#[no_mangle]
pub unsafe extern "C" fn mdx_use_resources(h: *mut Handle, json: *const c_char) -> i32 {
    if h.is_null() { return -1; }
    guard(-1, || {
        let Ok(res) = serde_json::from_str::<Vec<Resource>>(s(json)) else { return -1 };
        let n = res.len() as i32;
        lock(h).use_resources(res);
        n
    })
}

/// Like `mdx_check`, but 2 = answer with `*out` (a `data:` URL replacement body, free with `mdx_str_free`) instead of the request.
#[no_mangle]
pub unsafe extern "C" fn mdx_check_ex(h: *mut Handle, url: *const c_char, source: *const c_char, rtype: *const c_char, out: *mut *mut c_char) -> i32 {
    *out = std::ptr::null_mut();
    if h.is_null() { return 0; }
    guard(0, || {
        let Ok(req) = Request::new(s(url), s(source), s(rtype), "GET") else { return 0 };
        let r = lock(h).check_network_request(&req);
        if let Some(ref red) = r.redirect {
            if r.exception.is_none() {
                if let Ok(c) = CString::new(red.replace('\0', "")) { *out = c.into_raw(); return 2; }
            }
        }
        r.should_block() as i32
    })
}

/// Scriptlet JS to run at document start on `url` (empty when no `##+js` rule applies). Free with `mdx_str_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_scriptlets(h: *mut Handle, url: *const c_char) -> *mut c_char {
    if h.is_null() { return std::ptr::null_mut(); }
    guard(std::ptr::null_mut(), || {
        let r = lock(h).url_cosmetic_resources(s(url));
        CString::new(r.injected_script.replace('\0', "")).map(CString::into_raw).unwrap_or(std::ptr::null_mut())
    })
}

#[cfg(test)]
mod tests;
