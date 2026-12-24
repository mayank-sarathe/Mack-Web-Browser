//! C ABI over brave/adblock-rust (MPL-2.0). JNI glue lives in ../src/main/cpp/shields.c.
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
use adblock::resources::Resource;
use adblock::Engine;
use std::ffi::{c_char, CStr, CString};
use std::sync::Mutex;

pub struct Handle(Mutex<Engine>);

unsafe fn s<'a>(p: *const c_char) -> &'a str {
    if p.is_null() { "" } else { CStr::from_ptr(p).to_str().unwrap_or("") }
}

/// Build an engine from newline-separated Adblock Plus rules.
#[no_mangle]
pub unsafe extern "C" fn mdx_engine_new(rules: *const c_char) -> *mut Handle {
    let mut set = FilterSet::new(false);
    set.add_filter_list(s(rules).to_owned(), ParseOptions::default());
    Box::into_raw(Box::new(Handle(Mutex::new(Engine::new_with_filter_set(set)))))
}

#[no_mangle]
pub unsafe extern "C" fn mdx_engine_free(h: *mut Handle) {
    if !h.is_null() { drop(Box::from_raw(h)); }
}

/// 1 = block, 0 = allow.
#[no_mangle]
pub unsafe extern "C" fn mdx_check(h: *mut Handle, url: *const c_char, source: *const c_char, rtype: *const c_char) -> i32 {
    if h.is_null() { return 0; }
    let Ok(req) = Request::new(s(url), s(source), s(rtype), "GET") else { return 0 };
    let Ok(e) = (*h).0.lock() else { return 0 };
    e.check_network_request(&req).should_block() as i32
}

/// Newline-joined CSS selectors to hide on `url`. Free with `mdx_str_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_cosmetic(h: *mut Handle, url: *const c_char) -> *mut c_char {
    if h.is_null() { return std::ptr::null_mut(); }
    let Ok(e) = (*h).0.lock() else { return std::ptr::null_mut() };
    let r = e.url_cosmetic_resources(s(url));
    let mut v: Vec<&String> = r.hide_selectors.iter().collect();
    v.sort();
    let joined = v.iter().map(|x| x.as_str()).collect::<Vec<_>>().join("\n");
    CString::new(joined.replace('\0', "")).map(CString::into_raw).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub unsafe extern "C" fn mdx_str_free(p: *mut c_char) {
    if !p.is_null() { drop(CString::from_raw(p)); }
}

/// Compiled engine as bytes (fast to reload than re-parsing lists). Free with `mdx_buf_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_serialize(h: *mut Handle, len: *mut usize) -> *mut u8 {
    if h.is_null() { return std::ptr::null_mut(); }
    let Ok(e) = (*h).0.lock() else { return std::ptr::null_mut() };
    let v = e.serialize().into_boxed_slice();
    *len = v.len();
    Box::into_raw(v) as *mut u8
}

#[no_mangle]
pub unsafe extern "C" fn mdx_buf_free(p: *mut u8, len: usize) {
    if !p.is_null() { drop(Box::from_raw(std::slice::from_raw_parts_mut(p, len))); }
}

/// Null when the bytes are not a valid engine (stale or corrupt cache).
#[no_mangle]
pub unsafe extern "C" fn mdx_deserialize(p: *const u8, len: usize) -> *mut Handle {
    if p.is_null() { return std::ptr::null_mut(); }
    let mut e = Engine::default();
    if e.deserialize(std::slice::from_raw_parts(p, len)).is_err() { return std::ptr::null_mut(); }
    Box::into_raw(Box::new(Handle(Mutex::new(e))))
}

/// Loads uBlock-Origin-style resources (scriptlets and redirect bodies) from a JSON array of `Resource`s.
/// Resources are not part of a serialised engine, so this runs after every new/deserialize. Returns the count, or -1 on bad JSON.
#[no_mangle]
pub unsafe extern "C" fn mdx_use_resources(h: *mut Handle, json: *const c_char) -> i32 {
    if h.is_null() { return -1; }
    let Ok(res) = serde_json::from_str::<Vec<Resource>>(s(json)) else { return -1 };
    let n = res.len() as i32;
    let Ok(mut e) = (*h).0.lock() else { return -1 };
    e.use_resources(res);
    n
}

/// Like `mdx_check`, but 2 = answer with `*out` (a `data:` URL replacement body, free with `mdx_str_free`) instead of the request.
#[no_mangle]
pub unsafe extern "C" fn mdx_check_ex(h: *mut Handle, url: *const c_char, source: *const c_char, rtype: *const c_char, out: *mut *mut c_char) -> i32 {
    *out = std::ptr::null_mut();
    if h.is_null() { return 0; }
    let Ok(req) = Request::new(s(url), s(source), s(rtype), "GET") else { return 0 };
    let Ok(e) = (*h).0.lock() else { return 0 };
    let r = e.check_network_request(&req);
    if let Some(ref red) = r.redirect {
        if r.exception.is_none() {
            if let Ok(c) = CString::new(red.replace('\0', "")) { *out = c.into_raw(); return 2; }
        }
    }
    r.should_block() as i32
}

/// Scriptlet JS to run at document start on `url` (empty when no `##+js` rule applies). Free with `mdx_str_free`.
#[no_mangle]
pub unsafe extern "C" fn mdx_scriptlets(h: *mut Handle, url: *const c_char) -> *mut c_char {
    if h.is_null() { return std::ptr::null_mut(); }
    let Ok(e) = (*h).0.lock() else { return std::ptr::null_mut() };
    let r = e.url_cosmetic_resources(s(url));
    CString::new(r.injected_script.replace('\0', "")).map(CString::into_raw).unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests;
