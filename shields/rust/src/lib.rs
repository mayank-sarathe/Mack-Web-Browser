//! C ABI over brave/adblock-rust (MPL-2.0). JNI glue lives in ../src/main/cpp/shields.c.
use adblock::lists::{FilterSet, ParseOptions};
use adblock::request::Request;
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
