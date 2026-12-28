use super::*;
use std::ffi::CString;

const RESOURCES: &str = include_str!("../../src/main/assets/filters/resources.json");

fn engine(rules: &str) -> *mut Handle {
    let r = CString::new(rules).unwrap();
    let h = unsafe { mdx_engine_new(r.as_ptr()) };
    let j = CString::new(RESOURCES).unwrap();
    assert!(unsafe { mdx_use_resources(h, j.as_ptr()) } > 100, "bundled resources must load");
    h
}

fn take(p: *mut c_char) -> String {
    if p.is_null() { return String::new(); }
    let v = unsafe { CStr::from_ptr(p) }.to_str().unwrap().to_owned();
    unsafe { mdx_str_free(p) };
    v
}

fn check(h: *mut Handle, url: &str, src: &str, ty: &str) -> (i32, String) {
    let (u, s_, t) = (CString::new(url).unwrap(), CString::new(src).unwrap(), CString::new(ty).unwrap());
    let mut out: *mut c_char = std::ptr::null_mut();
    let r = unsafe { mdx_check_ex(h, u.as_ptr(), s_.as_ptr(), t.as_ptr(), &mut out) };
    (r, take(out))
}

fn scriptlets(h: *mut Handle, url: &str) -> String {
    let u = CString::new(url).unwrap();
    take(unsafe { mdx_scriptlets(h, u.as_ptr()) })
}

#[test]
fn bundled_resources_cover_the_named_scriptlets_and_redirects() {
    let v: Vec<Resource> = serde_json::from_str(RESOURCES).unwrap();
    let have = |n: &str| v.iter().any(|r| r.name == n || r.aliases.iter().any(|a| a == n));
    for n in ["set", "set-constant", "json-prune", "abort-on-property-read", "abort-current-script", "noeval", "noop.js", "noopjs", "noop.css", "1x1.gif", "1x1-transparent.gif"] {
        assert!(have(n) || have(&format!("{n}.js")), "missing {n}");
    }
}

#[test]
fn scriptlet_rules_compile_and_emit_javascript_for_a_test_domain() {
    let h = engine("test-site.example##+js(set-constant, adsEnabled, false)\ntest-site.example##+js(json-prune, ads.slots)\ntest-site.example##+js(abort-on-property-read, __adblockDetector)\n");
    let js = scriptlets(h, "https://www.test-site.example/watch");
    assert!(!js.is_empty());
    assert!(js.contains("setConstant") && js.contains("\"adsEnabled\""), "{}", &js[..js.len().min(300)]);
    assert!(js.contains("jsonPrune"));
    assert!(js.contains("abortOnPropertyRead") || js.contains("abort-on-property-read"));
    // dependencies are inlined ahead of the call, so the script is self-contained
    assert!(js.contains("function safeSelf"));
    unsafe { mdx_engine_free(h) };
}

#[test]
fn scriptlets_do_not_leak_to_other_sites() {
    let h = engine("test-site.example##+js(set-constant, adsEnabled, false)\n");
    assert!(scriptlets(h, "https://other.example/").is_empty());
    assert!(scriptlets(h, "https://test-site.example.evil.com/").is_empty());
    unsafe { mdx_engine_free(h) };
}

#[test]
fn exception_rules_switch_scriptlets_off() {
    let h = engine("some.example,okay.example##+js(set-constant, adsEnabled, false)\nokay.example#@#+js(set-constant, adsEnabled, false)\n");
    assert!(!scriptlets(h, "https://some.example/").is_empty());
    assert!(scriptlets(h, "https://okay.example/").is_empty());
    unsafe { mdx_engine_free(h) };
}

#[test]
fn trusted_only_scriptlets_are_refused_for_list_rules() {
    let h = engine("t.example##+js(trusted-set-cookie, a, b)\n");
    assert!(scriptlets(h, "https://t.example/").is_empty());
    unsafe { mdx_engine_free(h) };
}

