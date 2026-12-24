/*
 * Mack Web Browser: chrome.* bridge for the bundled Material You New Tab (GPL-3.0, see NOTICE).
 * Loaded before every extension script. It implements only what the page calls and answers from the browser itself
 * through the `mackdexHome` channel; nothing here talks to the internet.
 */
(function () {
    "use strict";
    var H = window.mackdexHome; // injected by the browser for this origin only
    function send(m) { try { if (H) H.postMessage(m); } catch (e) { /* page keeps working without the browser */ } }

    // The Search With chips are gone: the dropdown inside the search bar is the only engine switch.
    try { if (localStorage.getItem("shortcutAmount") === null) localStorage.setItem("shortcutAmount", "0"); /* no stock presets: the browser list decides */ } catch (e) { /* storage blocked */ }
    try { localStorage.setItem("showShortcutSwitch", "true"); localStorage.setItem("chrome-footer-toast-shown", "true"); } // no Chrome-only banner
    catch (e) { /* storage blocked */ }

    // First run: the blueprint's blocks are on (the extension starts with them off). Anything the user changes later is kept.
    (function () {
        var d = { todoListCheckboxState: "checked", todoListDisplayStatus: "flex", googleAppsCheckboxState: "checked", googleAppsDisplayStatus: "flex",
                  aiToolsCheckboxState: "checked", aiToolsDisplayStatus: "flex", shortcutsCheckboxState: "checked", shortcutsDisplayStatus: "flex",
                  bookmarksCheckboxState: "checked", bookmarksDisplayStatus: "flex", bookmarkShowReadingListCheckboxState: "unchecked", hideTips: "true" };
        try { if (localStorage.getItem("mackdexMyInit") === null) { Object.keys(d).forEach(function (k) { if (localStorage.getItem(k) === null) localStorage.setItem(k, d[k]); }); localStorage.setItem("mackdexMyInit", "1"); } }
        catch (e) { /* storage blocked */ }
    })();

    // v2.0.1: the Bookmarks sidebar starts as a clean folder tree (list view, folder counts, no Recent / Favorites blocks); changes made later are kept.
    try {
        if (localStorage.getItem("mackdexBmInit2") === null) {
            localStorage.setItem("bookmarkGridCheckboxState", "unchecked"); localStorage.setItem("bookmarkShowFolderCountCheckboxState", "checked");
            localStorage.setItem("bookmarkShowRecentCheckboxState", "unchecked"); localStorage.setItem("bookmarkShowFavoritesCheckboxState", "unchecked");
            localStorage.setItem("mackdexBmInit2", "1");
        }
    } catch (e) { /* storage blocked */ }

    // ---- request/reply plumbing ----
    var listeners = [];
    window.mackdexSend = send;
    window.mackdexOn = function (fn) { listeners.push(fn); };
    var pending = {}, nextId = 1, suggestWait = null, iconCache = {}, iconWaiters = {};
    function lastError(msg, cb, arg) {
        chrome.runtime.lastError = msg ? { message: msg } : null;
        try { cb && cb(arg); } finally { chrome.runtime.lastError = null; }
    }
    // Chromium gives a promise when no callback is passed: do the same.
    function api(fn) {
        return function () {
            var args = Array.prototype.slice.call(arguments), cb = typeof args[args.length - 1] === "function" ? args.pop() : null;
            if (cb) { fn(args, function (err, res) { lastError(err, cb, res); }); return undefined; }
            return new Promise(function (ok, no) { fn(args, function (err, res) { err ? no(new Error(err)) : ok(res); }); });
        };
    }
    function bm(op) {
        return api(function (args, done) {
            var id = nextId++; pending[id] = done;
            send("bm:" + JSON.stringify({ id: id, op: op, args: args }));
        });
    }
    function event() { return { addListener: function () {}, removeListener: function () {}, hasListener: function () { return false; } }; }

    if (H) H.onmessage = function (ev) {
        var m; try { m = JSON.parse(ev.data); } catch (e) { return; }
        if (m.type === "bm" && pending[m.id]) { var d = pending[m.id]; delete pending[m.id]; m.ok ? d(null, m.result) : d(m.error || "Failed"); }
        else if (m.type === "suggest" && suggestWait && suggestWait.q === m.q) { var w = suggestWait; suggestWait = null; w.ok(m.items || []); }
        else if (m.type === "my" || m.type === "newtab") { listeners.forEach(function (fn) { try { fn(m); } catch (e) { console.error(e); } }); }
        else if (m.type === "icons" && m.icons) {
            Object.keys(m.icons).forEach(function (h) {
                iconCache[h] = m.icons[h];
                (iconWaiters[h] || []).forEach(function (img) { img.src = m.icons[h]; img.dataset.mdIcon = "default"; });
                delete iconWaiters[h];
            });
            listeners.forEach(function (fn) { try { fn({ type: "icons", icons: m.icons }); } catch (e) { console.error(e); } });
        }
    };

    // ---- window.chrome ----
    var granted = { bookmarks: true, favicon: true, readingList: true, storage: true };
    var chromeApi = {
        runtime: {
            id: "mackdex-material-you", lastError: null,
            getURL: function (p) { return location.origin + "/assets/material-you/" + String(p || "").replace(/^\/+/, ""); },
            getManifest: function () { return { version: "3.3.1209", manifest_version: 3, name: "Material You New Tab" }; },
            sendMessage: function () { var cb = arguments[arguments.length - 1]; if (typeof cb === "function") cb(undefined); },
            setUninstallURL: function () {}, onMessage: event(), onInstalled: event(),
        },
        bookmarks: {
            getTree: bm("getTree"), getRecent: bm("getRecent"), get: bm("get"), create: bm("create"),
            remove: bm("remove"), removeTree: bm("removeTree"), update: bm("update"), move: bm("move"),
            onCreated: event(), onRemoved: event(), onChanged: event(), onMoved: event(),
        },
        tabs: {
            create: api(function (a, done) { var o = a[0] || {}; if (o.url) send("tab:" + o.url); done(null, { id: 2, url: o.url }); }),
            update: api(function (a, done) { var o = a[a.length - 1] || {}; if (o.url) send("open:" + o.url); done(null, { id: 1, url: o.url }); }),
            getCurrent: api(function (a, done) { done(null, { id: 1 }); }),
            query: api(function (a, done) { done(null, []); }),
        },
        search: { query: api(function (a, done) { var o = a[0] || {}; if (o.text) send("open:" + o.text); done(null); }) },
        permissions: {
            // Only what the page needs for bookmarks and their icons; website access is never granted.
            request: api(function (a, done) {
                var p = a[0] || {}, perms = p.permissions || [], origins = p.origins || [];
                done(null, origins.length === 0 && perms.every(function (x) { return granted[x]; }));
            }),
            contains: api(function (a, done) { var p = a[0] || {}; done(null, (p.origins || []).length === 0 && (p.permissions || []).every(function (x) { return granted[x]; })); }),
        },
        readingList: { // the browser has no reading list: an empty one, so the page hides it
            query: api(function (a, done) { done(null, []); }), addEntry: api(function (a, done) { done(null); }),
            updateEntry: api(function (a, done) { done(null); }), removeEntry: api(function (a, done) { done(null); }),
            onEntryAdded: event(), onEntryUpdated: event(), onEntryRemoved: event(),
        },
        commands: { getAll: api(function (a, done) { done(null, []); }), onCommand: event() },
    };
    window.chrome = chromeApi;

    // ---- search suggestions: the browser answers, and only when its own Search suggestions switch is on ----
    window.mackdexSuggest = function (q) {
        return new Promise(function (ok) { suggestWait = { q: q, ok: ok }; send("suggest:" + q); setTimeout(function () { if (suggestWait && suggestWait.q === q) { suggestWait = null; ok([]); } }, 4000); });
    };

    // ---- site icons from the browser's own icon store; "" until one exists, and then the image updates itself ----
    window.mackdexFavicon = function (host, img) {
        host = String(host || "").replace(/^www\./, "");
        if (!host) return "";
        if (iconCache[host]) return iconCache[host];
        if (img) (iconWaiters[host] = iconWaiters[host] || []).push(img);
        send("fav:" + host);
        return "";
    };

    // ---- Classic / Material You switch: the compact sticky header of the page's Customize menu ----
    document.addEventListener("DOMContentLoaded", function () {
        var cont = document.querySelector(".menuBar .menuCont");
        if (!cont) return;
        var bar = document.createElement("div");
        bar.id = "mackdexLayoutSwitch"; bar.className = "mdx-head";
        bar.innerHTML = '<div class="mdx-seg mdx-seg2" role="radiogroup" aria-label="Start page"><button type="button" role="radio" aria-checked="false" data-k="off">Classic</button>' +
            '<button type="button" role="radio" aria-checked="true" data-k="on" class="on">Material You</button></div><button type="button" class="mdx-x" aria-label="Close customize">\u00d7</button>';
        Array.prototype.forEach.call(bar.querySelectorAll(".mdx-seg button"), function (b) {
            b.onclick = function () { send("my:" + b.getAttribute("data-k")); };
        });
        bar.querySelector(".mdx-x").onclick = function () { var m = document.getElementById("menuButton"); if (m) m.click(); };
        cont.insertBefore(bar, cont.firstChild);
    });
})();
