/*
 * Mack Web Browser layer for the bundled Material You New Tab (GPL-3.0, see NOTICE). Loaded after every extension script.
 * Everything shown here comes from the browser through the `my` message and is redrawn in place when it changes: Shields figures and
 * daily totals, the Turbo setting, the live downloads, the sharing state, Meetings, search engines, theme, the trio style, the clock switch, the tab layout.
 * Nothing here talks to a network.
 */
(function () {
    "use strict";
    var send = window.mackdexSend || function () {};
    var $ = function (id) { return document.getElementById(id); };
    var root = document.documentElement;
    function h(tag, cls, html) { var e = document.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; }
    function tx(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
    function esc(s) { return String(s == null ? "" : s).replace(/[&<>"]/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]; }); }
    function ls(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
    function lset(k, v) { try { localStorage.setItem(k, v); } catch (e) { /* blocked */ } }
    function all(sel, r) { return Array.prototype.slice.call((r || document).querySelectorAll(sel)); }
    // The page's own words in the app's language (mack-words.js): _t for a phrase, _f for one with places, h_ for a phrase put into markup.
    var _t = window._t || function (s) { return s; }, _f = window._f || function (s) { return s; };
    function h_(s) { return esc(_t(s)); }
    // What index.html writes in Mack's own blocks, and what the page's language files leave in English, before anything of the user's is drawn.
    if (window._apply) { ["bookmarkSidebar", "editBookmarkModal", "searchbar", "menuBar", "mdxPanel", "mackdexStatsSlot"].forEach(function (id) { window._apply(document.getElementById(id)); });
        var tools = document.getElementById("mdxCorners"); if (tools) tools.setAttribute("aria-label", window._t("Tools")); }
    function setText(e, t) { if (e && e.textContent !== t) e.textContent = t; }
    function fmt(n) { try { return Number(n).toLocaleString(root.lang || "en"); } catch (e) { return String(n); } }
    // very large counts stay inside their tile: 1,234,567 is drawn as 1.2M
    function fmtCount(n) {
        n = Number(n) || 0;
        if (n < 100000) return fmt(n);
        try { return new Intl.NumberFormat(root.lang || "en", { notation: "compact", maximumFractionDigits: 1 }).format(n); } catch (e) { return fmt(n); }
    }
    var state = null;                       // null until the browser has answered: nothing is drawn in place of real numbers
    var cv = $("mdxCanvas"), F = "wide", W = 0, H = 0;

    // ------------------------------------------------------------------ Phone parts: what a phone shows upright (html.mdx-port) and on its side
    // (html.mdx-land) is the user's choice, one switch per part in Customize > Phone layout. The choices live in this page's own storage,
    // localStorage.mdxPhoneParts = {"port":{...},"land":{...}}, holding only what differs from the defaults below (the page as it was:
    // everything but the search box upright; the search box, Meetings and Customize on its side). Nothing is sent to the browser. A part
    // the browser's own "Show on this page" switch hides stays hidden in every form, and Customize itself is not a part: it is always there.
    var PARTS = [["clock", "Clock"], ["greet", "Greeting and date"], ["trio", "Shields, Turbo and sharing"], ["meet", "Meeting shortcuts"], ["search", "Search box"],
        ["todo", "To-Do"], ["projects", "Projects"], ["bookmarks", "Bookmarks"], ["apps", "Apps"], ["ai", "AI tools"]];
    var PART_DEF = {
        port: { clock: true, greet: true, trio: true, meet: true, search: false, todo: true, projects: true, bookmarks: true, apps: true, ai: true },
        land: { clock: false, greet: false, trio: false, meet: true, search: true, todo: false, projects: false, bookmarks: false, apps: false, ai: false }
    };
    var parts = (function () {
        var p = { port: {}, land: {} };
        try {
            var j = JSON.parse(ls("mdxPhoneParts") || "{}");
            ["port", "land"].forEach(function (f) { var o = j && j[f]; if (o && typeof o === "object") PARTS.forEach(function (d) { if (typeof o[d[0]] === "boolean" && o[d[0]] !== PART_DEF[f][d[0]]) p[f][d[0]] = o[d[0]]; }); });
        } catch (e) { /* unreadable: the defaults */ }
        return p;
    })();
    function partOn(form, k) { var v = parts[form][k]; return typeof v === "boolean" ? v : PART_DEF[form][k]; }
    function setPart(form, k, on) { if (on === PART_DEF[form][k]) delete parts[form][k]; else parts[form][k] = on; lset("mdxPhoneParts", JSON.stringify(parts)); }
    function phoneForm() { return root.classList.contains("mdx-port") ? "port" : root.classList.contains("mdx-land") ? "land" : ""; }
    function partShown(k) { var f = phoneForm(); return !f || partOn(f, k); }   // tablets and large screens have no parts: everything is shown
    var DOTS = "\u2022\u2022\u2022";
    // The two status chips keep the shared Kotlin handler (ChipsController): the page only draws their state and sends chip:<key>.
    var CHIP_KEYS = ["gpc", "mackdex"];
    function chip(k) { if (CHIP_KEYS.indexOf(k) >= 0) send("chip:" + k); }

    // ------------------------------------------------------------------ Icons. The Mack mark is always the real logo image, never a drawn letter.
    var IC = {
        shield: '<path d="M12 3l7 3v5c0 4.500-3 8-7 10-4-2-7-5.500-7-10V6z"/>',
        lanes: '<path d="M3 7h10M3 12h18M3 17h14"/>',
        screen: '<path d="M3 5h18v11H3zM8 20h8M12 16v4M12 13V8.500m-2.500 2.300L12 8.300l2.500 2.500"/>',
        search: '<circle cx="11" cy="11" r="6.500"/><path d="M20 20l-4.200-4.200"/>',
        bookmark: '<path d="M6 4h12v16l-6-4-6 4z"/>',
        todo: '<path d="M4 6l1.500 1.500L8 5M4 12l1.500 1.500L8 11M4 18l1.500 1.500L8 17M11.500 6H20M11.500 12H20M11.500 18H20"/>',
        apps: '<path d="M6 6v.010M12 6v.010M18 6v.010M6 12v.010M12 12v.010M18 12v.010M6 18v.010M12 18v.010M18 18v.010" stroke-width="2.800"/>',
        ai: '<path d="M11 3l1.900 5.600 5.600 1.900-5.600 1.900L11 18l-1.900-5.600-5.600-1.900 5.600-1.900zM18.500 15.500l.800 2.200 2.200.800-2.200.800-.800 2.200-.800-2.200-2.200-.800 2.200-.800z"/>',
        customize: '<path d="M4 7h9m4 0h3M4 17h3m4 0h9M15 5v4M9 15v4"/>',
        heart: '<path d="M12 20s-7-4.400-7-10a4 4 0 0 1 7-2.500A4 4 0 0 1 19 10c0 5.600-7 10-7 10z"/>',
        close: '<path d="M6 6l12 12M18 6L6 18"/>', check: '<path d="M5 12.500l4.500 4.500L19 7.500"/>', plus: '<path d="M12 5v14M5 12h14"/>',
        info: '<circle cx="12" cy="12" r="8.500"/><path d="M12 11v5.500M12 7.800v.010"/>', warn: '<path d="M12 4l9 16H3zM12 10v4.500M12 17.300v.010"/>',
        priv: '<path d="M4 13c0-5 2-8 3.500-8 1 0 1.500 1 4.500 1s3.500-1 4.500-1C18 5 20 8 20 13M2.500 13h19"/><circle cx="8" cy="17" r="2"/><circle cx="16" cy="17" r="2"/>',
        eye: '<path d="M2.500 12S6 5.500 12 5.500 21.500 12 21.500 12 18 18.500 12 18.500 2.500 12 2.500 12z"/><circle cx="12" cy="12" r="2.800"/>',
        star: '<path d="M12 4l2.400 5 5.400.700-4 3.800 1 5.500L12 16.400 7.200 19l1-5.500-4-3.800 5.400-.700z"/>',
        pause: '<path d="M9 6v12M15 6v12"/>', retry: '<path d="M5.500 12a6.500 6.500 0 1 1 2 4.700M5.500 18v-4.200h4.200"/>',
        chev: '<path d="M9 6l6 6-6 6"/>', play: '<path d="M8 5.500l10.500 6.500L8 18.500z"/>', link: '<path d="M10 14a4 4 0 0 0 5.700 0l3-3a4 4 0 0 0-5.700-5.700l-1 1M14 10a4 4 0 0 0-5.700 0l-3 3a4 4 0 0 0 5.700 5.700l1-1"/>'
    };
    function ic(n, cls) { return '<svg class="mdx-i' + (cls ? " " + cls : "") + '" viewBox="0 0 24 24" aria-hidden="true">' + (IC[n] || "") + "</svg>"; }
    var LOGO = "images/brand_logo_clear.webp";
    function logoImg() { var im = document.createElement("img"); im.className = "mdx-logo"; im.alt = ""; im.src = LOGO; im.decoding = "async"; return im; }

    // ------------------------------------------------------------------ Page form: the layout answers to the page's own size, not the window's
    // (beside side tabs the page is narrower than the screen). phone: under 600 dp, or a short narrow page (a split screen); col: tablet
    // portrait; wide: everything else. preload.js uses the same rule before first paint.
    function formOf(w, hh) { return w < 600 || (w < 880 && hh < 560) ? "phone" : (hh > w || w < 880) ? "col" : "wide"; }
    // One more case, decided in layout(): a page no taller than 400 dp and wider than it is tall is a phone on its side, however wide the
    // phone is (915 and 932 dp phones too), and gets the phone form (Classic draws its own short form at the same height). It never
    // applies while the browser says the window is on a large screen (`big` in the `my` message: an external display through MackDex), and an open
    // keyboard, which shortens any page, cannot turn a tablet into a phone: while one is up the rule only keeps a phone a phone.
    function bigScreen() { return !!(state && state.big === true); }
    // The device itself must be a phone (its screen under 600 dp on the short side): a tablet whose page is made short by the keyboard of
    // the browser's address bar, or by a split window, keeps its own layout.
    function phoneScreen() { try { return Math.min(screen.width, screen.height) < 600; } catch (e) { return true; } }
    function shortPhone(w, hh) { return hh <= 400 && w > hh && !bigScreen() && phoneScreen() && (!root.classList.contains("mdx-kb") || F === "phone"); }
    function trioSetting() { var t = state && state.trio; return t === "compact" || t === "expanded" ? t : "auto"; }
    // Three tiles need 660 dp of row: under 1000 dp in landscape (and under 708 dp in the column form) Compact is used whatever the setting says.
    function trioRoom() { return F === "phone" ? true : F === "wide" ? W >= 1000 : W - 48 >= 660; }
    function trioWant() { var t = trioSetting(); if (t === "auto") t = F === "phone" ? "compact" : "expanded"; return t === "expanded" && trioRoom() ? "expanded" : "compact"; }

    // ------------------------------------------------------------------ The trio: Shields, Turbo, sharing. One component, two styles, one ribbon.
    var trio = $("mdxTrio"), T = { mode: "", sig: "", open: 0, tab: 0, timer: 0 };
    (function () { var o = parseInt(ls("mdxTrioOpen"), 10); if (o >= 0 && o <= 2) { T.open = o; T.tab = o; } })();
    var SHARE = {
        label: { t: "No app needed", s: "to share your screen", mini: "No app needed", btn: "How it works", cls: "q", ico: "" },
        available: { t: "Available", s: "on this device", mini: "Available", btn: "How it works", cls: "q", ico: ic("check", "cok") },
        needs: { t: "Needs permission", s: "Notifications are off", mini: "Needs a fix", btn: "Fix", cls: "", ico: ic("warn", "cw") },
        live: { t: "Sharing now", s: "", mini: "Live now", btn: "Stop", cls: "live", ico: ic("screen", "c3") }
    };
    var NEEDS = { permission: ["Needs permission", "Notifications are off"], webview: ["Update WebView", "Version too old"], mackdex: ["Needs MackDex", "Not connected"] };
    // The sharing state the browser vouches for. Without one the page says "No app needed" and nothing more: it never calls sharing ready or available on its own word.
    function shareNow() {
        var sh = (state && state.share) || {}, k = SHARE[sh.state] ? sh.state : "label", d = SHARE[k], t = _t(d.t), s = _t(d.s);
        if (k === "needs" && NEEDS[sh.reason]) { t = _t(NEEDS[sh.reason][0]); s = _t(NEEDS[sh.reason][1]); }
        if (k === "live") s = sh.host ? String(sh.host) : _t("in this browser");
        return { k: k, t: t, s: s, mini: _t(d.mini), btn: _t(d.btn), cls: d.cls, ico: d.ico };
    }
    function turboNow() { var t = (state && state.turbo) || {}; return { n: Math.max(1, Math.min(32, parseInt(t.connections, 10) || 1)), mode: t.mode || "", threads: t.threads, choices: t.choices || [], known: !!(state && state.turbo && state.turbo.mode) }; }
    var DL = { t: 0, last: 0, watch: false, tileSig: "", rows: {} };   // the Turbo panel's live list: paint timer, watch flag, one reused row per download
    // Live downloads (`downloads` in the state, and the `dl` message while the Turbo panel is open). null = the browser has not said.
    function dlNow() { var d = state && state.downloads; return d && typeof d === "object" && Array.isArray(d.active) ? d : null; }
    // run: moving now; paused: stopped by the user; n: everything unfinished (a download held for Wi-Fi or the network, or queued, is "waiting")
    function dlWork() {
        var d = dlNow(); if (!d) return { run: 0, paused: 0, n: 0 };
        var held = d.active.filter(function (a) { return a.stage === "waiting"; }).length;
        return { run: Math.max(0, d.running | 0), paused: Math.max(0, (d.paused | 0) - held), n: d.active.length + Math.max(0, d.more | 0) };
    }
    // the Turbo tile's caption: what is happening now, else what the setting allows
    function turboCap(tb) { var w = dlWork(); return w.run ? _f("%1$s downloading", w.run) : w.n ? _f(w.paused === w.n ? "%1$s paused" : "%1$s waiting", w.n) : !tb.known ? "" : tb.n <= 1 ? _t("1 connection") : _f("up to %1$s connections", tb.n); }
    function daysNow() { var d = (state && state.shieldDays) || []; return d.map(function (v) { return Math.max(0, Number(v) || 0); }).slice(-7); }
    function chev(panel, label) { return '<button type="button" class="mdx-ib48" data-open="' + panel + '" aria-haspopup="dialog" aria-label="' + h_(label) + '"><span>' + ic("chev") + "</span></button>"; }
    function gpcChip() { return '<button type="button" class="mdx-chip" data-gpc><i class="mdx-dot" data-b="gpcdot"></i><span data-b="gpc"></span></button>'; }
    function turboSeg() { return '<div class="mdx-seg" data-turbo role="radiogroup" aria-label="' + h_("Connections per download") + '"></div>'; }
    function countBody() { return '<span class="mdx-n mdx-num" data-b="n"></span><span class="mdx-two"><b>' + h_("blocked today") + '</b><span data-b="sv"></span></span>'; }
    var TRIO_HTML = {
        // wide, Expanded: three equal tiles; rows are header, body, the ribbon band, footer
        "wide-expanded": function () {
            return '<div class="mdx-tl" data-k="0"><div class="mdx-hd">' + ic("shield", "c1") + '<span class="mdx-t" data-b="st">' + h_("Shields") + '</span><span class="mdx-end">' + chev("shields", "Open Shields") + '</span></div>' +
                '<div class="mdx-bd">' + countBody() + '</div><div class="mdx-band"></div><div class="mdx-ft">' + gpcChip() + '<span data-b="lcap"></span></div></div>' +
                '<div class="mdx-tl" data-k="1"><div class="mdx-hd">' + ic("lanes", "c2") + '<span class="mdx-t" data-hd="turbo">' + h_("Turbo downloads") + '</span><span class="mdx-end">' + chev("turbo", "Open Turbo downloads") + '</span></div>' +
                '<div class="mdx-bd">' + turboSeg() + '</div><div class="mdx-band"></div><div class="mdx-ft"><span data-b="tcap"></span></div></div>' +
                '<div class="mdx-tl" data-k="2"><div class="mdx-hd">' + ic("screen", "c3") + '<span class="mdx-t">' + h_("Screen sharing") + '</span><span class="mdx-end" data-b="shh"></span></div>' +
                '<div class="mdx-bd" data-b="shf" data-nohow="1"></div><div class="mdx-band"></div><div class="mdx-ft"></div></div>';
        },
        // wide, Compact: one surface open, two closed; tap a closed one to open it
        "wide-compact": function () {
            function sg(k, show, mini, full) { return '<div class="mdx-sg" data-k="' + k + '"><button type="button" class="mdx-cover" data-cover="' + k + '" aria-expanded="false" aria-label="' + esc(_f("Show %1$s", _t(show))) + '"></button><div class="mdx-mini">' + mini + '</div><div class="mdx-full">' + full + "</div></div>"; }
            return sg(0, "Shields", ic("shield", "c1") + '<b class="mdx-num" data-b="n"></b><span>' + h_("Shields") + '</span>',
                    '<div class="mdx-hd">' + ic("shield", "c1") + '<span class="mdx-t" data-b="st">' + h_("Shields") + '</span><span class="mdx-end">' + gpcChip() + chev("shields", "Open Shields") + '</span></div><div class="mdx-bd">' + countBody() + "</div>") +
                sg(1, "Turbo downloads", ic("lanes", "c2") + '<b data-b="tv"></b><span data-b="tl">' + h_("Turbo") + '</span>',
                    '<div class="mdx-hd">' + ic("lanes", "c2") + '<span class="mdx-t" data-hd="turbo">' + h_("Turbo downloads") + '<small data-b="tcap"></small></span><span class="mdx-end">' + chev("turbo", "Open Turbo downloads") + '</span></div><div class="mdx-bd">' + turboSeg() + "</div>") +
                sg(2, "screen sharing", ic("screen", "c3") + '<b>' + h_("Sharing") + '</b><span data-b="shm"></span>',
                    '<div class="mdx-hd">' + ic("screen", "c3") + '<span class="mdx-t">' + h_("Screen sharing") + '</span><span class="mdx-end">' + chev("sharing", "How screen sharing works") + '</span></div><div class="mdx-bd" data-b="shf"></div>');
        },
        // phone, Compact: three tabs, the ribbon band as the indicator, one tray
        "phone-compact": function () {
            function tab(k, b, s) { return '<button type="button" class="mdx-tb3" role="tab" id="mdxTab' + k + '" aria-controls="mdxTray' + k + '" data-t="' + k + '"><b>' + b + "</b>" + s + "</button>"; }
            return '<div class="mdx-tabs3" role="tablist" aria-label="' + h_("Shields, Turbo and screen sharing") + '">' +
                tab(0, ic("shield", "c1") + '<span class="mdx-num" data-b="n"></span>', "<span>" + h_("Shields") + "</span>") + tab(1, ic("lanes", "c2") + '<span data-b="tv"></span>', '<span data-b="tl">' + h_("Turbo") + '</span>') +
                tab(2, ic("screen", "c3") + h_("Sharing"), '<span data-b="shm"></span>') + '</div><div class="mdx-band3"></div><div class="mdx-tray">' +
                '<div role="tabpanel" id="mdxTray0" aria-labelledby="mdxTab0"><span class="mdx-two"><b>' + h_("blocked today") + '</b><span data-b="sv"></span></span>' + gpcChip() + chev("shields", "Open Shields") + "</div>" +
                '<div role="tabpanel" id="mdxTray1" aria-labelledby="mdxTab1">' + turboSeg() + chev("turbo", "Open Turbo downloads") + "</div>" +
                '<div role="tabpanel" id="mdxTray2" aria-labelledby="mdxTab2" data-b="shf"></div></div>';
        },
        // phone, Expanded: the ribbon band on top, then one row per promise with the selector always there
        "phone-expanded": function () {
            return '<div class="mdx-band3"></div>' +
                '<div class="mdx-pr">' + ic("shield", "c1") + '<span class="mdx-two"><b><span class="mdx-num" data-b="n"></span>&nbsp;' + h_("blocked today") + '</b><span data-b="svg"></span></span>' + chev("shields", "Open Shields") + "</div>" +
                '<div class="mdx-pr">' + ic("lanes", "c2") + turboSeg() + chev("turbo", "Open Turbo downloads") + "</div>" +
                '<div class="mdx-pr">' + ic("screen", "c3") + '<span class="mdx-sharefull" data-b="shf"></span></div>';
        }
    };
    function buildTrio() {
        if (!trio) return;
        var mode = (F === "phone" ? "phone" : "wide") + "-" + trioWant();
        if (T.mode === mode) return;
        T.mode = mode; T.sig = "";
        trio.className = (F === "phone" ? "mdx-trio3" : "mdx-trio" + (mode === "wide-expanded" ? " exp" : "")) + (state ? "" : " mdx-wait");
        trio.innerHTML = TRIO_HTML[mode]();
        (trio.querySelector(".mdx-band3") || trio).insertAdjacentHTML("beforeend", '<svg class="mdx-thread" aria-hidden="true"></svg>');   // the ribbon
        T.turboSig = "";
    }
    function fillTrio() {
        if (!trio) return;
        buildTrio();
        trio.classList.toggle("mdx-wait", !state);
        var p = (state && state.privacy) || {}, shown = p.visible !== false, on = p.protected !== false, tb = turboNow(), sh = shareNow(), days = daysNow();
        var g = state && state.chips && state.chips.gpc, gOn = !!g && g.state === "on", gText = g ? _t(g.label || (gOn ? "GPC on" : "GPC off")) : "";
        var saved = state ? _f("%1$s saved", shown ? (p.dataToday || "0 KB") + " \u00b7 " + (p.timeToday || "0 s") : DOTS) : "";
        trio.classList.toggle("mdx-paused", !!state && !on);
        var work = dlWork(); trio.classList.toggle("mdx-busy", work.run > 0); DL.tileSig = work.run + "|" + work.paused + "|" + work.n;
        all("[data-b]", trio).forEach(function (e) {
            switch (e.getAttribute("data-b")) {
                case "n": setText(e, state ? (shown ? fmtCount(p.today || 0) : DOTS) : ""); break;
                case "st": setText(e, state && !on ? _t("Shields paused") : _t("Shields")); break;
                case "sv": setText(e, saved); break;
                case "svg": setText(e, saved + (gText ? " \u00b7 " + gText : "")); break;
                case "gpc": setText(e, gText); break;
                case "gpcdot": e.hidden = !gOn; break;
                case "lcap": setText(e, !state ? "" : days.length >= 7 ? _t("last 7 days") : days.length >= 2 ? _f("last %1$s days", days.length) : _t("today")); break;
                case "tv": setText(e, tb.mode); break;
                case "tcap": setText(e, turboCap(tb)); break;
                case "tl": setText(e, work.run ? _f("%1$s downloading", work.run) : _t("Turbo")); break;
                case "shm": setText(e, sh.mini); break;
                case "shf": case "shh": fillShare(e, sh); break;
            }
        });
        all("[data-gpc]", trio).forEach(function (b) { b.hidden = !gText; b.setAttribute("aria-label", gText ? _f("%1$s. Global Privacy Control details", gText) : _t("Global Privacy Control")); });
        // the selector is drawn from the browser's own list of choices; nothing is selected until the setting is known
        var tsig = JSON.stringify([tb.choices, tb.threads]);
        if (T.turboSig !== tsig) {
            T.turboSig = tsig;
            all("[data-turbo]", trio).forEach(function (seg) {
                seg.innerHTML = tb.choices.map(function (c) { return '<button type="button" role="radio" data-threads="' + esc(c.k) + '" aria-checked="' + (c.k === tb.threads) + '"' + (String(c.label).length > 4 ? " data-wide" : "") + ">" + esc(c.label) + "</button>"; }).join("");
            });
        }
        if (F !== "phone" && T.mode === "wide-compact") all(".mdx-sg", trio).forEach(function (s, i) { var x = i === T.open; s.setAttribute("data-x", String(x)); var c = s.querySelector(".mdx-cover"); c.setAttribute("aria-expanded", String(x)); c.tabIndex = x ? -1 : 0; s.querySelector(".mdx-full").inert = !x; });
        if (T.mode === "phone-compact") {
            all(".mdx-tb3", trio).forEach(function (b, i) { b.setAttribute("aria-selected", String(i === T.tab)); b.tabIndex = i === T.tab ? 0 : -1; });
            all(".mdx-tray > div", trio).forEach(function (d, i) { d.classList.toggle("on", i === T.tab); d.inert = i !== T.tab; });
        }
        drawTrio(false);
    }
    function fillShare(e, sh) {
        var head = e.getAttribute("data-b") === "shh", how = sh.k === "label" || sh.k === "available";
        var sig = sh.k + "|" + sh.t + "|" + sh.s + "|" + T.mode; if (e.getAttribute("data-sig") === sig) return; e.setAttribute("data-sig", sig);
        var act = '<button type="button" class="mdx-btn ' + sh.cls + '" data-share-act="' + sh.k + '">' + esc(sh.btn) + "</button>";
        if (head) { e.innerHTML = how ? chev("sharing", "How screen sharing works") : act; return; }
        e.innerHTML = '<span class="mdx-two"><b>' + sh.ico + esc(sh.t) + "</b><span>" + esc(sh.s) + "</span></span>" + (e.hasAttribute("data-nohow") ? "" : act);
    }
    // The ribbon: one inline SVG over the row. Shields = straight segments through the real daily totals (flat with fewer than two days),
    // Turbo = exactly as many lanes as the setting, sharing = a line into a ring whose shape follows the state. Redrawn only when one of those,
    // the size or the style changes; never per frame. Colours are CSS variables, so a theme change needs no redraw.
    var gid = 0;
    function drawThread(svg, segs, o) {
        var ym = o.ym, Wd = o.w, SW = o.sw, id = "mdxth" + (++gid), days = o.days, n = o.lanes, shs = o.share;
        var out = '<defs><linearGradient id="' + id + '" x1="0" y1="0" x2="' + Wd + '" y2="0" gradientUnits="userSpaceOnUse"><stop offset="0" style="stop-color:var(--shields)"/><stop offset=".5" style="stop-color:var(--turbo)"/><stop offset="1" style="stop-color:var(--share)"/></linearGradient></defs>';
        var st = 'fill="none" stroke="url(#' + id + ')" stroke-linecap="round" stroke-linejoin="round"';
        segs.forEach(function (g, k) {
            var x0 = g.x0, x1 = g.x1, big = g.big, dim = o.sel != null && o.sel !== k ? ' opacity=".4"' : "", s = "";
            if (k === 0) {
                var xs = x0 + 14;
                if (big && g.cap) { s += '<text x="' + (x0 + 16) + '" y="' + (ym + 4) + '">' + esc(days.length >= 2 ? _f("%1$s days", days.length) : _t("Today")) + "</text>"; xs = x0 + 16 + 50; }
                if (days.length >= 2) {
                    var xe = x1 - 22, mx = Math.max.apply(null, days) || 1, hh = big ? 26 : 20, last = days.length - 1;
                    var pts = days.map(function (v, i) { return [xs + i * (xe - xs) / last, ym + hh / 2 - (v / mx) * hh]; });
                    s += "<path " + st + ' stroke-width="' + SW + '" d="M' + pts.map(function (p) { return p[0].toFixed(1) + " " + p[1].toFixed(1); }).join("L") + "Q" + (x1 - 6) + " " + pts[last][1].toFixed(1) + " " + x1 + " " + ym + '"/>';
                    s += pts.map(function (p, i) { return '<circle cx="' + p[0].toFixed(1) + '" cy="' + p[1].toFixed(1) + '" r="' + (i === last ? SW + 1.2 : SW * .75) + '" style="fill:var(--shields)"/>'; }).join("");
                } else s += "<path " + st + ' stroke-width="' + SW + '" d="M' + xs + " " + ym + "H" + x1 + '"/>';
            }
            if (k === 1) {
                var span = n === 1 ? 0 : (big ? (n > 8 ? 34 : 30) : 22), lead = Math.min(36, (x1 - x0) * .28), lw = n === 1 ? SW : n <= 4 ? SW * .7 : n <= 8 ? SW * .5 : (big ? 1.15 : .8);
                for (var i = 0; i < n; i++) {
                    var y = (n === 1 ? ym : ym - span / 2 + i * span / (n - 1)).toFixed(1);
                    s += "<path " + st + ' stroke-width="' + lw + '" d="M' + x0 + " " + ym + "C" + (x0 + lead * .5) + " " + ym + " " + (x0 + lead * .5) + " " + y + " " + (x0 + lead) + " " + y + "H" + (x1 - lead) + "C" + (x1 - lead * .5) + " " + y + " " + (x1 - lead * .5) + " " + ym + " " + x1 + " " + ym + '"/>';
                    // a download is running: light gaps travel along every lane (still under reduced motion: the caption says "downloading")
                    if (o.busy) s += '<path class="mdx-flow" stroke-width="' + (n > 8 ? lw + .5 : lw + 1) + '" style="animation-delay:-' + (i * .17).toFixed(2) + 's" d="M' + (x0 + lead) + " " + y + "H" + (x1 - lead) + '"/>';
                }
            }
            if (k === 2) {
                var rx = big ? (g.tile ? 36 : 30) : 22, ry = rx * .46, cx = x1 - 18 - rx, a = 14 * Math.PI / 180, lx = cx - rx * Math.cos(a), ly = ym + rx * Math.sin(a), live = shs === "live", gap = shs === "needs";
                s += "<path " + st + ' stroke-width="' + SW + '" d="M' + x0 + " " + ym + "C" + (x0 + (lx - x0) * .5).toFixed(1) + " " + ym + " " + (lx - 12).toFixed(1) + " " + (ly - 2).toFixed(1) + " " + lx.toFixed(1) + " " + ly.toFixed(1) + '"/>';
                s += '<ellipse cx="' + cx + '" cy="' + ym + '" rx="' + rx + '" ry="' + ry.toFixed(1) + '" transform="rotate(-14 ' + cx + " " + ym + ')" pathLength="1" ' + (gap ? 'stroke-dasharray=".5 .16 .18 .16" ' : "") +
                    'style="stroke:var(--share);fill:' + (live ? "var(--share)" : "none") + '" stroke-width="' + (live ? SW + 1 : SW) + '" stroke-linecap="round" fill-opacity=".3"/>';
                if (live) s += '<circle cx="' + cx + '" cy="' + ym + '" r="' + (SW + .5) + '" style="fill:var(--share)"/>';
            }
            if (segs[k + 1] && segs[k + 1].x0 > x1) s += "<path " + st + ' stroke-width="' + SW + '" d="M' + x1 + " " + ym + "H" + segs[k + 1].x0 + '"/>';   // the ribbon crosses the gap to the next surface
            out += "<g" + dim + ">" + s + "</g>";
        });
        svg.setAttribute("viewBox", "0 0 " + Wd + " " + o.h); svg.innerHTML = out;
    }
    function drawTrio(anim) {
        if (!trio || !T.mode) return;
        var svg = trio.querySelector(".mdx-thread"); if (!svg) return;
        var tb = turboNow(), days = daysNow(), o = { lanes: state && tb.known ? tb.n : 1, days: state ? days : [], share: shareNow().k, busy: dlWork().run > 0 }, segs, w;
        if (F === "phone") {
            var band = trio.querySelector(".mdx-band3"), bw = band.clientWidth; if (!bw) return;
            w = (bw - 8) / 3; segs = [0, 1, 2].map(function (i) { return { x0: i ? i * (w + 4) : 0, x1: i * (w + 4) + w, big: false }; });
            o.ym = 17; o.w = bw; o.h = 34; o.sw = 3.5; o.sel = T.mode === "phone-compact" ? T.tab : null;
        } else {
            var tw = trio.clientWidth, th = trio.clientHeight; if (!tw || !th) return;
            if (T.mode === "wide-expanded") {
                var bnd = trio.querySelector(".mdx-band"); w = (tw - 16) / 3;
                segs = [0, 1, 2].map(function (i) { return { x0: i ? i * (w + 8) : 0, x1: i * (w + 8) + w, big: true, tile: true }; });
                o.ym = Math.round(bnd.offsetTop + bnd.offsetHeight / 2); o.w = tw; o.h = th; o.sw = 4.5;
            } else {
                var cw = 116, ow = tw - 2 * cw - 16, x = 0; trio.style.setProperty("--ow", ow + "px");
                segs = [0, 1, 2].map(function (i) { var sw = i === T.open ? ow : cw, g = { x0: x, x1: x + sw, big: i === T.open, cap: i === 0 }; x += sw + 8; return g; });
                o.ym = th - 26; o.w = tw; o.h = th; o.sw = 4;
            }
        }
        var sig = JSON.stringify([T.mode, o.w, o.h, o.ym, o.lanes, o.days, o.share, o.sel, T.open, o.busy]);
        if (sig === T.sig) return; T.sig = sig;
        var draw = function () { drawThread(svg, segs, o); svg.classList.remove("off"); };
        clearTimeout(T.timer);
        if (anim && !reduced()) { svg.classList.add("off"); T.timer = setTimeout(draw, 240); } else draw();
    }
    function reduced() { return root.classList.contains("mdx-rm") || (window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches); }
    if (trio) {
        trio.addEventListener("click", function (ev) {
            var t = ev.target, b;
            if ((b = t.closest("[data-cover]"))) { T.open = +b.getAttribute("data-cover"); T.tab = T.open; lset("mdxTrioOpen", String(T.open)); fillTrio(); drawTrio(true); var f = trio.querySelector('.mdx-sg[data-x="true"] .mdx-ib48'); if (f && ev.detail === 0) f.focus(); return; }
            if ((b = t.closest(".mdx-tb3"))) { T.tab = +b.getAttribute("data-t"); T.open = T.tab; lset("mdxTrioOpen", String(T.tab)); fillTrio(); return; }
            if ((b = t.closest("[data-threads]"))) { send("dl:threads:" + b.getAttribute("data-threads")); return; }   // the real Connections setting; the page redraws when the browser answers
            if ((b = t.closest("[data-gpc]"))) { chip("gpc"); return; }
            if ((b = t.closest("[data-share-act]"))) { var k = b.getAttribute("data-share-act"); if (k === "needs") send("share:fix"); else if (k === "live") send("share:stop"); else openPanel("sharing", b); return; }
            if ((b = t.closest("[data-open]"))) { openPanel(b.getAttribute("data-open"), b); return; }
            // the Turbo tile's title opens its panel too (pointer and touch; the chevron beside it is the keyboard's button)
            if ((b = t.closest("[data-hd]"))) openPanel(b.getAttribute("data-hd"), b.parentNode.querySelector("[data-open]"));
        });
        trio.addEventListener("keydown", function (ev) {   // arrow keys move between the phone tabs
            var b = ev.target.closest && ev.target.closest(".mdx-tb3"); if (!b || (ev.key !== "ArrowLeft" && ev.key !== "ArrowRight")) return;
            T.tab = (T.tab + (ev.key === "ArrowRight" ? 1 : 2)) % 3; T.open = T.tab; fillTrio(); var n = trio.querySelector('.mdx-tb3[aria-selected="true"]'); if (n) n.focus(); ev.preventDefault();
        });
        if (window.ResizeObserver) new ResizeObserver(function () { drawTrio(false); }).observe(trio);
    }

    // What the search box holds: a search, a web address or a meeting link. Same rules as MeetingServices.classify; the host list comes in the page state (meetHosts).
    var MH = ["meet.google.com", "teams.microsoft.com", "teams.live.com", "zoom.us", "discord.gg", "discord.com", "meeting.zoho.in", "meeting.zoho.com", "meeting.zoho.eu", "webex.com", "meet.jit.si"];
    function linkKind(v) {
        v = String(v || "").trim(); if (!v || /\s/.test(v)) return "s";
        if (/^localhost(:\d{1,5})?([\/?#]\S*)?$/i.test(v)) return "l";
        var http = /^https?:\/\//i.test(v);
        if (!http && /^[a-z][a-z0-9+.\-]*:/i.test(v) && !/^[^\/?#:]+\.[^\/?#:]*:\d/.test(v)) return "s";
        var host = v.replace(/^https?:\/\//i, "").split(/[\/?#]/)[0].replace(/^.*@/, "").replace(/:\d{1,5}$/, "").toLowerCase();
        if (!/^([a-z0-9-]+\.)+[a-z]{2,}$/.test(host)) return "s";
        for (var i = 0; i < MH.length; i++) if (host === MH[i] || host.slice(-MH[i].length - 1) === "." + MH[i]) return "m";
        return "l";
    }
    function drawGo() {
        var q = $("searchQ"), eb = $("enterBtn"); if (!q || !eb) return;
        var k = linkKind(q.value); setText(eb, k === "m" ? _t("Join") : k === "l" ? _t("Open") : _t("Search")); eb.setAttribute("data-kind", k);
    }
    (function () { var q = $("searchQ"); if (!q) return; q.addEventListener("input", drawGo); q.addEventListener("paste", function () { setTimeout(drawGo, 0); }); drawGo(); })();

    // ------------------------------------------------------------------ Meetings: the real service icons the browser hands over
    var meetSlot = $("mackdexMeetingsSlot"), meet = {};
    // One-line labels on a single baseline; the official names stay in title / aria-label.
    var SHORT = { meet: "Meet", zoho: "Zoho", jitsi: "Jitsi" };   // "Google Meet", "Zoho Meeting", "Jitsi Meet"
    function shortLabel(m) { return SHORT[m.id] || m.name; }
    function buildMeetings(list) {
        if (!meetSlot) return;
        meetSlot.innerHTML = "";
        var card = h("section", "mdx-meet", "");
        card.setAttribute("aria-label", _t("Meetings"));
        card.innerHTML = '<div class="mdx-strip"><div class="mdx-tiles"></div></div>';
        var tiles = card.querySelector(".mdx-tiles");
        (list || []).forEach(function (m) {
            var a = h("a", "mdx-tile", '<span class="mdx-ico">' + (m.img ? '<img alt="" src="' + esc(m.img) + '">' : '<i>' + esc(m.name.charAt(0)) + '</i>') + '</span><span class="mdx-lab">' + esc(shortLabel(m)) + '</span>');
            a.href = m.url; a.title = m.name + " \u2013 " + _t(m.sub); a.setAttribute("aria-label", m.name);
            tiles.appendChild(a);
        });
        wireStrip(card.querySelector(".mdx-strip"), tiles);
        meetSlot.appendChild(card); meet.card = card;
    }
    // The icon strip scrolls inside a bounded box: wheel -> horizontal, touch/drag native, edge fade only while more items exist.
    function wireStrip(strip, tiles) {
        function update() {
            var max = tiles.scrollWidth - tiles.clientWidth;
            strip.classList.toggle("mdx-more-r", max > 2 && tiles.scrollLeft < max - 2);
            strip.classList.toggle("mdx-more-l", tiles.scrollLeft > 2);
        }
        tiles.addEventListener("scroll", update, { passive: true });
        tiles.addEventListener("wheel", function (ev) {
            var max = tiles.scrollWidth - tiles.clientWidth;
            if (max <= 2) return;
            var d = Math.abs(ev.deltaY) > Math.abs(ev.deltaX) ? ev.deltaY : ev.deltaX;
            var next = Math.max(0, Math.min(max, tiles.scrollLeft + d));
            if (next !== tiles.scrollLeft) { tiles.scrollLeft = next; ev.preventDefault(); }
        }, { passive: false });
        window.addEventListener("resize", update);
        if (window.ResizeObserver) new ResizeObserver(update).observe(tiles);
        setTimeout(update, 0); setTimeout(update, 400);
    }
    // Test hook: localStorage.mdxMockMeetings = "12" pads the list with that many tiles (remove the key to restore the real services).
    function withMock(list) {
        var n = parseInt(ls("mdxMockMeetings"), 10); list = (list || []).slice();
        for (var i = list.length; n > 0 && i < n; i++) list.push({ id: "mock" + i, name: "Mock " + (i + 1), sub: "test", url: "https://example.com/" + i });
        return list;
    }
    function renderMeetings(s) {
        var ml = withMock(s.meetings); var sig = JSON.stringify(ml.map(function (m) { return m.id + (m.img ? 1 : 0); }));
        if (meet.sig !== sig || !meet.card) { meet.sig = sig; buildMeetings(ml); }
        document.body.classList.toggle("mdx-no-meet", s.privacy && s.privacy.meetings === false);
    }

    // ------------------------------------------------------------------ Search engines from the browser's own list
    var eng = { done: false };
    function engineIcon(e) { return e.img ? '<img alt="" src="' + esc(e.img) + '">' : '<i style="background:' + esc(e.color || "#6b7280") + '">' + esc(e.name.charAt(0)) + "</i>"; }
    function renderEngines(list, current) {
        var old = document.querySelector("#searchbar .dropdown.search-dropdown"); if (!old || !list || !list.length) return;
        var sig = JSON.stringify([list.map(function (e) { return [e.id, e.name, e.img ? 1 : 0]; }), current]); if (eng.sig === sig) return; eng.sig = sig;
        var cur = list.filter(function (e) { return e.id === current; })[0] || list[0];
        if (!eng.done) { var c = old.cloneNode(true); old.parentNode.replaceChild(c, old); old = c; eng.done = true; eng.node = c; }
        else old = eng.node;
        var btn = old.querySelector(".dropdown-btn"), box = old.querySelector(".dropdown-content");
        btn.innerHTML = '<div class="dropdown-item mdx-eng" data-default>' + engineIcon(cur) + '<span class="engine-name">' + esc(cur.name) + "</span></div>";
        btn.setAttribute("aria-label", _f("Search engine: %1$s", cur.name)); btn.setAttribute("aria-haspopup", "listbox");
        box.innerHTML = ""; box.setAttribute("role", "listbox");
        list.forEach(function (e) {
            var it = h("div", "dropdown-item mdx-eng" + (e.id === cur.id ? " selected" : ""), engineIcon(e) + '<span class="engine-name">' + esc(e.name) + "</span>");
            it.setAttribute("role", "option"); it.setAttribute("aria-selected", String(e.id === cur.id)); it.tabIndex = 0;
            var pick = function (ev) { ev.stopPropagation(); box.classList.remove("show"); send("engine:set:" + e.id); };
            it.onclick = pick; it.onkeydown = function (ev) { if (ev.key === "Enter" || ev.key === " ") { ev.preventDefault(); pick(ev); } };
            box.appendChild(it);
        });
        if (!eng.bound) {
            eng.bound = true;
            btn.addEventListener("click", function (ev) { ev.stopPropagation(); box.classList.toggle("show"); });
            document.addEventListener("click", function () { box.classList.remove("show"); });
        }
        eng.btn = btn; eng.box = box;
    }
    // Search always goes through the browser (its engine list, @keywords and URL rules).
    window.performSearch = function (query) {
        var q = String(query != null ? query : ($("searchQ") || {}).value || "").trim();
        if (q) send("open:" + q);
    };

    // ------------------------------------------------------------------ Shortcuts: the same per-profile list as the Classic Start Page
    var sc = { muted: false, timer: 0 };
    function readShortcuts() {
        var n = parseInt(ls("shortcutAmount"), 10); if (!(n >= 0)) return null;
        var out = []; for (var i = 0; i < n; i++) out.push([ls("shortcutName" + i) || "", ls("shortcutURL" + i) || ""]);
        return out;
    }
    // the stock placeholder entry of the upstream page (its GitHub address) never reaches the profile
    function isPlaceholder(p) { return /prem-k-r\/MaterialYouNewTab/i.test(String(p[1] || "")); }
    function hashOf(list) { return list ? JSON.stringify(list) : "null"; }
    function writeShortcuts(list) {
        sc.muted = true;
        try {
            var old = parseInt(ls("shortcutAmount"), 10) || 0;
            for (var i = 0; i < Math.max(old, list.length); i++) {
                if (i < list.length) { lset("shortcutName" + i, list[i][0]); lset("shortcutURL" + i, list[i][1]); }
                else { localStorage.removeItem("shortcutName" + i); localStorage.removeItem("shortcutURL" + i); }
                localStorage.removeItem("shortcutIcon" + i);
            }
            lset("shortcutAmount", String(list.length));
        } finally { sc.muted = false; }
    }
    sc.rendered = hashOf(readShortcuts());
    function pushShortcuts() {
        if (!sc.synced) return;   // never before the browser's list has been seen: an old page copy must not replace a newer list
        var list = readShortcuts(); if (!list) return;
        sc.rendered = hashOf(list);
        send("sc:" + JSON.stringify({ op: "set", list: list.filter(function (p) { return !isPlaceholder(p); }).map(function (p) { return { name: p[0], url: p[1] }; }) }));
    }
    try {
        var origSet = Storage.prototype.setItem, origDel = Storage.prototype.removeItem;
        var watch = function (k) { if (!sc.muted && /^shortcut(Name|URL|Amount)/.test(String(k))) { clearTimeout(sc.timer); sc.timer = setTimeout(pushShortcuts, 500); } };
        Storage.prototype.setItem = function (k, v) { origSet.call(this, k, v); if (this === window.localStorage) watch(k); };
        Storage.prototype.removeItem = function (k) { origDel.call(this, k); if (this === window.localStorage) watch(k); };
    } catch (e) { /* storage hooks unavailable: the page still works, just without syncing */ }
    function syncShortcuts(list) {
        if (!list) return;
        sc.synced = true;
        var native = list.map(function (s) { return [s.n, s.u]; });
        if (hashOf(native) === sc.rendered) return;
        if (document.querySelector(".shortcuts-edit-open, #shortcutEditPanel.show")) return; // never reload under an open editor
        writeShortcuts(native); sc.rendered = hashOf(native);
        location.reload();
    }

    // ------------------------------------------------------------------ Theme: the browser's Light / Dark / System and its accent, followed at once
    // Dark is drawn one of two ways: by the upstream page-wide invert filter (html.mdx-inv; the tokens are then written "before the invert"),
    // or, with true Dark on, the default (html.mdx-td), with the filter off and the Dark tokens used directly. mark() keeps the marker honest.
    function mark() {
        var on = /invert/.test(getComputedStyle(root).filter || "");
        if (root.classList.contains("mdx-inv") !== on) { root.classList.toggle("mdx-inv", on); applyAccent(); }
    }
    var HUE = [[-0.574, 1.430, 0.144], [0.426, 0.430, 0.144], [0.426, 1.430, -0.856]];   // hue-rotate(180deg); it is its own inverse
    function rgbOf(hex) { return [1, 3, 5].map(function (i) { return parseInt(hex.substr(i, 2), 16) / 255; }); }
    // the colour that the invert filter turns into `hex`
    function preInvert(hex) {
        var c = rgbOf(hex);
        return "#" + HUE.map(function (r) { var v = 1 - (r[0] * c[0] + r[1] * c[1] + r[2] * c[2]); return ("0" + Math.round(Math.max(0, Math.min(1, v)) * 255).toString(16)).slice(-2); }).join("");
    }
    function lum(hex) { var c = rgbOf(hex).map(function (v) { return v <= .03928 ? v / 12.92 : Math.pow((v + .055) / 1.055, 2.4); }); return .2126 * c[0] + .7152 * c[1] + .0722 * c[2]; }
    // a palette accent from the browser replaces the token accent; the text on it is white or near-black, whichever reads better
    function applyAccent() {
        var acc = state && state.theme && state.theme.accent;
        if (!acc || !/^#[0-9a-f]{6}$/i.test(acc)) { root.style.removeProperty("--mdx-user-accent"); root.style.removeProperty("--mdx-user-on"); return; }
        var L = lum(acc), on = (1.05 / (L + .05)) >= ((L + .05) / .0541) ? "#FFFFFF" : "#0B1020", inv = root.classList.contains("mdx-inv");
        root.style.setProperty("--mdx-user-accent", inv ? preInvert(acc) : acc); root.style.setProperty("--mdx-user-on", inv ? preInvert(on) : on);
    }
    function syncTheme(t) {
        if (!t) return;
        var segEl = $("themeSegment");
        // the browser's resolved Light/Dark is the source of truth: whenever the page disagrees (first load, a Settings change, the system flipping) follow it
        if (t.mode && (t.mode !== ls("mdxModeSeen") || (segEl && segEl.dataset.active !== t.mode))) {
            lset("mdxModeSeen", t.mode);
            var b = document.querySelector('#themeSegment .themeSegBtn[data-theme="' + t.mode + '"]'); if (b) b.click();
        }
        if (t.mode === "dark" || t.mode === "light") root.setAttribute("data-mack-theme", t.mode);
        var pal = t.palette || "default";
        // the page's own pure-black "Dark" colour plate is a dark-only look: under a Light browser theme it would leave a black page, so release it
        var forced = false;
        if (t.mode === "light" && root.classList.contains("black-theme") && typeof resetDarkTheme === "function") {
            try { resetDarkTheme(); var dr = $("darkTheme"); if (dr) dr.checked = false; localStorage.removeItem("selectedTheme"); forced = true; } catch (e) { console.error(e); }
        }
        // the accent is not persisted by the page, so it is applied once per page load and again whenever the palette or its accent changes
        var palKey = pal + "|" + (t.accent || "");
        if (forced || palKey !== syncTheme.applied) {
            var first = syncTheme.applied === undefined && ls("mdxPaletteSeen") === null;
            syncTheme.applied = palKey;
            lset("mdxPaletteSeen", pal);
            try {
                if (t.accent) { applyCustomTheme(t.accent); syncTheme.hadAccent = true; }
                else if ((!first || forced) && (syncTheme.hadAccent || forced) && typeof applySelectedTheme === "function") applySelectedTheme("blue");
            } catch (e) { console.error(e); }
        }
        mark(); applyAccent();
    }
    function setTrueDark(on) { lset("mdxTrueDark", on ? "1" : "0"); root.classList.toggle("mdx-td", !!on); mark(); applyAccent(); }
    setInterval(mark, 400); mark();

    // ------------------------------------------------------------------ Clock column: greeting and date (the clock itself is the upstream one)
    function greet() {
        var g = $("mdxGreet"), d = $("mdxDate"); if (!g || !d) return;
        var now = new Date(), hr = now.getHours(), name = ls("userTextVisible") === "false" ? "" : String(ls("userText") || "").replace(/\s+/g, " ").trim().slice(0, 60);
        setText(g, (hr < 12 ? _t("Good morning") : hr < 18 ? _t("Good afternoon") : _t("Good evening")) + (name ? ", " + name : ""));
        var txt, lang = root.lang || "en";   // weekday, day, month
        try { txt = now.toLocaleDateString(lang, { weekday: "long" }) + " " + now.getDate() + " " + now.toLocaleDateString(lang, { month: "long" }); } catch (e) { txt = now.toDateString(); }
        setText(d, txt);
    }
    greet(); setInterval(greet, 30000);

    // ------------------------------------------------------------------ Layout: sizes from the canvas (so a narrower page beside side tabs lays itself out again)
    function layout() {
        if (!cv) return;
        W = cv.clientWidth; H = cv.clientHeight; if (!W || !H) return;
        // the form is decided from the whole page: on a phone the canvas ends above the floating button row, which must not change the answer
        var f = formOf(W, root.clientHeight || H);
        if (shortPhone(W, root.clientHeight || H)) f = "phone";
        // MackDex's TV or monitor: the tablet / PC form whatever the page measures (never the phone form of a small or dense screen).
        if (bigScreen() && W >= 600) f = (root.clientHeight || H) > W || W < 880 ? "col" : "wide";
        if (f !== F || !layout.done) { F = f; layout.done = true; ["phone", "col", "wide"].forEach(function (k) { root.classList.toggle("mdx-" + k, k === F); }); if (P.open) retitle(); }
        buildTrio();
        var exp = trioWant() === "expanded", rc = $("rightDiv"), lc = $("leftDiv");
        if (F === "wide") {
            var rcw = exp ? (W >= 1200 ? 744 : 684) : (W >= 1000 ? 540 : 520), rcr = W >= 1200 ? (exp ? 48 : 64) : (W >= 1000 ? 32 : 24);
            var pad = parseFloat(getComputedStyle(rc).paddingBottom) || 0, stack = rc ? rc.scrollHeight - pad : 334;
            // a short page (a phone on its side, a small window): no clock, the stack centred between the two corner columns so nothing overlaps
            var short = H < stack + 96 + 96;
            root.classList.toggle("mdx-short", short);
            if (short) { rcw = Math.min(rcw, W - 340); rcr = Math.round((W - rcw) / 2); }
            // Equal margins on both sides: the clock block, the gap and the two outer margins share the spare width in thirds, so the
            // clock sits as far from the left edge as the column does from the right one (it used to float in the middle of all the
            // spare room, which left about twice the margin on the left).
            var left = W - rcw - rcr, lcw = 0;
            if (!short) {
                rcr = Math.max(24, Math.round((W - 280 - rcw) / 3)); lcw = W - 3 * rcr - rcw;
                if (lcw < 200) { rcw -= 200 - lcw; lcw = 200; }
                left = lcw + 140;   // the old threshold (400) in terms of the block: under 260 the clock and greeting go small
            }
            root.style.setProperty("--rcw", rcw + "px"); root.style.setProperty("--rcr", rcr + "px"); root.style.setProperty("--lcw", lcw + "px");
            root.classList.toggle("mdx-sm", left < 400);
            root.style.setProperty("--mdx-clock", left < 400 || H < 470 ? "196" : "240");
            // the stack sits 16 dp above centre, never less than 96 dp from the top (the corner buttons' row)
            root.style.setProperty("--rct", (short ? Math.max(12, Math.round((H - stack) / 2)) : Math.max(96, Math.round((H - stack) / 2 - 16))) + "px");
        } else if (F === "col") {
            root.style.setProperty("--rcw", (exp ? Math.min(704, W - 48) : Math.min(560, W - 48)) + "px");
            // clock 240 at 140 from the top when there is room; smaller and higher on short pages, hidden when the column would not fit
            var need = (rc ? rc.scrollHeight : 430), spare = H - need;
            root.classList.toggle("mdx-sm", spare < 470);
            root.style.setProperty("--mdx-clock", spare < 470 ? "196" : "240");
            root.style.setProperty("--mdx-col-top", Math.max(84, Math.min(140, Math.round((spare - 330) / 2 + 84))) + "px");
            root.classList.toggle("mdx-zone-s", spare < 380);
        } else { root.classList.remove("mdx-sm"); root.style.removeProperty("--mdx-clock"); }
        if (F !== "col") root.classList.remove("mdx-zone-s");
        if (F !== "wide") root.classList.remove("mdx-short");
        // phone portrait has its own frame (corners stacked beside the clock). An open keyboard shortens the page: that must not change the answer.
        var port = F === "phone" && (root.classList.contains("mdx-kb") ? root.classList.contains("mdx-port") : root.clientWidth < 600 && root.clientHeight > root.clientWidth);
        root.classList.toggle("mdx-port", port);
        // phone landscape: a very short, wide page (the phone on its side under the desktop bars) has its own minimal frame: the search box, Meetings and Customize. Only a page no taller than 400 dp gets it, so a tablet or a large window (a monitor) never does
        var land = F === "phone" && !port && !bigScreen() && root.clientWidth > root.clientHeight && (root.classList.contains("mdx-kb") ? root.classList.contains("mdx-land") : root.clientHeight <= 400);
        root.classList.toggle("mdx-land", land);
        root.classList.toggle("mdx-slim", port && root.clientWidth < 360);
        if (!port) { root.classList.remove("mdx-tight", "mdx-noclk", "mdx-nogreet", "mdx-cram"); root.style.removeProperty("--mdx-top"); root.style.removeProperty("--mdx-port-clock"); }
        if (!land) { root.classList.remove("mdx-l2", "mdx-la-row", "mdx-rail", "mdx-rail-l"); (LAND_VARS || []).forEach(function (k) { root.style.removeProperty(k); }); }
        if (!port && !land) ["--mdx-rb-top", "--mdx-rb-left", "--mdx-rb-w"].forEach(function (k) { root.style.removeProperty(k); });
        // the parts the user switched off for this form (see PARTS): CSS takes them out (display: none, so they are inert and not announced)
        var pf = port ? "port" : land ? "land" : "";
        ["clock", "greet", "trio", "meet", "search"].forEach(function (k) { root.classList.toggle("mdx-off-" + k, !!pf && !partOn(pf, k)); });
        cornerParts();
        if (layout.pf !== pf) { layout.pf = pf; if (P && P.open === "customize") paintCustomize(); }
        // a search box that is not drawn (upright by default: the address bar is right above) cannot take focus either
        var sb = $("searchbar"), noSearch = root.classList.contains("mdx-off-search");
        if (sb && sb.inert !== noSearch) {
            sb.inert = noSearch;
            if (noSearch) {
                var ae = document.activeElement; if (ae && sb.contains(ae) && ae.blur) ae.blur();
                all(".dropdown-content.show", sb).forEach(function (e) { e.classList.remove("show"); });
                var rb = $("resultBox"); if (rb) rb.classList.remove("show");
            }
        }
        var q = $("searchQ"), ph = placeholder(); if (q && q.placeholder !== ph) q.placeholder = ph;
        fillTrio(); zone();
    }
    // phone: the top zone shows the small clock only when it is at least 176 dp tall (it is spare room otherwise)
    function placeholder() {
        if (F !== "phone") return _t("Search, or paste a meeting link");
        if (root.classList.contains("mdx-land")) { var sb = $("searchbar"), w = sb ? sb.clientWidth : 0; return !w || w >= 520 ? _t("Search, or paste a meeting link") : w >= 380 ? _t("Search or paste a link") : w >= 300 ? _t("Search or link") : _t("Search"); }
        if (root.classList.contains("mdx-port") && root.clientWidth < 340) return _t("Search");
        return root.classList.contains("mdx-port") && root.clientWidth < 400 ? _t("Search or link") : _t("Search or paste a link");
    }
    function zone() {
        if (F !== "phone") return;
        var lc = $("leftDiv"); if (!lc) return;
        if (root.classList.contains("mdx-port")) { fitTop(); return; }
        if (root.classList.contains("mdx-land")) { fitLand(); return; }
        root.classList.toggle("mdx-zone-s", lc.clientHeight < 176);
        var nav = $("mdxCorners"), cell = nav && nav.querySelector(".mdx-cb:not([hidden])");
        navRoom();
        if (cell) nav.classList.toggle("mdx-lab-clip", all(".mdx-cb .l", nav).some(function (l) { return l.scrollWidth > cell.clientWidth + 12; }));
    }
    // large text on a narrow card: the tab icons give way before a word is cut
    function fitTabs() { if (trio) { trio.classList.remove("mdx-noico"); trio.classList.toggle("mdx-noico", all(".mdx-tb3 b", trio).some(function (b) { return b.scrollWidth > b.clientWidth; })); } }
    // phone portrait: one column (clock and greeting, the search box if chosen, the card, Meetings) with the spare height shared evenly
    // around the blocks (CSS does the sharing). What the other blocks leave decides the top. Room: two buttons stacked at each side, the
    // clock and greeting between them, the clock as large as the room allows. Less, or no clock at all: the four top buttons share one
    // row and the clock, then the greeting, give way. Less still: the page scrolls and the top buttons with it. A block that is hidden
    // (by the browser's switch, or by the user's choice for the phone held upright) simply is not counted. Meetings is always one row.
    function fitTop() {
        var nav = $("mdxCorners"), text = document.querySelector("#leftDiv .ttteexxtt");
        if (!nav || !text || !cv) return;
        root.classList.remove("mdx-zone-s", "mdx-tight", "mdx-noclk", "mdx-nogreet", "mdx-cram"); nav.classList.remove("mdx-lab-clip");
        navRoom(); fitTabs();
        if (root.classList.contains("mdx-kb")) return;
        function bottom() { return all('.mdx-cb[data-pos^="t"]:not([hidden])', nav).reduce(function (m, b) { return Math.max(m, b.offsetTop + b.offsetHeight); }, 0); }
        var blocks = [$("searchbar"), $("mackdexStatsSlot"), $("mackdexMeetingsSlot")].filter(function (e) { return e && e.offsetHeight > 0; });
        var used = blocks.reduce(function (n, e) { return n + e.offsetHeight; }, 0), n = blocks.length;
        var GAP = 14, MIN = 88, MAX = Math.max(MIN, Math.min(200, root.clientWidth - 192)), H = cv.clientHeight, top = bottom(), clock = 0;
        var allOff = document.body.classList.contains("mdx-no-clock"), noClock = allOff || root.classList.contains("mdx-off-clock"), noGreet = allOff || root.classList.contains("mdx-off-greet");
        function wordsH() { return noGreet ? 0 : text.offsetHeight; }
        if (noClock && noGreet) { root.classList.add("mdx-tight"); top = bottom(); }
        else {
            var join = noClock || noGreet ? 0 : 8, words = wordsH(), room = H - 20 - used - GAP * n;   // what the clock and greeting may take with every gap at its least
            if (!noClock && room >= Math.max(top - 6, MIN + join + words)) clock = Math.max(MIN, Math.min(MAX, H - used - words - join - 26 * (n + 2)));
            else {
                root.classList.add("mdx-tight"); top = bottom(); words = wordsH();
                room = H - top - 18 - used - GAP * n;
                if (noClock) { if (room < words) root.classList.add("mdx-nogreet"); }
                else { clock = Math.min(MAX, room - words - join); if (clock < MIN) { root.classList.add("mdx-noclk"); if (room < words) root.classList.add("mdx-nogreet"); } }
            }
        }
        root.style.setProperty("--mdx-top", top + "px");
        if (clock >= MIN) root.style.setProperty("--mdx-port-clock", String(Math.round(clock)));
        var rb = $("resultBox");   // open suggestions hang below the column: they are not a reason to close the gaps up
        if (cv.scrollHeight > cv.clientHeight + 1 && !(rb && rb.classList.contains("show"))) root.classList.add("mdx-cram");
        resultPlace();
    }
    // Where the column's own box is not drawn (the phone forms lay its blocks out themselves) the suggestions have nothing to hang
    // under, so they are told where the search box is.
    function resultPlace() {
        var sb = $("searchbar"); if (!sb || !sb.offsetHeight || sb.offsetParent !== cv) return;
        root.style.setProperty("--mdx-rb-top", sb.offsetTop + sb.offsetHeight + 6 + "px"); root.style.setProperty("--mdx-rb-left", sb.offsetLeft + "px"); root.style.setProperty("--mdx-rb-w", sb.offsetWidth + "px");
    }
    // phone landscape: the page is about 220 dp tall, so by default only the search box, Meetings and Customize are drawn. Whatever else
    // the user adds (Customize > Phone layout) is composed sideways instead of stacked: the clock and greeting and the Shields / Turbo /
    // Sharing card take a column on the left, the search box and Meetings the column on the right, each block centred in its own cell.
    // More than the height holds scrolls; nothing is laid over anything else. The corner buttons: Customize alone stands at the end of
    // the search box; with other buttons chosen (or no search box) they become two rails of icons at the page's sides.
    var LAND_VARS = ["--mdx-land-y", "--mdx-land-x", "--mdx-land-cols", "--mdx-land-clock", "--mdx-ga-left", "--mdx-ga-trio", "--mdx-ga-search", "--mdx-ga-meet"];
    function fitLand() {
        var nav = $("mdxCorners"), sb = $("searchbar"), ms = $("mackdexMeetingsSlot"); if (!nav || !sb) return;
        root.classList.remove("mdx-zone-s"); nav.classList.remove("mdx-lab-clip");
        function off(k) { return root.classList.contains("mdx-off-" + k); }
        var kb = root.classList.contains("mdx-kb"), bc = document.body.classList;
        var hasS = !off("search"), hasM = !!ms && ms.offsetHeight > 0;
        var hasClock = !kb && !bc.contains("mdx-no-clock") && !off("clock"), hasGreet = !kb && !bc.contains("mdx-no-clock") && !off("greet");
        var L = [], R = [];
        if (hasClock || hasGreet) L.push("left");
        if (!kb && !bc.contains("mdx-no-hero") && !off("trio")) L.push("trio");
        if (hasS) R.push("search"); if (hasM) R.push("meet");
        // the buttons: Customize alone rides at the end of the search box; anything else is two rails
        var left = ["todo", "projects", "ai"].some(function (id) { var b = corner(id); return b && !b.hidden; });
        var rail = left || !hasS || ["bookmarks", "apps"].some(function (id) { var b = corner(id); return b && !b.hidden; });
        root.classList.toggle("mdx-rail", rail); root.classList.toggle("mdx-rail-l", rail && left);
        var grid = L.length > 0;   // only the default pair (or less): the one centred column of before
        root.classList.toggle("mdx-l2", grid);
        if (grid) {
            // The columns. The card is most of the page's height, so the clock above it makes the left column scroll. Where that
            // happens the clock and greeting take a narrow column of their own if the page is wide enough for three (915 dp phones),
            // or else head the right column if that then fits (or is clearly the shorter way).
            var C = !R.length ? L.map(function (k) { return [k]; }) : [L, R];   // clock and card alone: side by side
            var text = document.querySelector("#leftDiv .ttteexxtt"), st = $("mackdexStatsSlot"), pcs = getComputedStyle(cv);
            var avail = cv.clientHeight - (parseFloat(pcs.paddingTop) || 0) - (parseFloat(pcs.paddingBottom) || 0), inner = cv.clientWidth - (parseFloat(pcs.paddingLeft) || 0) - (parseFloat(pcs.paddingRight) || 0);
            if (L.length === 2 && R.length) {
                var hA = hasClock ? 72 : (text && text.offsetHeight) || 44, hT = (st && st.offsetHeight) || 162, hR = (hasS ? sb.offsetHeight || 56 : 0) + (hasM ? ms.offsetHeight : 0) + (R.length - 1) * 12;
                var def = Math.max(hA + 12 + hT, hR), alt = Math.max(hT, hA + 12 + hR);
                if (def > avail && alt <= avail) C = [["trio"], ["left"].concat(R)];
                else if (def > avail && inner >= 150 + 320 + (hasS ? 340 : 240) + 40) C = [["left"], ["trio"], R];
                else if (def > avail && alt < def - 16) C = [["trio"], ["left"].concat(R)];
            }
            var rows = C.reduce(function (m, c) { return Math.max(m, c.length); }, 1), own = 0;
            C.forEach(function (list, ci) {
                if (list.indexOf("left") >= 0) own = list.length;
                list.forEach(function (k, i) { root.style.setProperty("--mdx-ga-" + k, (list.length === 1 ? "1 / " + (ci + 1) + " / " + (rows + 1) : (i + 1) + " / " + (ci + 1) + " / " + (i + 2)) + " / " + (ci + 2)); });
            });
            // widths: the clock's own column is narrow, the card's is the card's, the search box and Meetings take what is left
            root.style.setProperty("--mdx-land-cols", C.length === 1 ? "minmax(0, 420px)" : C.map(function (list, ci) {
                return "minmax(0, " + (list.indexOf("trio") >= 0 ? (C.length === 3 ? 320 : list.length === 1 && C.length === 2 && C[0][0] === "left" && C[0].length === 1 ? 360 : 340) : list.length === 1 && list[0] === "left" ? (C.length === 3 ? 150 : 200) : 540) + "px)";
            }).join(" "));
            var beside = own >= 2 || !hasClock || !hasGreet;   // the clock beside its words when it shares its column
            root.classList.toggle("mdx-la-row", beside && hasClock && hasGreet);
            var clock = 72;
            if (hasClock && !beside) {   // alone in its column: as large as the height allows under the greeting
                root.style.setProperty("--mdx-land-clock", "72");
                clock = Math.round(avail - (text ? text.offsetHeight : 0) - 8);
                if (clock < 72) { clock = 72; root.classList.add("mdx-la-row"); } else clock = Math.min(C.length === 3 ? 112 : 132, clock);
            } else if (hasClock && !hasGreet && own === 1) clock = Math.max(72, Math.min(132, avail));
            // the clock over the card: where the two are a little taller than the page, the clock gives up the difference (never under 48)
            if (hasClock && beside && st && C.some(function (list) { return list.indexOf("left") >= 0 && list.indexOf("trio") >= 0; })) {
                var over = 72 + 8 + st.offsetHeight + 16 - cv.clientHeight;
                if (over > 0) clock = Math.max(48, 72 - over);
            }
            root.style.setProperty("--mdx-land-clock", String(clock));
        } else { root.classList.remove("mdx-la-row"); ["--mdx-land-cols", "--mdx-land-clock", "--mdx-ga-left", "--mdx-ga-trio", "--mdx-ga-search", "--mdx-ga-meet"].forEach(function (k) { root.style.removeProperty(k); }); }
        // Customize at the end of the search box: its right edge is the group's right edge (the search box stops 56 dp short of it)
        var r = sb.getBoundingClientRect(); if (!rail && r.height) { root.style.setProperty("--mdx-land-y", Math.round(r.top + r.height / 2) + "px"); root.style.setProperty("--mdx-land-x", Math.round(r.right + 56) + "px"); }
        var q = $("searchQ"), ph = placeholder(); if (q && q.placeholder !== ph) q.placeholder = ph;
        if (grid) resultPlace();
    }
    // the upstream "/" shortcut focuses the search box and swallows the key: where the box is not drawn (phone portrait) the key is left alone
    window.addEventListener("keydown", function (ev) { var sb = $("searchbar"); if (ev.key === "/" && sb && sb.inert) ev.stopPropagation(); }, true);
    if (cv) cv.addEventListener("scroll", function () { var nav = $("mdxCorners"); if (nav) nav.style.setProperty("--mdx-sy", -cv.scrollTop + "px"); if (root.classList.contains("mdx-land")) fitLand(); }, { passive: true });
    // phone: the button row floats under the canvas; the canvas is told how much room it takes (its height, 12 dp above, 10 dp below)
    function navRoom() {
        var nav = $("mdxCorners"); if (!nav || F !== "phone") return;
        var want = (nav.offsetHeight ? nav.offsetHeight + 22 : 89) + "px";
        // portrait: the layer covers the page, so the room is that of the bottom buttons alone
        var low = root.classList.contains("mdx-port") && nav.querySelector('.mdx-cb[data-pos="br"]'); if (low && low.offsetHeight) want = low.offsetHeight + 18 + "px";
        if (root.style.getPropertyValue("--mdx-nav") !== want) root.style.setProperty("--mdx-nav", want);
    }
    if (window.ResizeObserver && cv) {
        var navEl = $("mdxCorners"); if (navEl) new ResizeObserver(navRoom).observe(navEl);
        new ResizeObserver(function () { layout(); }).observe(cv);
        var rcEl = $("rightDiv"); if (rcEl) new ResizeObserver(function () { if (F !== "phone") layout(); else zone(); }).observe(rcEl);
        var lcEl = $("leftDiv"); if (lcEl) new ResizeObserver(zone).observe(lcEl);
        // phone portrait and landscape lay the card and Meetings out themselves (the column's box is not drawn there), so their sizes are watched too
        [$("mackdexStatsSlot"), $("mackdexMeetingsSlot")].forEach(function (e) { if (e) new ResizeObserver(function () { if (root.classList.contains("mdx-port") || root.classList.contains("mdx-land")) zone(); }).observe(e); });
    } else window.addEventListener("resize", layout);
    // the upstream language script sets its own placeholder after load: the search box keeps the Mack wording
    (function () { var q = $("searchQ"); if (q && window.MutationObserver) new MutationObserver(function () { var ph = placeholder(); if (q.placeholder !== ph) q.placeholder = ph; }).observe(q, { attributes: true, attributeFilter: ["placeholder"] }); })();
    // last input used: with a mouse the corner labels become tooltips; with touch they are always shown
    (function () {
        var fine = window.matchMedia && window.matchMedia("(hover: hover) and (pointer: fine)").matches;
        root.classList.toggle("mdx-ptr", !!fine);
        window.addEventListener("pointerdown", function (ev) { root.classList.toggle("mdx-ptr", ev.pointerType === "mouse"); }, true);
    })();

    // ------------------------------------------------------------------ Corner buttons: six, each with a label
    var CORNERS = [["todo", "To-Do", "tl1", "l"], ["projects", "Projects", "tl2", "l"], ["ai", "AI tools", "bl", "l"], ["bookmarks", "Bookmarks", "tr1", "r"], ["apps", "Apps", "tr2", "r"], ["customize", "Customize", "br", "r"]];
    var ICON_OF = { todo: "todo", ai: "ai", bookmarks: "bookmark", apps: "apps", customize: "customize", shields: "shield", turbo: "lanes", sharing: "screen" };
    function buildCorners() {
        var nav = $("mdxCorners"); if (!nav || nav.firstChild) return;
        var groups = { l: tx("div", "mdx-cg l"), r: tx("div", "mdx-cg r") };
        CORNERS.forEach(function (c) {
            var b = tx("button", "mdx-cb"); b.type = "button"; b.setAttribute("data-open", c[0]); b.setAttribute("data-pos", c[2]);
            b.setAttribute("aria-haspopup", "dialog"); b.setAttribute("aria-expanded", "false"); b.setAttribute("aria-label", c[0] === "projects" ? _t("Projects: more from Dynamic Mack") : _t(c[1]));
            var o = tx("span", "o");
            if (c[0] === "projects") o.appendChild(logoImg()); else o.innerHTML = ic(ICON_OF[c[0]]);   // the Projects button carries the real Mack logo
            b.appendChild(o); b.appendChild(tx("span", "l", _t(c[1])));
            b.addEventListener("click", function (ev) { ev.stopPropagation(); openPanel(c[0], b); });
            groups[c[3]].appendChild(b);
        });
        nav.appendChild(groups.l); nav.appendChild(groups.r);
    }
    function corner(id) { return document.querySelector('.mdx-cb[data-open="' + id + '"]'); }
    // the upstream "show this block" switches (More options) still decide whether To-Do, AI tools, Bookmarks and Apps are offered
    var UP = { todo: "todoListCheckbox", ai: "aiToolsCheckbox", bookmarks: "bookmarksCheckbox", apps: "googleAppsCheckbox" };
    function offered(id) {
        if (id === "projects") return !(state && state.projects === false);
        if (id === "todo" && window.mdxTodo && window.mdxTodo.available === false) return false;   // a Guest session and a private tab have no list (the same rule as Classic)
        var c = UP[id] && $(UP[id]); return !c || c.checked !== false;
    }
    // a button is drawn when the browser offers it and, on a phone, when the user kept it for the way the phone is held (Customize always is)
    function cornerParts() { if (CORNERS) CORNERS.forEach(function (c) { var b = corner(c[0]); if (b) b.hidden = !offered(c[0]) || (c[0] !== "customize" && !partShown(c[0])); }); }
    function syncCorners() {
        cornerParts();
        var cu = corner("customize"); if (cu) cu.classList.toggle("mdx-news", !!(state && state.whatsNew === true) && P.open !== "customize");
        if (P.open && !offered(P.open) && PANELS[P.open].sib) closePanel();
        zone();   // a hidden button changes the room the phone's top needs
    }
    Object.keys(UP).forEach(function (k) { var c = $(UP[k]); if (c) c.addEventListener("change", function () { setTimeout(syncCorners, 0); }); });
    document.addEventListener("mdx:todo", function () { syncCorners(); });   // todo-list.js: the browser said whether this tab has a list

    // ------------------------------------------------------------------ The panel shell: one panel at a time. A 380 dp inset panel from the side its button
    // sits on (tablets), a bottom sheet with two stops (phones). Close: the close button, a tap outside, Escape, Android Back.
    var panel = $("mdxPanel"), scrim = $("mdxScrim"), pbody = $("mdxPanelBody");
    var P = { open: null, from: null, slots: {}, wait: 0 };
    var LEFT = ["todo", "projects", "ai"], RIGHT = ["bookmarks", "apps", "customize"], TRIO3 = ["shields", "turbo", "sharing"];
    var NAMES = { todo: "To-Do", projects: "Projects", ai: "AI tools", bookmarks: "Bookmarks", apps: "Apps", customize: "Customize", shields: "Shields", turbo: "Turbo", sharing: "Sharing" };
    function slot(id) {
        if (P.slots[id]) return P.slots[id];
        var s = tx("section", "mdx-ps"); s.setAttribute("data-p", id); s.hidden = true; pbody.appendChild(s); P.slots[id] = s;
        PANELS[id].mount(s);
        return s;
    }
    function scroller(s) { var d = tx("div", "mdx-scroll"); s.appendChild(d); return d; }
    function row(lead, title, sub, trail, tag) {
        var r = tx(tag || "div", "mdx-rw"); if (tag === "button") r.type = "button";
        if (lead) r.appendChild(lead);
        var t = tx("span", "mdx-tx"); t.appendChild(tx("b", "", title)); if (sub != null) t.appendChild(tx("span", "", sub)); r.appendChild(t);
        if (trail) r.appendChild(trail);
        return r;
    }
    function ib(name) { var s = tx("span", "mdx-ib"); s.innerHTML = ic(name); return s; }
    function chevEl() { var s = document.createElement("span"); s.innerHTML = ic("chev"); return s.firstChild; }
    function sub(text) { return tx("div", "mdx-sub", _t(text)); }
    function group() { return tx("div", "mdx-grp"); }
    function emptyArt() { return '<svg width="120" height="40" viewBox="0 0 120 40" fill="none" aria-hidden="true"><path d="M6 20h96" style="stroke:var(--turbo)" stroke-width="4" stroke-linecap="round"/><circle cx="112" cy="20" r="4" style="fill:var(--share)"/></svg>'; }
    function switchEl(key, label) { var b = tx("button", "mdx-sw"); b.type = "button"; b.setAttribute("role", "switch"); b.setAttribute("aria-checked", "false"); b.setAttribute("data-sw", key); b.setAttribute("aria-label", _t(label)); return b; }
    function segEl(key, opts, label) {
        var g = tx("div", "mdx-seg"); g.setAttribute("role", "radiogroup"); g.setAttribute("data-key", key); g.setAttribute("aria-label", _t(label));
        opts.forEach(function (o) { var b = tx("button", "", _t(o[1])); b.type = "button"; b.setAttribute("role", "radio"); b.setAttribute("aria-checked", "false"); b.setAttribute("data-v", o[0]); g.appendChild(b); });
        return g;
    }
    function paintSeg(g, v) { if (!g) return; all("button", g).forEach(function (b) { b.setAttribute("aria-checked", String(b.getAttribute("data-v") === String(v))); }); }

    // ---- To-Do, Apps, AI tools and Bookmarks keep the upstream scripts that own their contents: the containers are moved into the shell.
    function mountTodo(s) { var c = $("todoContainer"); if (!c) return; s.appendChild(c); var i = $("todoInput"); if (i) { i.placeholder = _t("Add a task"); i.setAttribute("aria-label", _t("Add a task")); } var a = $("todoAdd"); if (a) a.setAttribute("aria-label", _t("Add")); }
    function todoCount() { return window.mdxTodo ? window.mdxTodo.left || 0 : 0; }   // the browser's count, the same number the Classic page shows
    function mountApps(s) {
        var c = $("iconContainer"); if (!c) return;
        var f = h("label", "mdx-fld", ic("search")); var inp = document.createElement("input"); inp.type = "search"; inp.placeholder = _t("Search apps"); inp.setAttribute("aria-label", _t("Search apps")); f.appendChild(inp); s.appendChild(f);
        var sc2 = scroller(s); sc2.appendChild(c);
        var empty = h("div", "mdx-empty", emptyArt() + h_("No app with that name.")); empty.hidden = true; sc2.appendChild(empty);
        inp.addEventListener("input", function () {
            var q = inp.value.trim().toLowerCase(), n = 0;
            all(".icon-item", c).forEach(function (a) { var m = !q || a.textContent.toLowerCase().indexOf(q) >= 0; a.hidden = !m; if (m) n++; });
            empty.hidden = n > 0;
        });
    }
    function mountAi(s) {
        var c = $("toolsCont"), sc2 = scroller(s); if (c) sc2.appendChild(c);
        var eb = $("aiToolsEditButton");
        if (eb) { var g = group(), r = row(ib("customize"), _t("Choose tools"), _t("Show, hide and reorder"), chevEl(), "button"); r.addEventListener("click", function () { eb.click(); }); g.appendChild(r); sc2.appendChild(g); }
    }
    function mountBookmarks(s) {
        var c = $("bookmarksContainer"); if (!c) return; s.appendChild(c);
        var side = $("bookmarkSidebar");
        // upstream closes its sidebar on any tap outside it; inside the shell it stays "open" for as long as the panel is
        if (side && window.MutationObserver) new MutationObserver(function () { if (P.open === "bookmarks" && !side.classList.contains("open")) side.classList.add("open"); }).observe(side, { attributes: true, attributeFilter: ["class"] });
        var bs = $("bookmarkSearch"); if (bs) { bs.placeholder = _t("Search bookmarks"); bs.setAttribute("aria-label", _t("Search bookmarks")); }
    }
    // The upstream sidebar is "open" exactly while its panel shows: opening loads the list through the upstream loader, leaving closes its menus.
    function bookmarksOpen(on) {
        var side = $("bookmarkSidebar"); if (!side) return;
        side.classList.toggle("open", on);
        try { if (on) { var cl = $("clearSearchButton"); if (cl) cl.click(); if (typeof loadBookmarks === "function") loadBookmarks(); } else if (typeof closeBookmarkMenus === "function") closeBookmarkMenus(); } catch (e) { console.error(e); }
    }
    // the upstream buttons are hidden, but the page's keyboard shortcuts still "click" them: those clicks open the shell's panel instead
    document.addEventListener("click", function (ev) {
        if (!ev.target.closest) return;
        var map = { todoListCont: "todo", bookmarkButton: "bookmarks", googleAppsCont: "apps", aiToolsIcon: "ai", menuButton: "customize" };
        for (var id in map) { var b = $(id); if (b && b.contains(ev.target)) { ev.stopImmediatePropagation(); ev.preventDefault(); openPanel(map[id], null); return; } }
    }, true);

    // ---- Projects: the developer, then "More from Dynamic Mack". Built from the validated list the app hands over; every string goes in as
    // text, and a link is only used when it points at the developer's GitHub account.
    var PJL = [], PJ_OK = /^https:\/\/github\.com\/mayank-sarathe(\/(?!\.{1,2}(?:[\/#]|$))[A-Za-z0-9._~-]+)*\/?(#[A-Za-z0-9._~-]*)?$/, PJ_ART = { mackdex: "images/proj_mackdex.webp", mack: "images/proj_mack.webp", vantage: "images/proj_vantage.webp", visionpath: "images/proj_visionpath.webp" };
    function renderProjects(s) {
        var sig = JSON.stringify(PJL); if (s.getAttribute("data-sig") === sig) return; s.setAttribute("data-sig", sig);
        s.textContent = "";
        var body = scroller(s);
        var dev = tx("div", "mdx-grp mdx-dev"); var ph = document.createElement("img"); ph.alt = ""; ph.src = "images/dev_photo.webp"; dev.appendChild(ph);
        var who = tx("span", "mdx-two"); who.appendChild(tx("b", "", "Mayank Sarathe")); who.appendChild(tx("span", "", _t("Developer of Mack"))); dev.appendChild(who);
        var su = tx("button", "mdx-btn heart", _t("Support")); su.type = "button"; su.addEventListener("click", function () { closePanel(); send("page:about:support"); }); dev.appendChild(su);
        body.appendChild(dev);
        body.appendChild(sub("More from Dynamic Mack"));
        body.appendChild(tx("p", "mdx-note", _t("Mack is one of several projects by the same developer. These are his own projects, not paid ads.")));
        PJL.forEach(function (p) {
            var card = tx("section", "mdx-pj" + (p.accent === "coral" ? " co" : ""));
            if (p.art && PJ_ART[p.art]) { var im = tx("img", "mdx-pj-art"); im.alt = ""; im.src = PJ_ART[p.art]; card.appendChild(im); }
            else card.appendChild(tx("div", "mdx-pj-letter", String(p.name || "?").charAt(0).toUpperCase()));
            var nm = tx("div", "mdx-pj-name"); if (p.id === "mackdex") nm.appendChild(logoImg()); nm.appendChild(tx("span", "", p.name)); if (p.tag) nm.appendChild(tx("span", "mdx-pj-tag", p.tag)); card.appendChild(nm);
            card.appendChild(tx("div", "mdx-pj-hl", p.headline));
            if (p.body) card.appendChild(tx("p", "", p.body));
            if (p.points && p.points.length) { var ul = tx("ul", ""); p.points.forEach(function (q) { ul.appendChild(tx("li", "", q)); }); card.appendChild(ul); }
            if (p.note) card.appendChild(tx("div", "mdx-pj-note", p.note));
            var links = tx("div", "mdx-pj-links");
            (p.links || []).forEach(function (l, i) { if (!PJ_OK.test(l.url)) return; var a = tx("a", (i || p.installed) ? "sec" : "pri", l.label); a.href = l.url; links.appendChild(a); });
            card.appendChild(links); body.appendChild(card);
        });
        if (!PJL.length) body.appendChild(tx("p", "mdx-note", _t("The list has not been fetched yet. It arrives with the filter lists, on Wi-Fi only.")));
        var g = group(), about = row(ib("info"), _t("About Mack"), _t("Version, licences, privacy"), chevEl(), "button");
        about.addEventListener("click", function () { closePanel(); send("page:about"); }); g.appendChild(about); body.appendChild(g);
        body.appendChild(tx("p", "mdx-note", _t("The list is refreshed from the developer's GitHub page together with the filter lists, on Wi-Fi only. Nothing else loads until you tap a link. Hide this panel's button in Customize.")));
    }
    // PROJECTS-END

    // ---- Shields: today's figures, the real daily totals as bars, Global Privacy Control, and the two real screens by name
    function mountShields(s) {
        var body = scroller(s);
        var top = tx("div", "mdx-grp mdx-sh-top"), r1 = tx("div", "mdx-sh-row"); r1.appendChild(tx("span", "mdx-n mdx-num", "")).setAttribute("data-s", "n"); r1.appendChild(tx("span", "", _t("blocked today"))); top.appendChild(r1);
        var sv = tx("div", "mdx-sh-saved"); ["saved", "all"].forEach(function (k) { sv.appendChild(tx("span", "", "")).setAttribute("data-s", k); }); top.appendChild(sv); body.appendChild(top);
        body.appendChild(sub("")).setAttribute("data-s", "dcap");
        var bars = tx("div", "mdx-grp mdx-bars"); bars.setAttribute("data-s", "bars"); bars.setAttribute("role", "img"); body.appendChild(bars);
        var g = group();
        var eye = row(ib("eye"), _t("Numbers"), _t("Off: counts show as dots"), switchEl("nums", "Show numbers")); g.appendChild(eye);
        var gpc = row(ib("priv"), _t("Global Privacy Control"), "", chevEl(), "button"); gpc.setAttribute("data-s", "gpc"); gpc.addEventListener("click", function () { chip("gpc"); }); g.appendChild(gpc);
        body.appendChild(g);
        // The WebView refuses mack:// addresses, so the page asks the browser for its own screens by name (page:shields, page:settings:privacy).
        var g2 = group(), hist = row(ib("shield"), _t("Shields history"), _t("What was blocked, by site"), chevEl(), "button"), set = row(ib("customize"), _t("Shields settings"), _t("Privacy and protection"), chevEl(), "button");
        hist.addEventListener("click", function () { closePanel(); send("page:shields"); }); set.addEventListener("click", function () { closePanel(); send("page:settings:privacy"); });
        g2.appendChild(hist); g2.appendChild(set); body.appendChild(g2);
    }
    function paintShields() {
        var s = P.slots.shields; if (!s || !state) return;
        var p = state.privacy || {}, shown = p.visible !== false, on = p.protected !== false, days = daysNow(), g = state.chips && state.chips.gpc;
        function put(k, t) { setText(s.querySelector('[data-s="' + k + '"]'), t); }
        put("n", shown ? fmt(p.today || 0) : DOTS);
        put("saved", shown ? _f("Today: %1$s saved", (p.dataToday || "0 KB") + " \u00b7 " + (p.timeToday || "0 s")) : _t("Numbers are hidden"));
        put("all", shown ? _f("All-time: %1$s blocked", fmt(p.all || 0)) + " \u00b7 " + (p.dataAll || "0 KB") + " \u00b7 " + (p.timeAll || "0 s") : "");
        put("dcap", (on ? "" : _t("Shields are paused.") + " ") + (days.length >= 2 ? _f("Last %1$s days (daily totals)", days.length) : _t("Daily totals appear after two days of use")));
        var bars = s.querySelector('[data-s="bars"]'), sig = JSON.stringify(days);
        if (bars.getAttribute("data-sig") !== sig) {
            bars.setAttribute("data-sig", sig); bars.textContent = ""; bars.hidden = days.length < 2;
            var mx = Math.max.apply(null, days.concat([1]));
            days.forEach(function (v) { var u = document.createElement("u"); u.style.height = Math.round(v / mx * 100) + "%"; bars.appendChild(u); });
            bars.setAttribute("aria-label", shown ? _f("Blocked per day, oldest first: %1$s", days.map(fmt).join(", ")) : _t("Blocked per day, oldest first"));
        }
        var gr = s.querySelector('[data-s="gpc"] .mdx-tx span'); setText(gr, g ? (g.state === "on" ? _t("On") : _t("Off")) : "");
        var sw = s.querySelector('[data-sw="nums"]'); if (sw) sw.setAttribute("aria-checked", String(shown));
    }

    // ---- Turbo downloads: the real Connections setting with its measured line, the live list (Pause, Resume, Cancel act on the real
    // download), what finished or failed, the three Downloads settings, and how it works. File names always go in as text. The page
    // never holds a web address or a file path: it names a download by an opaque id and the browser checks every request.
    var DLV = { pause: ["pause", "Pause"], resume: ["play", "Resume"], retry: ["retry", "Try again"], cancel: ["close", "Cancel"], open: ["chev", "Open"] };
    function dlSend(verb, id) { if (DLV[verb] && /^[0-9]{1,19}$/.test(String(id))) send("dl:" + verb + ":" + id); }
    // the browser sends live numbers only while this is on: the panel is open and the page is on screen
    function dlWatch() { var want = P.open === "turbo" && !document.hidden; if (want === DL.watch) return; DL.watch = want; send("dl:watch:" + (want ? "on" : "off")); }
    function nameParts(n) { n = String(n == null ? "" : n); var i = n.lastIndexOf("."); return i > 0 && n.length - i <= 9 ? [n.slice(0, i), n.slice(i)] : [n, ""]; }   // the ending stays readable when a long name is cut
    function ago(ms) {
        ms = Number(ms) || 0; if (!ms) return "";
        var sec = Math.max(0, (Date.now() - ms) / 1000);
        if (sec < 90) return _t("started just now"); if (sec < 3600) return _f("started %1$s min ago", Math.round(sec / 60)); if (sec < 86400) return _f("started %1$s h ago", Math.round(sec / 3600));
        try { return _f("started %1$s", new Date(ms).toLocaleDateString(root.lang || "en", { month: "short", day: "numeric" })); } catch (e) { return ""; }
    }
    function dlLine(a) {
        var size = a.total ? _f("%1$s of %2$s", a.done, a.total) : _f("%1$s so far", a.done), out = [];
        switch (a.stage) {
            case "downloading": out = [size, a.speed, a.left, a.conns > 1 ? _f("%1$s connections", a.conns) : a.conns === 1 ? _t("1 connection") : ""]; break;
            case "connecting": out = [_t("Checking the file")]; break;
            case "queued": out = [_t("Waiting for its turn")]; break;
            case "saving": out = [_t("Saving to your folder")]; break;
            case "paused": out = [_t("Paused"), size]; break;
            case "waiting": out = [a.note || _t("Waiting"), size]; break;
        }
        return out.filter(Boolean).join(" \u00b7 ");
    }
    function dlRow(id) {
        var r = tx("div", "mdx-dl"); r.setAttribute("role", "listitem"); r.setAttribute("data-id", id);
        var main = tx("div", "mdx-dl-main"), top = tx("div", "mdx-dl-top"), nm = tx("b", "mdx-dl-name"); nm.appendChild(tx("span", "st")); nm.appendChild(tx("span", "ex"));
        top.appendChild(nm); top.appendChild(tx("span", "mdx-dl-pct mdx-num")); main.appendChild(top);
        var bar = tx("div", "mdx-dl-bar"); bar.setAttribute("role", "progressbar"); bar.setAttribute("aria-valuemin", "0"); bar.setAttribute("aria-valuemax", "100"); bar.appendChild(document.createElement("i")); main.appendChild(bar);
        main.appendChild(tx("div", "mdx-dl-meta")); r.appendChild(main);
        var acts = tx("div", "mdx-dl-acts");
        ["go", "stop"].forEach(function (k) { var b = tx("button", "mdx-ib48"); b.type = "button"; b.setAttribute("data-slot", k); b.appendChild(tx("span", "")); b.hidden = true; acts.appendChild(b); });
        r.appendChild(acts);
        return r;
    }
    // one button is reused when Pause becomes Resume, so keyboard focus stays where it was
    function dlButton(b, verb, a) {
        if (!verb) { b.hidden = true; b.removeAttribute("data-dl"); return; }
        var word = verb === "resume" && a.stage === "waiting" ? _t("Try now") : _t(DLV[verb][1]);
        if (b.getAttribute("data-dl") !== verb) { b.setAttribute("data-dl", verb); b.firstChild.innerHTML = ic(DLV[verb][0]); }
        b.hidden = false; b.title = word; b.setAttribute("aria-label", word + ": " + a.name);
    }
    function dlPatch(r, a) {
        var parts = nameParts(a.name), nm = r.querySelector(".mdx-dl-name"), bar = r.querySelector(".mdx-dl-bar"), known = typeof a.pct === "number", can = a.can || [];
        setText(nm.firstChild, parts[0]); setText(nm.lastChild, parts[1]); if (nm.title !== a.name) nm.title = a.name;
        setText(r.querySelector(".mdx-dl-pct"), known ? a.pct + "%" : "");
        if (r.getAttribute("data-stage") !== a.stage) r.setAttribute("data-stage", a.stage);
        bar.classList.toggle("ind", !known && (a.stage === "downloading" || a.stage === "connecting" || a.stage === "saving"));
        var line = dlLine(a);
        if (known) { bar.setAttribute("aria-valuenow", String(a.pct)); bar.removeAttribute("aria-valuetext"); bar.firstChild.style.width = Math.max(0, Math.min(100, Number(a.fill != null ? a.fill : a.pct) || 0)) + "%"; }
        else { bar.removeAttribute("aria-valuenow"); bar.setAttribute("aria-valuetext", line || _t("Size unknown")); bar.firstChild.style.width = ""; }
        bar.setAttribute("aria-label", a.name);
        setText(r.querySelector(".mdx-dl-meta"), line);
        var go = ["pause", "resume", "retry"].filter(function (v) { return can.indexOf(v) >= 0; })[0];
        dlButton(r.querySelector('[data-slot="go"]'), go, a); dlButton(r.querySelector('[data-slot="stop"]'), can.indexOf("cancel") >= 0 ? "cancel" : null, a);
    }
    function mountTurbo(s) {
        var body = scroller(s); body.id = "mdxTurbo";
        function mark(e, k) { e.setAttribute("data-s", k); return e; }
        // two blocks that trade places: the live list leads while something is downloading, the speed setting leads when nothing is
        var speed = mark(tx("div", "mdx-blk"), "speed"), live = mark(tx("div", "mdx-blk"), "live");
        speed.appendChild(sub("Speed"));
        var sp = tx("div", "mdx-grp mdx-tu-speed"), seg = tx("div", "mdx-seg"); seg.setAttribute("role", "radiogroup"); seg.setAttribute("aria-label", _t("Connections per download")); mark(seg, "seg");
        sp.appendChild(seg); sp.appendChild(mark(tx("p", "mdx-tu-line", ""), "meas")); sp.appendChild(tx("p", "mdx-tu-fine", _t("Used by downloads that start or continue after you change it."))); speed.appendChild(sp); body.appendChild(speed);
        var head = tx("div", "mdx-subrow"); head.appendChild(mark(sub("Now downloading"), "acap"));
        var pa = mark(tx("button", "mdx-txt", _t("Pause all")), "pauseall"); pa.type = "button"; pa.hidden = true; pa.addEventListener("click", function () { send("dl:pauseall"); }); head.appendChild(pa);
        live.appendChild(mark(head, "ahead"));
        var list = mark(tx("div", "mdx-grp mdx-dl-list"), "active"); list.setAttribute("role", "list"); list.setAttribute("aria-label", _t("Downloads in progress")); list.hidden = true; live.appendChild(list);
        var none = mark(h("div", "mdx-empty mdx-grp", emptyArt()), "none"); none.appendChild(tx("b", "", _t("No downloads yet"))); none.appendChild(tx("span", "", _t("A file you download shows here while it arrives, with its speed and time left. Tap a download link on any page to start one."))); none.hidden = true; live.appendChild(none);
        live.appendChild(mark(tx("p", "mdx-note", _t("Nothing is downloading right now.")), "idle")).hidden = true;
        live.appendChild(mark(tx("p", "mdx-note", ""), "more")).hidden = true;
        body.appendChild(live);
        body.appendChild(mark(sub("Recent"), "rcap")).hidden = true;
        var rec = mark(group(), "recent"); rec.hidden = true; body.appendChild(rec);
        body.appendChild(mark(sub("Settings"), "scap")).hidden = true;
        var set = mark(group(), "set"); set.hidden = true;
        set.appendChild(mark(row(null, _t("Wi-Fi only"), _t("Downloads wait until you are on Wi-Fi or Ethernet"), switchEl("dlwifi", _t("Wi-Fi only"))), "wifi"));
        set.appendChild(mark(row(null, _t("Ask where to save each file"), _t("Rename the file or pick a folder first"), switchEl("dlask", _t("Ask where to save each file"))), "ask"));
        var mx = srow("dlmax", "Downloads at once", "The rest wait for their turn", [["1", "1"], ["2", "2"], ["3", "3"], ["4", "4"]]); mx.querySelector(".mdx-seg").classList.remove("mdx-wrap");   // four short numbers fit one line
        set.appendChild(mark(mx, "max"));
        body.appendChild(set);
        body.appendChild(sub("How Turbo works"));
        var how = tx("div", "mdx-grp mdx-tu-how");
        how.appendChild(tx("p", "", _t("Turbo fetches one file in several parts at the same time, each over its own connection, and joins them as they arrive.")));
        how.appendChild(tx("p", "", _t("It helps most with servers that limit the speed of each connection. A server that does not allow parts gets one plain connection, and the file is the same either way.")));
        how.appendChild(tx("p", "", _t("Your real speed still depends on your network and on the server.")));
        body.appendChild(how);
        var g = group(), allRow = row(ib("lanes"), _t("All downloads"), _t("The full list, with folders and sharing"), chevEl(), "button");
        allRow.addEventListener("click", function () { closePanel(); send("page:downloads"); }); g.appendChild(allRow); body.appendChild(g);
        body.addEventListener("click", function (ev) {
            var t = ev.target.closest ? ev.target : null, b; if (!t) return;
            if ((b = t.closest("[data-threads]")) && seg.contains(b)) { send("dl:threads:" + b.getAttribute("data-threads")); return; }   // the same real setting as the tile
            if ((b = t.closest('.mdx-seg[data-key="dlmax"] button'))) { var v = b.getAttribute("data-v"); send("dl:max:" + v); paintSeg(b.parentNode, v); return; }
            if ((b = t.closest("[data-fix]"))) { closePanel(); send("page:downloads"); return; }   // an expired link is replaced on the Downloads page
            if ((b = t.closest("[data-dl]"))) { var r = b.closest("[data-id]"); if (r) dlSend(b.getAttribute("data-dl"), r.getAttribute("data-id")); }
        });
    }
    function paintTurbo() {
        var s = P.slots.turbo; if (!s) return;
        function q(k) { return s.querySelector('[data-s="' + k + '"]'); }
        function vis(k, on) { var e = q(k); if (e.hidden === on) e.hidden = !on; }
        var tb = turboNow(), t = (state && state.turbo) || {}, d = dlNow(), w = dlWork();
        var seg = q("seg"), ssig = JSON.stringify([tb.choices, tb.threads]);
        if (seg.getAttribute("data-sig") !== ssig) {
            seg.setAttribute("data-sig", ssig);
            var had = seg.contains(document.activeElement) ? document.activeElement.getAttribute("data-threads") : null;
            seg.textContent = "";
            tb.choices.forEach(function (c) { var b = tx("button", "", c.label); b.type = "button"; b.setAttribute("role", "radio"); b.setAttribute("data-threads", String(c.k)); b.setAttribute("aria-checked", String(c.k === tb.threads)); if (String(c.label).length > 4) b.setAttribute("data-wide", ""); seg.appendChild(b); });
            if (had != null) { var again = seg.querySelector('[data-threads="' + had + '"]'); if (again) again.focus(); }
        }
        setText(q("meas"), typeof t.measured === "string" && t.measured ? t.measured : t.speedup ? t.speedup + "." : "");
        // the live list: rows are reused and patched in place, never rebuilt, so nothing flickers and focus stays put
        var list = q("active"), act = d ? d.active : [], seen = {}, at = list.firstChild;
        act.forEach(function (a) {
            var id = String(a.id), r = DL.rows[id]; seen[id] = 1;
            if (!r) r = DL.rows[id] = dlRow(id);
            if (r !== at) list.insertBefore(r, at); else at = at.nextSibling;
            dlPatch(r, a);
        });
        Object.keys(DL.rows).forEach(function (id) { if (!seen[id]) { var r = DL.rows[id]; if (r.contains(document.activeElement)) { var px = panel.querySelector(".mdx-px"); if (px) px.focus(); } if (r.parentNode) r.parentNode.removeChild(r); delete DL.rows[id]; } });
        // the live list leads while it has rows (moved only when that flips; focus is put back)
        var lv = q("live"), spd = q("speed"), lead = act.length > 0;
        if (lead !== (lv.nextSibling === spd)) { var fo = document.activeElement; if (lead) lv.parentNode.insertBefore(lv, spd); else lv.parentNode.insertBefore(spd, lv); if (fo && panel.contains(fo) && fo !== document.activeElement) try { fo.focus({ preventScroll: true }); } catch (e) { /* gone */ } }
        var rec = d ? d.recent || [] : [], nothing = !!d && !act.length && !rec.length;
        vis("ahead", !!d); vis("active", act.length > 0); vis("none", nothing); vis("idle", !!d && !act.length && rec.length > 0);
        setText(q("acap"), w.run || !w.n ? _t("Now downloading") : w.paused === w.n ? _t("Paused") : _t("Waiting"));
        vis("pauseall", act.filter(function (a) { return (a.can || []).indexOf("pause") >= 0; }).length >= 2);
        var more = d ? Math.max(0, d.more | 0) : 0; setText(q("more"), more ? _f("And %1$s more in All downloads.", more) : ""); vis("more", more > 0);
        // finished and failed: rebuilt only when the list itself changes (or a minute passes, for "started 3 min ago")
        var rg = q("recent"), rsig = JSON.stringify(rec) + "|" + Math.floor(Date.now() / 60000);
        vis("rcap", rec.length > 0); vis("recent", rec.length > 0);
        if (rg.getAttribute("data-sig") !== rsig) {
            rg.setAttribute("data-sig", rsig);
            var keep = rg.contains(document.activeElement) ? document.activeElement.closest("[data-id]") : null, keepId = keep && keep.getAttribute("data-id");
            rg.textContent = "";
            rec.forEach(function (x) {
                var ok = x.stage === "done", can = x.can || [], lead = tx("span", "mdx-ib"), trail = null, verb = can.indexOf("open") >= 0 ? "open" : can.indexOf("retry") >= 0 ? "retry" : null;
                lead.innerHTML = ic(ok ? "check" : "warn", ok ? "cok" : "cw");
                if (verb) { trail = tx("button", "mdx-btn q", _t(DLV[verb][1])); trail.type = "button"; trail.setAttribute("data-dl", verb); trail.setAttribute("aria-label", _t(DLV[verb][1]) + ": " + x.name); }
                else if (x.expired) { trail = tx("button", "mdx-btn q", _t("New link")); trail.type = "button"; trail.setAttribute("data-fix", "1"); trail.setAttribute("aria-label", _f("Open Downloads to give %1$s a new link", x.name)); }
                var r = row(lead, x.name, ok ? [x.size, ago(x.at)].filter(Boolean).join(" \u00b7 ") : [x.note || _t("Failed"), ago(x.at)].filter(Boolean).join(" \u00b7 "), trail);
                r.classList.add("mdx-dlr"); r.setAttribute("data-id", String(x.id)); r.querySelector(".mdx-tx b").title = x.name; rg.appendChild(r);
            });
            if (keepId) { var kb = rg.querySelector('[data-id="' + keepId + '"] button'); if (kb) kb.focus(); }
        }
        // settings: a row exists only when the browser reports that setting
        var hasW = !!d && typeof d.wifiOnly === "boolean", hasA = !!d && typeof d.ask === "boolean", hasM = !!d && typeof d.max === "number";
        vis("scap", hasW || hasA || hasM); vis("set", hasW || hasA || hasM); vis("wifi", hasW); vis("ask", hasA); vis("max", hasM);
        if (hasW) q("wifi").querySelector(".mdx-sw").setAttribute("aria-checked", String(d.wifiOnly));
        if (hasA) q("ask").querySelector(".mdx-sw").setAttribute("aria-checked", String(d.ask));
        if (hasM) paintSeg(q("max").querySelector(".mdx-seg"), d.max);
    }
    // a `dl` message: new numbers for the open panel, at most about twice a second; the tile follows only when its caption would change
    function dlPaint() {
        DL.t = 0; DL.last = Date.now();
        var w = dlWork(); if (w.run + "|" + w.paused + "|" + w.n !== DL.tileSig) fillTrio();
        if (P.open === "turbo" && !document.hidden) paintPanel();
    }
    function applyDl(d) { if (!state || !d || typeof d !== "object") return; state.downloads = d; if (!DL.t) DL.t = setTimeout(dlPaint, Math.max(0, 450 - (Date.now() - DL.last))); }
    document.addEventListener("visibilitychange", dlWatch);

    // ---- Screen sharing: the state the browser vouches for, how it works, and the MackDex connection (moved here from the canvas)
    function mountSharing(s) {
        var body = scroller(s);
        var g = group(); g.setAttribute("data-s", "state"); body.appendChild(g);
        body.appendChild(sub("How sharing works"));
        var steps = group();
        [[_t("Open the meeting here"), _t("No app to install")], [_t("Press Share in the meeting"), _t("Mack asks before anything is shared")], [_t("A ring closes while you are live"), _t("Stop from the ring at any time")]].forEach(function (t, i) {
            steps.appendChild(row(tx("span", "mdx-ib mdx-step", String(i + 1)), t[0], t[1]));
        });
        body.appendChild(steps);
        body.appendChild(sub("MackDex")).setAttribute("data-s", "mh");
        var m = group(), mr = row(null, "MackDex", "", chevEl(), "button"); mr.setAttribute("data-s", "mackdex"); mr.insertBefore((function () { var x = tx("span", "mdx-ib"); x.appendChild(logoImg()); return x; })(), mr.firstChild);
        mr.addEventListener("click", function () { chip("mackdex"); }); m.appendChild(mr); body.appendChild(m);
    }
    function paintSharing() {
        var s = P.slots.sharing; if (!s) return;
        var sh = shareNow(), g = s.querySelector('[data-s="state"]'), sig = sh.k + sh.t + sh.s;
        if (g.getAttribute("data-sig") !== sig) {
            g.setAttribute("data-sig", sig); g.textContent = "";
            var lead = tx("span", "mdx-ib"); lead.innerHTML = sh.ico || ic("screen");
            var trail = null;
            if (sh.k === "needs" || sh.k === "live") { trail = tx("button", "mdx-btn " + sh.cls, sh.btn); trail.type = "button"; trail.addEventListener("click", function () { send(sh.k === "live" ? "share:stop" : "share:fix"); }); }
            g.appendChild(row(lead, sh.t, sh.k === "label" ? _t("No status is shown until the browser can check it") : sh.s, trail));
        }
        // MackDex: the helper state the browser reports (ready, untrusted, missing); worded by the browser's own chip label when there is one
        var c = state && state.chips && state.chips.mackdex, hs = state && state.helper, mr = s.querySelector('[data-s="mackdex"]');
        var text = c && c.label ? _t(c.label) : hs === "ready" ? _t("Connected") : hs === "untrusted" ? _t("Installed, not verified") : hs === "missing" ? _t("Not installed. Mack works without it") : "";
        setText(mr.querySelector(".mdx-tx span"), text);
        mr.hidden = !state; s.querySelector('[data-s="mh"]').hidden = !state;
    }

    // ---- Customize, top to bottom: Start Page, Theme, the trio style, what shows on this page, Tabs, Help, then everything else under More options
    var SWITCHES = {
        hero: { title: "Shields, Turbo and sharing", sub: "The row with the ribbon", get: function (s) { return s.hero !== false; }, set: function (on) { show("hero", on); } },
        clock: { title: "Clock and date", sub: null, get: function (s) { return s.clock !== false; }, set: function (on) { show("clock", on); } },
        meet: { title: "Meeting shortcuts", sub: null, get: function (s) { return !(s.privacy && s.privacy.meetings === false); }, set: function (on) { show("meetings", on); } },
        nums: { title: "Numbers", sub: "Off: counts show as dots", get: function (s) { return !(s.privacy && s.privacy.visible === false); }, set: function (on) { show("privacy", on); } },
        proj: { title: "Projects and developer credit", sub: "The Projects button and panel", get: function (s) { return s.projects !== false; }, set: function (on) { show("projects", on); } },
        motion: { title: "Motion", sub: "Off: nothing slides or fades", get: function () { return ls("mdxMotion") !== "0"; }, set: function (on) { lset("mdxMotion", on ? "1" : "0"); root.classList.toggle("mdx-rm", !on); } },
        tabhover: { title: "Open on hover", sub: null, get: function (s) { return !!(s.tabs && s.tabs.hover !== false); }, set: function (on) { send("tabhover:" + (on ? "on" : "off")); } },
        dlwifi: { title: "Wi-Fi only", sub: null, get: function (s) { return !!(s.downloads && s.downloads.wifiOnly); }, set: function (on) { send("dl:wifi:" + (on ? "on" : "off")); } },
        dlask: { title: "Ask where to save each file", sub: null, get: function (s) { return !!(s.downloads && s.downloads.ask); }, set: function (on) { send("dl:ask:" + (on ? "on" : "off")); } },
        td: { title: "True Dark", sub: "Off: the older filtered Dark, which dulls app icons", get: function () { return root.classList.contains("mdx-td"); }, set: setTrueDark }
    };
    // Phone layout: one switch per part, for the way of holding the phone chosen above them (PE.form). Kept by the page itself (see PARTS).
    var PE = { form: "port", seen: "" };
    PARTS.forEach(function (d) {
        SWITCHES["part:" + d[0]] = { title: d[1], sub: "", get: function () { return partOn(PE.form, d[0]); }, set: function (on) { setPart(PE.form, d[0], on); partsChanged(); } };
    });
    function partsChanged() { layout(); if (P.open === "customize") paintCustomize(); }
    // why a part's switch does nothing just now: the browser's own switch for it is off
    function partNote(k, s) {
        if (k === "clock" || k === "greet") return s.clock === false ? _t("Off under Show on this page") : "";
        if (k === "trio") return s.hero === false ? _t("Off under Show on this page") : "";
        if (k === "meet") return s.privacy && s.privacy.meetings === false ? _t("Off under Show on this page") : "";
        if (k === "projects") return s.projects === false ? _t("Off under Show on this page") : "";
        if (k === "search") return PE.form === "port" ? _t("The address bar above does the same") : "";
        if (k === "todo" && window.mdxTodo && window.mdxTodo.available === false) return _t("Not available in this tab");
        return offered(k) ? "" : _t("Off under More options");
    }
    // every "show on this page" switch is a real browser setting: hero:, clock:, meetings:, privacy:, projects: with show or hide
    function show(key, on) { send(key + ":" + (on ? "show" : "hide")); }
    function switchRow(k) { var d = SWITCHES[k]; return row(null, _t(d.title), d.sub ? _t(d.sub) : d.sub, switchEl(k, d.title)); }
    function srow(key, title, subText, opts) {
        var r = tx("div", "mdx-row"), l = tx("div", "mdx-rl"); l.appendChild(tx("b", "", _t(title))); if (subText) l.appendChild(tx("span", "", _t(subText))); r.appendChild(l);
        var g = segEl(key, opts, title); if (opts.length > 3) g.classList.add("mdx-wrap"); r.appendChild(g); return r;
    }
    function mountCustomize(s) {
        var body = scroller(s); body.id = "mdxCustomize";
        function seg(label, key, opts) { var l = sub(label); body.appendChild(l); var w = tx("div", "mdx-segrow"); w.appendChild(segEl(key, opts, label)); body.appendChild(w); return [l, w]; }
        seg("Start Page", "page", [["classic", "Classic"], ["my", "Material Mack"]]);
        seg("Theme", "mode", [["SYSTEM", "System"], ["LIGHT", "Light"], ["DARK", "Dark"]]);
        seg("Shields, Turbo and sharing", "trio", [["compact", "Compact"], ["expanded", "Expanded"]]);
        var tn = tx("p", "mdx-note", _t("Compact is used while the page is this narrow. Your choice comes back when there is room.")); tn.id = "mdxTrioNote"; tn.hidden = true; body.appendChild(tn);
        body.appendChild(sub("Show on this page"));
        var g = group(); ["hero", "clock", "meet", "nums", "proj", "motion"].forEach(function (k) { g.appendChild(switchRow(k)); }); body.appendChild(g);
        // Phone layout (a phone's own screen only): which parts show upright and which on its side
        var ph = tx("div", ""); ph.id = "mdxPhoneSection"; ph.hidden = true; ph.style.display = "none";
        ph.appendChild(sub("Phone layout")); var pw = tx("div", "mdx-segrow"); pw.appendChild(segEl("phoneForm", [["port", "Phone upright"], ["land", "Phone on its side"]], "Phone layout")); ph.appendChild(pw);
        var pn = tx("p", "mdx-note", ""); pn.id = "mdxPhoneNote"; ph.appendChild(pn);
        var pg = group(); pg.id = "mdxPhoneParts"; PARTS.forEach(function (d) { pg.appendChild(switchRow("part:" + d[0])); });
        var pr = row(null, _t("Back to the default"), "", chevEl(), "button"); pr.id = "mdxPhoneReset";
        pr.addEventListener("click", function () { PARTS.forEach(function (d) { setPart(PE.form, d[0], PART_DEF[PE.form][d[0]]); }); partsChanged(); });
        pg.appendChild(pr); ph.appendChild(pg); body.appendChild(ph);
        // Tabs: a browser setting surfaced here (tablet and desktop layouts only); it stays hidden until the browser says the layout can be chosen
        var tabs = tx("div", ""); tabs.id = "mdxTabsSection"; tabs.hidden = true; tabs.style.display = "contents";
        tabs.appendChild(sub("Tabs")); var tw = tx("div", "mdx-segrow"); tw.appendChild(segEl("tabsPos", [["TOP", "Top"], ["SIDE_START", "Left"], ["SIDE_END", "Right"]], "Tabs")); tabs.appendChild(tw);
        var tm = tx("div", "mdx-segrow"); tm.id = "mdxTabsMode"; tm.appendChild(segEl("tabsMode", [["EXPANDED", "Expanded"], ["COMPACT", "Compact"], ["AUTO_HIDE", "Auto-hide"]], "Side tabs")); tabs.appendChild(tm);
        var tg = group(); tg.id = "mdxTabsMore"; tg.appendChild(row(null, _t("Open on hover"), _t("A compact or hidden panel opens under the pointer"), switchEl("tabhover", "Open side tabs on hover")));
        var twr = row(null, _t("Reset the panel width"), "", chevEl(), "button"); twr.id = "mdxTabsWidth"; twr.addEventListener("click", function () { send("tabwidth:reset"); }); tg.appendChild(twr); tabs.appendChild(tg);
        var tnote = tx("p", "mdx-note", ""); tnote.id = "mdxTabsNote"; tnote.hidden = true; tabs.appendChild(tnote);
        body.appendChild(tabs);
        // Help: each row exists only when the browser has something to open (no dead buttons)
        var help = tx("div", ""); help.id = "mdxHelpSection"; help.hidden = true; help.style.display = "contents";
        help.appendChild(sub("Help")); var hg = group();
        var tour = row(ib("play"), _t("Take the tour"), _t("About two minutes"), chevEl(), "button"); tour.id = "mdxTourRow"; tour.addEventListener("click", function () { closePanel(); send("page:tour"); });
        var newsTrail = tx("span", ""); newsTrail.style.cssText = "display:flex;align-items:center;gap:6px"; var chip = tx("span", "mdx-chip", _t("New")); chip.id = "mdxNewsChip"; chip.style.cssText = "background:var(--accent)!important;color:var(--onAccent)"; newsTrail.appendChild(chip); newsTrail.appendChild(chevEl());
        var news = row(ib("star"), _t("What is new"), _t("Version notes"), newsTrail, "button"); news.id = "mdxNewsRow"; news.addEventListener("click", function () { closePanel(); send("news:open"); });
        hg.appendChild(tour); hg.appendChild(news); help.appendChild(hg); body.appendChild(help);
        // More options: the browser-layout choices mirrored from Classic, the greeting name, the true Dark preview, then the upstream page's own options
        var more = document.createElement("details"); more.className = "mdx-more"; more.id = "mdxMore";
        var sm = document.createElement("summary"); sm.className = "mdx-grp"; sm.appendChild(row(ib("customize"), _t("More options"), _t("Browser layout, clock style, language, backup"), chevEl())); more.appendChild(sm);
        var mb = tx("div", "mdx-morebody"); more.appendChild(mb);
        var lay = group(); lay.id = "mdxLayoutSection"; lay.setAttribute("aria-label", _t("Browser layout"));
        lay.appendChild(srow("style", "Layout style", null, [["AUTO", "Auto"], ["MACOS", "macOS"], ["WIN11", "Win 11"], ["WIN10", "Win 10"], ["CHROMEOS", "ChromeOS"]]));
        lay.appendChild(srow("abar", "Address bar position", null, [["SPLIT", "Split"], ["BOTTOM", "Bottom"], ["TOP", "Top"]]));
        lay.appendChild(srow("bar", "Bookmarks bar", null, [["ALWAYS", "Always"], ["NEW_TAB", "New Tab"], ["HIDE", "Hide"]]));
        lay.appendChild(srow("bgKind", "New Tab background", "Classic start page only", [["CLEAN", "Clean"], ["GRADIENT", "Gradients"], ["IMAGE", "Image"]]));
        mb.appendChild(lay);
        var misc = group(); misc.id = "mdxSection";
        var nameRow = tx("label", "mdx-rw"), nt = tx("span", "mdx-tx"); nt.appendChild(tx("b", "", _t("Name in the greeting"))); nameRow.appendChild(nt);
        var ni = document.createElement("input"); ni.type = "text"; ni.maxLength = 60; ni.id = "mdxName"; ni.setAttribute("aria-label", _t("Name in the greeting")); ni.value = ls("userText") || "";
        ni.addEventListener("input", function () { var v = ni.value.trim(); if (v) lset("userText", v); else { try { localStorage.removeItem("userText"); } catch (e) { /* blocked */ } } greet(); });
        nameRow.appendChild(ni); misc.appendChild(nameRow); misc.appendChild(switchRow("td")); mb.appendChild(misc);
        var mbar = $("menuBar"); if (mbar) mb.appendChild(mbar);
        body.appendChild(more);
        body.addEventListener("click", function (ev) {
            var b = ev.target.closest && ev.target.closest(".mdx-seg button"); if (!b || !body.contains(b)) return;
            var k = b.parentNode.getAttribute("data-key"), v = b.getAttribute("data-v");
            if (k === "page") { if (v === "classic" && window.mackdexStartPage) window.mackdexStartPage(false); return; }   // the browser loads the Classic page into this tab
            if (k === "phoneForm") { PE.form = v === "land" ? "land" : "port"; paintCustomize(); return; }
            if (k === "mode") send("mode:" + v);
            else if (k === "trio") send("trio:" + v);
            else if (k === "tabsPos") send("tabs:" + v);        // TOP, SIDE_START, SIDE_END
            else if (k === "tabsMode") send("tabmode:" + v);    // EXPANDED, COMPACT, AUTO_HIDE
            else if (k === "bgKind") send(v === "CLEAN" ? "bg:clean" : v === "IMAGE" ? "bg:image" : "bg:grad:0");
            else send({ style: "style:", abar: "abar:", bar: "bar:" }[k] + v);
            paintSeg(b.parentNode, v);
        });
    }
    // switches anywhere in the shell (Customize and the Shields panel share the Numbers switch)
    if (panel) panel.addEventListener("click", function (ev) {
        var r = ev.target.closest && ev.target.closest(".mdx-rw"), sw = r && r.querySelector(".mdx-sw"); if (!sw || (ev.target.closest("button") && ev.target.closest("button") !== sw) || ev.target.closest("input")) return;
        var k = sw.getAttribute("data-sw"), on = sw.getAttribute("aria-checked") !== "true";
        sw.setAttribute("aria-checked", String(on)); SWITCHES[k].set(on);   // the whole 60 dp row is the touch target
    });
    function paintCustomize() {
        var body = $("mdxCustomize"); if (!body) return;
        var s = state || {}, c = s.classic || {};
        function g(k) { return body.querySelector('.mdx-seg[data-key="' + k + '"]'); }
        paintSeg(g("page"), "my"); paintSeg(g("mode"), c.mode || "SYSTEM");
        paintSeg(g("trio"), trioWant());   // while the setting is `auto` (or the page is narrow) this shows the style in use
        var note = $("mdxTrioNote"); if (note) note.hidden = !(trioSetting() === "expanded" && !trioRoom());
        ["style", "bar", "abar", "bgKind"].forEach(function (k) { paintSeg(g(k), c[k]); });
        var ab = g("abar"); if (ab) ab.classList.toggle("mdx-dim", c.touch === false);
        // Phone layout: shown on a phone's own screen (never on a tablet, nor on MackDex's large screen); it opens on the way the phone is held now
        var phs = $("mdxPhoneSection");
        if (phs) {
            var okP = phoneScreen() && !bigScreen(), cur = phoneForm() || "port"; phs.hidden = !okP; phs.style.display = okP ? "contents" : "none";
            if (PE.seen !== cur) { PE.seen = cur; PE.form = cur; }
            paintSeg(g("phoneForm"), PE.form);
            setText($("mdxPhoneNote"), PE.form === "land" ? _t("What the page shows while the phone is on its side. Customize always stays.") : _t("What the page shows while the phone is held upright. Customize always stays."));
            var changed = false;
            PARTS.forEach(function (d) {
                var sw = body.querySelector('[data-sw="part:' + d[0] + '"]'), r = sw && sw.closest(".mdx-rw"); if (!r) return;
                setText(r.querySelector(".mdx-tx span"), partNote(d[0], s));
                if (typeof parts[PE.form][d[0]] === "boolean") changed = true;
            });
            var rs = $("mdxPhoneReset"); if (rs) { rs.hidden = !changed; rs.style.display = changed ? "" : "none"; setText(rs.querySelector(".mdx-tx span"), PE.form === "land" ? _t("The search box, Meetings and Customize") : _t("Everything but the search box")); }
        }
        all(".mdx-sw", body).forEach(function (sw) { var d = SWITCHES[sw.getAttribute("data-sw")]; if (d) sw.setAttribute("aria-checked", String(!!d.get(s))); });
        // Tabs: `s.tabs = {position, mode, width, hover, available, shown, note, labels, modes}` from the tab-layout setting.
        // Absent or unavailable = the section is not shown. Never on phones. The labels are the browser's own (already swapped for right-to-left).
        var t = s.tabs, ts = $("mdxTabsSection");
        if (ts) {
            var okT = !!t && typeof t === "object" && t.available !== false && F !== "phone"; ts.hidden = !okT; ts.style.display = okT ? "contents" : "none";
            if (okT) {
                var pos = t.position || "TOP", side = pos !== "TOP";
                [["tabsPos", t.labels], ["tabsMode", t.modes]].forEach(function (p) { if (p[1] && typeof p[1] === "object") all("button", g(p[0])).forEach(function (b) { var l = p[1][b.getAttribute("data-v")]; if (typeof l === "string" && l) setText(b, l); }); });
                paintSeg(g("tabsPos"), pos); paintSeg(g("tabsMode"), t.mode || "EXPANDED");
                [$("mdxTabsMode"), $("mdxTabsMore")].forEach(function (e) { e.hidden = !side; e.style.display = side ? "" : "none"; });
                var hv = body.querySelector('[data-sw="tabhover"]'); if (hv) hv.setAttribute("aria-checked", String(t.hover !== false));
                setText($("mdxTabsWidth").querySelector(".mdx-tx span"), t.width ? _f("Now %1$s dp", t.width) : "");
                var tn = $("mdxTabsNote"), nt = typeof t.note === "string" ? t.note : ""; setText(tn, nt); tn.hidden = !nt;   // why what is on screen differs from the choice
            }
        }
        var tour = $("mdxTourRow"), news = $("mdxNewsRow"), help = $("mdxHelpSection"), hasTour = s.tour === true, hasNews = typeof s.whatsNew === "boolean";
        if (tour) { tour.hidden = !hasTour; tour.style.display = hasTour ? "" : "none"; }
        if (news) { news.hidden = !hasNews; news.style.display = hasNews ? "" : "none"; setText(news.querySelector(".mdx-tx span"), s.whatsNew ? _t("New in this version") : _t("Version notes")); $("mdxNewsChip").hidden = !s.whatsNew; $("mdxNewsChip").style.display = s.whatsNew ? "" : "none"; }
        if (help) { help.hidden = !(hasTour || hasNews); help.style.display = help.hidden ? "none" : "contents"; }
    }

    var PANELS = {
        todo: { title: "To-Do", side: "l", sib: LEFT, mount: mountTodo, count: todoCount },
        projects: { title: "Projects", side: "l", sib: LEFT, mount: function () {}, paint: function () { renderProjects(P.slots.projects); }, logo: true },
        ai: { title: "AI tools", side: "l", sib: LEFT, mount: mountAi },
        bookmarks: { title: "Bookmarks", side: "r", sib: RIGHT, mount: mountBookmarks, count: function () { var c = $("mdxBmCount"); return c ? parseInt(c.textContent, 10) || 0 : 0; }, act: { icon: "plus", label: "Add bookmark", run: function () { var a = $("bookmarkMenuAdd"); if (a) a.click(); } }, enter: function () { bookmarksOpen(true); }, leave: function () { bookmarksOpen(false); } },
        apps: { title: "Apps", side: "r", sib: RIGHT, mount: mountApps },
        customize: { title: "Customize", side: "r", sib: RIGHT, mount: mountCustomize, paint: paintCustomize },
        shields: { title: "Shields", side: "r", sib: TRIO3, mount: mountShields, paint: paintShields },
        turbo: { title: "Turbo downloads", side: "r", sib: TRIO3, mount: mountTurbo, paint: paintTurbo, count: function () { return dlWork().n; } },
        sharing: { title: "Screen sharing", side: "r", sib: TRIO3, mount: mountSharing, paint: paintSharing }
    };
    function retitle() {
        var id = P.open, d = PANELS[id]; if (!d) return;
        var pico = panel.querySelector(".mdx-pico"); pico.textContent = ""; if (d.logo) pico.appendChild(logoImg()); else pico.innerHTML = ic(ICON_OF[id]);
        setText(panel.querySelector(".mdx-ptitle"), _t(d.title));
        var cnt = panel.querySelector(".mdx-pcnt"), n = d.count ? d.count() : 0; cnt.hidden = !n; setText(cnt, n ? String(n) : "");
        var acts = panel.querySelector(".mdx-pacts"); acts.textContent = "";
        if (d.act) { var ab = tx("button", ""); ab.type = "button"; ab.setAttribute("aria-label", _t(d.act.label)); ab.title = _t(d.act.label); ab.innerHTML = ic(d.act.icon); ab.addEventListener("click", function (ev) { ev.stopPropagation(); d.act.run(); }); acts.appendChild(ab); /* upstream closes its dialogs on any click that reaches the document */ }
        // the side's three panels, icon + name; a panel that is switched off (Projects, or an upstream block) leaves the switcher
        var swi = panel.querySelector(".mdx-swi"), sibs = (d.sib || []).filter(offered); swi.textContent = ""; swi.hidden = sibs.length < 2;
        sibs.forEach(function (k) {
            var b = tx("button", ""); b.type = "button"; b.setAttribute("role", "tab"); b.setAttribute("aria-selected", String(k === id)); b.setAttribute("data-swi", k);
            if (k === "projects") b.appendChild((function () { var im = logoImg(); im.style.cssText = "width:20px;height:20px"; return im; })()); else b.innerHTML = ic(ICON_OF[k]);
            b.appendChild(tx("span", "", _t(NAMES[k]))); b.addEventListener("click", function () { if (k !== P.open) openPanel(k, null); });
            swi.appendChild(b);
        });
        all("[data-open]").forEach(function (b) { if (b.hasAttribute("aria-expanded")) b.setAttribute("aria-expanded", String(b.getAttribute("data-open") === id)); });
    }
    function paintPanel() { var d = PANELS[P.open]; if (!d) return; if (d.paint) d.paint(); var cnt = panel.querySelector(".mdx-pcnt"), n = d.count ? d.count() : 0; cnt.hidden = !n; setText(cnt, n ? String(n) : ""); }
    function showPanel(id, swap) {
        var d = PANELS[id]; P.open = id;
        Object.keys(P.slots).forEach(function (k) { P.slots[k].hidden = k !== id; });
        var s = slot(id); s.hidden = false;
        panel.setAttribute("data-side", d.side); retitle(); if (d.enter) d.enter(); paintPanel();
        if (!swap) { panel.classList.remove("tall"); void panel.offsetWidth; }
        panel.classList.add("on"); scrim.classList.add("on"); panel.setAttribute("aria-hidden", "false"); document.body.classList.add("mdx-panel-open");
        if (cv) cv.inert = true;
        var nv = $("mdxCorners"); if (nv) nv.inert = true;   // the floating buttons are outside the canvas: they rest with it while a panel is open
        send("panel:" + id);   // Android Back now belongs to the page until the panel closes
        dlWatch();             // live download numbers are asked for only while the Turbo panel shows
        if (id === "customize") syncCorners();   // opening Customize clears the "something new" dot
        var f = swap ? panel.querySelector('[data-swi="' + id + '"]') : panel.querySelector(".mdx-px"); if (f) try { f.focus({ preventScroll: true }); } catch (e) { /* not focusable yet */ }
    }
    function openPanel(id, from) {
        var d = PANELS[id]; if (!d || !panel) return;
        if (d.sib && !offered(id)) return;
        if (from) P.from = from;
        clearTimeout(P.wait);
        if (P.open === id) { closePanel(); return; }
        if (P.open) {
            var old = PANELS[P.open]; if (old.leave) old.leave();
            if (old.side === d.side) { showPanel(id, true); return; }             // the same side swaps in place
            panel.classList.remove("on"); P.open = null; P.wait = setTimeout(function () { showPanel(id, false); }, reduced() ? 0 : 160);   // a different side waits for the first to leave
            return;
        }
        showPanel(id, false);
    }
    function closePanel() {
        clearTimeout(P.wait);
        if (!panel || !P.open) return;
        var old = PANELS[P.open]; if (old.leave) old.leave();
        P.open = null; panel.classList.remove("on"); scrim.classList.remove("on"); panel.setAttribute("aria-hidden", "true"); document.body.classList.remove("mdx-panel-open");
        panel.style.removeProperty("--mdx-drag");
        if (cv) cv.inert = false;
        var nv2 = $("mdxCorners"); if (nv2) nv2.inert = false;
        all("[data-open]").forEach(function (b) { if (b.hasAttribute("aria-expanded")) b.setAttribute("aria-expanded", "false"); });
        send("panel:none"); syncCorners(); dlWatch();
        var f = P.from; P.from = null; if (f && f.focus && document.contains(f)) try { f.focus({ preventScroll: true }); } catch (e) { /* gone */ }
    }
    if (panel) {
        panel.querySelector(".mdx-px").addEventListener("click", function () { closePanel(); });
        scrim.addEventListener("click", function () { closePanel(); });
        document.addEventListener("keydown", function (ev) {
            if (!P.open) return;
            if (ev.key === "Escape") {
                // an upstream menu or dialog inside the panel takes Escape first
                if (document.querySelector(".bookmark-menu.open, #editBookmarkModal[style*='block'], #aiToolsSettingsModal[style*='flex'], #aiToolsSettingsModal[style*='block'], #prompt-modal-container[style*='flex']")) return;
                ev.preventDefault(); closePanel(); return;
            }
            if (ev.key === "Tab") {   // focus stays inside the open dialog
                var f = all('button, [href], input, select, textarea, summary, [tabindex]:not([tabindex="-1"])', panel).filter(function (e) { return !e.disabled && e.offsetParent !== null; });
                if (!f.length) return;
                var first = f[0], last = f[f.length - 1], a = document.activeElement;
                if (!panel.contains(a)) { ev.preventDefault(); first.focus(); }
                else if (ev.shiftKey && a === first) { ev.preventDefault(); last.focus(); }
                else if (!ev.shiftKey && a === last) { ev.preventDefault(); first.focus(); }
            }
        });
        // the sheet handle: tap toggles the two stops, drag up for the tall one, drag down 80 dp to shrink or close
        (function () {
            var grab = panel.querySelector(".mdx-grab"), y0 = null, moved = 0;
            grab.addEventListener("pointerdown", function (e) { y0 = e.clientY; moved = 0; try { grab.setPointerCapture(e.pointerId); } catch (x) { /* no capture */ } panel.classList.add("mdx-dragging"); });
            grab.addEventListener("pointermove", function (e) { if (y0 == null) return; moved = e.clientY - y0; panel.style.setProperty("--mdx-drag", Math.max(0, moved) + "px"); });
            function end() {
                if (y0 == null) return; y0 = null; panel.classList.remove("mdx-dragging"); panel.style.removeProperty("--mdx-drag");
                var tall = panel.classList.contains("tall");
                if (Math.abs(moved) < 8) panel.classList.toggle("tall"); else if (moved < -40) panel.classList.add("tall"); else if (moved > 80) { if (tall) panel.classList.remove("tall"); else closePanel(); }
            }
            grab.addEventListener("pointerup", end); grab.addEventListener("pointercancel", end);
            grab.addEventListener("keydown", function (e) { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); panel.classList.toggle("tall"); } });
        })();
        var tl = $("todoullist"); if (tl && window.MutationObserver) new MutationObserver(function () { if (P.open === "todo") paintPanel(); }).observe(tl, { childList: true, subtree: true, attributes: true, attributeFilter: ["class"] });
        var bc = $("mdxBmCount"); if (bc && window.MutationObserver) new MutationObserver(function () { if (P.open === "bookmarks") paintPanel(); }).observe(bc, { childList: true, characterData: true, subtree: true });
    }

    // ------------------------------------------------------------------ Bookmarks: count, add, folder counts, letter tiles, empty state, footer link
    function bookmarksSidebar() {
        var list = $("bookmarkList"); if (!list || bookmarksSidebar.done) return; bookmarksSidebar.done = true;
        var on = function (id, fn) { var e = $(id); if (e) e.addEventListener("click", fn); };
        on("mdxBmAdd", function () { var a = $("bookmarkMenuAdd"); if (a) a.click(); });
        on("mdxBmEmptyAdd", function () { var a = $("bookmarkMenuAdd"); if (a) a.click(); });
        on("mdxBmClose", function () { closePanel(); });
        on("mdxBmManage", function () { send("page:bookmarks"); });
        var queued = false;
        function refresh() {
            queued = false;
            var items = list.querySelectorAll("li[data-url]"), seen = {}, n = 0;
            items.forEach(function (li) { var u = li.getAttribute("data-url"); if (!seen[u]) { seen[u] = 1; n++; } });
            var c = $("mdxBmCount"); if (c) setText(c, String(n));
            var empty = $("mdxBmEmpty"); if (empty) empty.hidden = n > 0;
            $("bookmarkSidebar").classList.toggle("mdx-bm-none", n === 0);
            list.querySelectorAll("li[data-url] > a").forEach(function (a) {
                var img = a.querySelector("img.favicon"); if (!img) return;
                var fallback = /offline\.svg/.test(img.getAttribute("src") || "");
                var tile = a.querySelector(".mdx-letter");
                if (fallback && !tile) {
                    var t = a.parentNode.getAttribute("data-title") || a.parentNode.getAttribute("data-url") || "?", u = a.parentNode.getAttribute("data-url") || "", hue = 0;
                    for (var i = 0; i < u.length; i++) hue = (hue * 31 + u.charCodeAt(i)) % 360;
                    tile = h("span", "mdx-letter", ""); tile.textContent = (t.replace(/^[^A-Za-z0-9]+/, "").charAt(0) || "\u25cf").toUpperCase(); tile.style.setProperty("--h", String(hue));
                    a.insertBefore(tile, img);
                }
                if (tile) tile.hidden = !fallback;
                img.classList.toggle("mdx-fb", fallback);
            });
        }
        new MutationObserver(function () { if (!queued) { queued = true; requestAnimationFrame(refresh); } }).observe(list, { childList: true, subtree: true, attributes: true, attributeFilter: ["src"] });
        refresh();
    }

    // ------------------------------------------------------------------ apply a state: every value is redrawn in place, nothing is rebuilt that did not change
    function apply(s) {
        state = s;
        if (s.meetHosts && s.meetHosts.length) { MH = s.meetHosts; drawGo(); }
        document.body.classList.toggle("mdx-no-hero", s.hero === false);
        document.body.classList.toggle("mdx-no-clock", s.clock === false);
        document.body.classList.toggle("mdx-no-projects", s.projects === false);
        renderMeetings(s);
        PJL = s.projectList || [];
        renderEngines(s.engines, s.engine);
        syncShortcuts(s.shortcuts); syncTheme(s.theme);
        syncCorners();
        layout();          // the trio style, the clock switch and hidden blocks change the sizes
        greet();
        if (P.open) { if (PANELS[P.open].sib && !offered(P.open)) closePanel(); else { retitle(); paintPanel(); } }
    }
    // The page's words are the app's language (mack-words.js). When what the browser says differs from what this load was drawn with, the
    // page is loaded once more; a second time in a row is never done (storage that does not keep what is written cannot loop it).
    function followLanguage(words) {
        var w = window.mackWords; if (!w || !words) return false;
        var again = w.follow(words), last = 0;
        try { last = Number(sessionStorage.getItem("mdxReworded")) || 0; if (again) sessionStorage.setItem("mdxReworded", String(Date.now())); } catch (e) { again = false; }
        if (!again || Date.now() - last < 5000) return false;
        location.reload(); return true;
    }
    var pick = $("languageSelector");
    if (pick) pick.addEventListener("change", function () { if (window.mackWords) window.mackWords.picked(); }, true);   // chosen by hand: it stays
    if (window.mackdexOn) window.mackdexOn(function (m) {
        if (m.type === "my") { if (!followLanguage(m.i18n)) apply(m); }
        else if (m.type === "newtab") send("my"); // Classic-state change (palette, mode, privacy): ask for the full state
        else if (m.type === "back" && window.TodoDue && TodoDue.back()) send("panel:" + P.open);   // the deadline picker closes first; the panel under it keeps Back
        else if (m.type === "back") closePanel();  // Android Back while a panel is open
        else if (m.type === "openTodo") { if (window.mdxTodo && window.mdxTodo.available) { if (P.open !== "todo") openPanel("todo", null); send("todo:opened"); } }   // a tapped reminder
        else if (m.type === "dl") applyDl(m.downloads);   // live downloads, while the Turbo panel is open or when a download starts or ends
    });
    window.mdxState = apply;   // the page's one state entry point (the browser's `my` message lands here; also used by the render harness)
    buildCorners(); bookmarksSidebar(); layout();
    send("panel:none"); send("dl:watch:off"); send("my");
    document.addEventListener("visibilitychange", function () { if (!document.hidden) send("my"); });
    window.addEventListener("focus", function () { send("my"); });
    setInterval(function () { if (!document.hidden) send("my"); }, 5000);
    // The page's mic is the browser's voice search, as in the address bar: it searches as soon as you stop speaking. Caught before
    // the upstream page's own listener, which fills the box with WebView's speech API and waits for a second tap.
    document.addEventListener("click", function (e) {
        if (!(e.target && e.target.closest && e.target.closest("#micIcon"))) return;
        e.stopPropagation(); e.preventDefault(); send("voice");
    }, true);
    // names for the upstream icon-only buttons this page still shows
    [["micIcon", _t("Search by voice")], ["aiToolsEditButton", _t("AI tools settings")], ["bookmarkMenuButton", _t("Bookmark options")], ["backupBtn", _t("Back up settings")], ["restoreBtn", _t("Restore settings")]].forEach(function (p) { var e = $(p[0]); if (e && !e.getAttribute("aria-label")) e.setAttribute("aria-label", p[1]); });

    // ------------------------------------------------------------------ Soft keyboard: the browser tells us (window.mdxIme); visualViewport and focus are the fallback
    (function () {
        var kb = false, native = false, base = Math.max(window.innerHeight, (window.visualViewport && window.visualViewport.height) || 0), lastW = window.innerWidth;
        function set(v) {
            v = !!v; if (v === kb) return; kb = v;
            root.classList.toggle("mdx-kb", v); if (document.body) document.body.classList.toggle("mdx-kb", v);
            layout();   // the frame kept while the keyboard was up (portrait or landscape) is decided again when it goes: a turned phone gets its own frame at once
            if (v) { var a = document.activeElement; if (a && a.scrollIntoView) setTimeout(function () { try { a.scrollIntoView({ block: "center", behavior: "smooth" }); } catch (e) {} }, 120); }
        }
        function editable(e) { return !!e && (e.tagName === "INPUT" || e.tagName === "TEXTAREA" || e.isContentEditable); }
        function guess() {
            if (native) return;
            var vh = (window.visualViewport && window.visualViewport.height) || window.innerHeight;
            if (window.innerWidth !== lastW) { lastW = window.innerWidth; base = Math.max(window.innerHeight, vh); }
            if (!kb) base = Math.max(base, window.innerHeight, vh);
            set(vh < base * 0.78 || (editable(document.activeElement) && vh < base * 0.9));
        }
        window.mdxIme = function (v) { native = true; set(v); };
        window.addEventListener("resize", guess);
        if (window.visualViewport) window.visualViewport.addEventListener("resize", guess);
        document.addEventListener("focusin", function () { setTimeout(guess, 250); });
        document.addEventListener("focusout", function () { setTimeout(guess, 250); });
    })();

    // ------------------------------------------------------------------ Meet: keep its true colours in Dark. The page-wide invert filter clips saturated yellow whatever counter-filter is used,
    // so while that filter draws Dark the icon is also drawn by a top-layer popover (top-layer content is not part of the filtered root) exactly over the tile.
    (function () {
        if (!HTMLElement.prototype.showPopover) return;
        var ov = null, oi = null, raf = 0, shownFor = null;
        function dark() { return (getComputedStyle(root).filter || "").indexOf("invert") >= 0; }
        // anything that covers the tile hides the top-layer copy (it would paint over it); an open panel always does (its scrim covers the page)
        function covered(r) {
            if (P.open || document.body.classList.contains("mdx-panel-open")) return true;
            var els = [$("resultBox"), $("aiToolsSettingsModal"), $("editBookmarkModal")].concat([].slice.call(document.querySelectorAll("#searchbar .dropdown-content.show")));
            return els.some(function (e) {
                if (!e) return false; var cs = getComputedStyle(e); if (cs.display === "none" || cs.visibility === "hidden" || +cs.opacity === 0) return false;
                var q = e.getBoundingClientRect(); if (q.width < 2 || q.height < 2) return false;
                return !(q.right <= r.left || q.left >= r.right || q.bottom <= r.top || q.top >= r.bottom);
            });
        }
        function ensure() {
            if (ov) return;
            ov = document.createElement("div"); ov.setAttribute("popover", "manual"); ov.className = "mdx-top-ico"; ov.setAttribute("aria-hidden", "true");
            oi = document.createElement("img"); oi.alt = ""; ov.appendChild(oi); document.body.appendChild(ov);
        }
        function release() {
            if (shownFor) { shownFor.style.visibility = ""; shownFor = null; }
            if (ov) { try { ov.hidePopover(); } catch (e) {} }
        }
        // The copy follows the tile only while something moves: a loop that never stopped checked the page on every frame, 120 times a second on a tablet.
        var drawn = "", still = 0, SETTLE = 20;
        function box() {
            var tile = document.querySelector('.mdx-tile[aria-label="Google Meet"] .mdx-ico img'), strip = document.querySelector(".mdx-tiles");
            if (!tile || !strip || !dark() || document.hidden || covered(tile.getBoundingClientRect())) return null;
            var r = tile.getBoundingClientRect(), c = strip.getBoundingClientRect(), vb = cv ? cv.getBoundingClientRect() : c;
            var l = Math.max(r.left, c.left), t = Math.max(r.top, c.top, vb.top), rr = Math.min(r.right, c.right), bb = Math.min(r.bottom, c.bottom, vb.bottom);
            if (rr - l < 2 || bb - t < 2 || r.width < 2) return null;
            return { tile: tile, css: "left:" + r.left + "px;top:" + r.top + "px;width:" + r.width + "px;height:" + r.height + "px;clip-path:inset(" + (t - r.top) + "px " + (r.right - rr) + "px " + (r.bottom - bb) + "px " + (l - r.left) + "px)" };
        }
        function draw(at) {
            if (!at) { release(); return; }
            ensure();
            if (oi.getAttribute("src") !== at.tile.getAttribute("src")) oi.setAttribute("src", at.tile.getAttribute("src"));
            ov.style.cssText = at.css;
            if (!ov.matches(":popover-open")) { try { ov.showPopover(); } catch (e) {} }
            if (shownFor !== at.tile) { if (shownFor) shownFor.style.visibility = ""; shownFor = at.tile; }
            at.tile.style.visibility = "hidden";
        }
        function tick() {
            raf = 0;
            var at = box(), css = at ? at.css : "";
            if (css !== drawn || (at && at.tile !== shownFor)) { drawn = css; still = 0; draw(at); } else still++;
            if (still < SETTLE && !document.hidden && dark()) raf = requestAnimationFrame(tick);
        }
        function kick() { if (!raf) raf = requestAnimationFrame(tick); }
        function wake() { still = 0; kick(); }
        ["scroll", "pointerdown", "pointerup", "click", "keydown", "focusin"].forEach(function (type) {
            document.addEventListener(type, wake, { capture: true, passive: true });
        });
        // Only an animation of the tile, or of something holding it, moves it: the clock's hands animate every second.
        function moving(e) {
            var strip = document.querySelector(".mdx-tiles"), n = e.target;
            if (strip && n && n.nodeType === 1 && (strip.contains(n) || n.contains(strip))) wake();
        }
        ["transitionstart", "transitionend", "animationstart", "animationend"].forEach(function (type) {
            document.addEventListener(type, moving, { capture: true, passive: true });
        });
        new MutationObserver(wake).observe(document.body, { attributes: true, attributeFilter: ["class"] });
        // The timer is for a change that no event reports; it costs one check when nothing moved.
        setInterval(kick, 800); document.addEventListener("visibilitychange", wake); window.addEventListener("resize", wake); kick();
    })();
})();