#[test]
fn redirect_rules_answer_with_a_valid_replacement_not_a_block() {
    let h = engine("||ads.example.net/ad.js$script,redirect=noopjs\n||ads.example.net/pixel.gif$image,redirect=1x1.gif\n||ads.example.net/s.css$stylesheet,redirect=noop.css\n||plain.example.net^$third-party\n");
    let (r, body) = check(h, "https://ads.example.net/ad.js", "https://site.example/", "script");
    assert_eq!(r, 2);
    assert!(body.starts_with("data:application/javascript;base64,"), "{body}");
    let (r, body) = check(h, "https://ads.example.net/pixel.gif", "https://site.example/", "image");
    assert_eq!(r, 2);
    assert!(body.starts_with("data:image/gif;base64,R0lGOD"), "{body}"); // GIF89a
    let (r, body) = check(h, "https://ads.example.net/s.css", "https://site.example/", "stylesheet");
    assert_eq!((r, body.starts_with("data:text/css;base64,")), (2, true));
    // an ordinary block rule is still a block, and an unrelated URL still passes
    assert_eq!(check(h, "https://plain.example.net/x.js", "https://site.example/", "script").0, 1);
    assert_eq!(check(h, "https://fine.example/x.js", "https://site.example/", "script").0, 0);
    unsafe { mdx_engine_free(h) };
}

#[test]
fn redirects_survive_a_serialize_round_trip_once_resources_are_reloaded() {
    let h = engine("||ads.example.net/ad.js$script,redirect=noopjs\ntest-site.example##+js(json-prune, ads)\n");
    let mut len = 0usize;
    let p = unsafe { mdx_serialize(h, &mut len) };
    assert!(!p.is_null() && len > 0);
    let h2 = unsafe { mdx_deserialize(p, len) };
    assert!(!h2.is_null());
    unsafe { mdx_buf_free(p, len) };
    // resources are not part of the snapshot: before reloading, the redirect cannot be served
    assert_eq!(check(h2, "https://ads.example.net/ad.js", "https://site.example/", "script").1, "");
    let j = CString::new(RESOURCES).unwrap();
    assert!(unsafe { mdx_use_resources(h2, j.as_ptr()) } > 0);
    assert_eq!(check(h2, "https://ads.example.net/ad.js", "https://site.example/", "script").0, 2);
    assert!(!scriptlets(h2, "https://test-site.example/").is_empty());
    unsafe { mdx_engine_free(h); mdx_engine_free(h2) };
}

#[test]
fn bad_resource_json_is_rejected_without_touching_the_engine() {
    let h = engine("||a.example^\n");
    let bad = CString::new("not json").unwrap();
    assert_eq!(unsafe { mdx_use_resources(h, bad.as_ptr()) }, -1);
    assert_eq!(check(h, "https://a.example/x", "https://site.example/", "script").0, 1);
    unsafe { mdx_engine_free(h) };
}

#[test]
fn path_rules_work_for_dev_hosts_without_a_public_suffix() {
    let h = engine("/mdxtest-ad.js$script,redirect=noopjs,third-party\n/mdxtest-blocked.js$script,third-party\n127.0.0.1##+js(set-constant, mdxFlag, 42)\n");
    assert_eq!(check(h, "http://localhost:8767/mdxtest-ad.js", "https://127.0.0.1/", "script").0, 2);
    assert_eq!(check(h, "http://localhost:8767/mdxtest-blocked.js", "https://127.0.0.1/", "script").0, 1);
    assert!(!scriptlets(h, "http://127.0.0.1:8767/p3.html").is_empty());
    unsafe { mdx_engine_free(h) };
}

#[test]
fn has_and_plain_rules_come_back_as_hide_selectors_and_has_text_is_left_for_kotlin_to_drop() {
    let mut set = FilterSet::new(false);
    set.add_filter_list("youtube.com###contents > ytd-rich-item-renderer:has(> ytd-ad-slot-renderer)\nyoutube.com##ytd-ad-slot-renderer\nyoutube.com##.foo:has-text(Sponsored)\n".to_owned(), ParseOptions::default());
    let e = Engine::new_with_filter_set(set);
    let r = e.url_cosmetic_resources("https://www.youtube.com/");
    assert!(r.hide_selectors.contains("ytd-ad-slot-renderer"));
    assert!(r.hide_selectors.contains("#contents > ytd-rich-item-renderer:has(> ytd-ad-slot-renderer)"));
    assert!(r.hide_selectors.contains(".foo:has-text(Sponsored)"), "the engine passes this through; CosmeticCss must filter it");
}

fn class_id(h: *mut Handle, url: &str, classes: &str, ids: &str) -> String {
    let (u, c, i) = (CString::new(url).unwrap(), CString::new(classes).unwrap(), CString::new(ids).unwrap());
    take(unsafe { mdx_class_id(h, u.as_ptr(), c.as_ptr(), i.as_ptr()) })
}

#[test]
fn generic_class_and_id_rules_are_found_from_what_the_page_has() {
    let h = engine("##.cc-window\n###cookie-banner\n##.gdpr > .popup\n###consent .box\nshop.example#@#.cc-window\n@@||plain.example^$generichide\n");
    let found = class_id(h, "https://news.example/", "cc-window\ngdpr\nunrelated", "cookie-banner\nconsent");
    let mut lines: Vec<&str> = found.lines().collect();
    lines.sort();
    assert_eq!(lines, vec!["#consent .box", "#cookie-banner", ".cc-window", ".gdpr > .popup"]);
    assert!(class_id(h, "https://news.example/", "unrelated", "nothing").is_empty());
    assert!(class_id(h, "https://news.example/", "", "").is_empty());
    // a site's exception and a $generichide exception are honoured
    assert!(class_id(h, "https://shop.example/", "cc-window", "").is_empty());
    assert!(class_id(h, "https://plain.example/", "cc-window", "cookie-banner").is_empty());
    unsafe { mdx_engine_free(h) };
}

#[test]
fn style_rules_come_back_as_selector_and_style_after_a_snapshot_too() {
    let h = engine("site.example##body:style(overflow: auto !important)\nsite.example##.x:remove()\nsite.example##.y\n");
    let mut len = 0usize;
    let p = unsafe { mdx_serialize(h, &mut len) };
    let h2 = unsafe { mdx_deserialize(p, len) };
    unsafe { mdx_buf_free(p, len) };
    let u = CString::new("https://site.example/").unwrap();
    for e in [h, h2] {
        assert_eq!(take(unsafe { mdx_style_rules(e, u.as_ptr()) }), "body\toverflow: auto !important");
    }
    let other = CString::new("https://other.example/").unwrap();
    assert!(take(unsafe { mdx_style_rules(h, other.as_ptr()) }).is_empty());
    unsafe { mdx_engine_free(h); mdx_engine_free(h2) };
}

/// The click scriptlet as the app registers it (CookieClicks.resourcesJson): it asks for permission bit 0.
fn click_resources() -> CString {
    const B64: &[u8] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::new();
    for c in include_bytes!("../../src/main/assets/filters/trusted-click-element.js").chunks(3) {
        let n = c.iter().enumerate().fold(0u32, |n, (i, b)| n | (*b as u32) << (16 - 8 * i));
        for i in 0..4 {
            out.push(if i <= c.len() { B64[(n >> (18 - 6 * i)) as usize & 63] as char } else { '=' });
        }
    }
    CString::new(format!(r#"[{{"name":"trusted-click-element.js","aliases":[],"kind":{{"mime":"application/javascript"}},"content":"{out}","permission":1}}]"#)).unwrap()
}

#[test]
fn the_click_scriptlet_runs_only_for_trusted_rules_also_after_a_snapshot() {
    let rules = CString::new("site.example##+js(trusted-click-element, button#reject\\, .second, , 500)\n").unwrap();
    let res = click_resources();
    let url = "https://www.site.example/";
    let plain = unsafe { mdx_engine_new(rules.as_ptr()) };
    let trusted = unsafe { mdx_engine_new_trusted(rules.as_ptr()) };
    let mut len = 0usize;
    let p = unsafe { mdx_serialize(trusted, &mut len) };
    let restored = unsafe { mdx_deserialize(p, len) };
    unsafe { mdx_buf_free(p, len) };
    for h in [plain, trusted, restored] {
        assert_eq!(unsafe { mdx_use_resources(h, res.as_ptr()) }, 1);
    }
    assert!(scriptlets(plain, url).is_empty(), "an ordinary list may not click");
    for h in [trusted, restored] {
        let js = scriptlets(h, url);
        assert!(js.contains("function mdxTrustedClick") && js.contains("mdxTrustedClick(\"button#reject, .second\", \"\", \"500\")"), "{js}");
        assert!(scriptlets(h, "https://other.example/").is_empty());
    }
    unsafe { mdx_engine_free(plain); mdx_engine_free(trusted); mdx_engine_free(restored) };
}

#[test]
fn a_panic_stops_at_the_boundary_and_the_engine_keeps_answering() {
    let h = engine("||a.example^\n");
    let gave = guard(-7, || {
        let _held = unsafe { lock(h) }; // panic while the engine is locked, which poisons it
        panic!("boom")
    });
    assert_eq!(gave, -7);
    assert_eq!(check(h, "https://a.example/x", "https://site.example/", "script").0, 1);
    unsafe { mdx_engine_free(h) };
}
