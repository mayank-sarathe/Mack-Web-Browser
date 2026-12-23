/*
 * MackDex Browser layer for the bundled Material You New Tab (GPL-3.0, see NOTICE). Loaded after every extension script.
 * Everything shown here comes from the browser through the `my` message: Privacy Stats, Meetings, search engines, shortcuts, theme.
 */
(function () {
    "use strict";
    var send = window.mackdexSend || function () {};
    var $ = function (id) { return document.getElementById(id); };
    function h(tag, cls, html) { var e = document.createElement(tag); if (cls) e.className = cls; if (html != null) e.innerHTML = html; return e; }
    function esc(s) { return String(s == null ? "" : s).replace(/[&<>"]/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]; }); }
    function ls(k) { try { return localStorage.getItem(k); } catch (e) { return null; } }
    function lset(k, v) { try { localStorage.setItem(k, v); } catch (e) { /* blocked */ } }
    var state = null;

    // ------------------------------------------------------------------ Privacy Stats card + Shields blob
    var statsSlot = $("mackdexStatsSlot"), stats = {};
    function blobPath(cx, cy, r, amp, lobes) {
        var p = "", n = 120;
        for (var i = 0; i <= n; i++) {
            var t = (i / n) * Math.PI * 2, rr = r + amp * Math.cos(lobes * t);
            p += (i ? "L" : "M") + (cx + rr * Math.cos(t)).toFixed(2) + " " + (cy + rr * Math.sin(t)).toFixed(2);
        }
        return p + "Z";
    }
    var ICON_DATA = '<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path d="M12 4v10m0 0-4-4m4 4 4-4M5 19h14" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
    var ICON_TIME = '<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><circle cx="12" cy="12" r="8.5" fill="none" stroke="currentColor" stroke-width="2.2"/><path d="M12 7.5V12l3 2" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round"/></svg>';
    function buildStats() {
        if (!statsSlot || stats.card) return;
        var card = h("section", "mdx-pill mdx-stats", "");
        card.setAttribute("aria-label", "Shields");
        card.innerHTML =
            '<div class="mdx-full">' +
            '<div class="mdx-row"><span class="mdx-eyebrow">Shields</span><span class="mdx-state" data-k="state"><i class="mdx-dot"></i><span data-k="stateText">Protected</span></span>' +
            '<button type="button" class="mdx-eye" aria-label="Hide or show privacy stats"><svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true"><path class="mdx-eye-open" d="M12 5C7 5 2.7 8.1 1 12c1.7 3.9 6 7 11 7s9.3-3.1 11-7c-1.7-3.9-6-7-11-7Zm0 11a4 4 0 1 1 0-8 4 4 0 0 1 0 8Zm0-6.4a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8Z"/>' +
            '<path class="mdx-eye-shut" d="M2.3 3.7 3.7 2.3l18 18-1.4 1.4-3-3A11.7 11.7 0 0 1 12 19C7 19 2.7 15.9 1 12c.9-2 2.4-3.7 4.3-5L2.3 3.7ZM12 5c5 0 9.3 3.1 11 7-.7 1.6-1.8 3-3.1 4.2l-2.9-2.9A5 5 0 0 0 9.7 7.1L8 5.4C9.2 5.1 10.6 5 12 5Z"/></svg></button></div>' +
            '<div class="mdx-figures"><div class="mdx-fig"><span class="mdx-fico">' + ICON_DATA + '</span><span class="mdx-ftxt"><b data-k="data">0 KB</b><span>Data saved</span></span></div>' +
            '<i class="mdx-vsep" aria-hidden="true"></i>' +
            '<div class="mdx-fig"><span class="mdx-fico">' + ICON_TIME + '</span><span class="mdx-ftxt"><b data-k="time">0 s</b><span>Time saved</span></span></div></div></div>' +
            '<button type="button" class="mdx-hiddenchip" aria-label="Show privacy stats">Stats hidden \u00b7 <u>Show</u></button>';
        var blob = h("button", "mdx-blob", "");
        blob.type = "button"; blob.setAttribute("aria-label", "Shields status and settings"); blob.setAttribute("aria-haspopup", "dialog");
        blob.innerHTML = '<svg viewBox="0 0 200 200" aria-hidden="true"><path class="mdx-blob-shape" d="' + blobPath(100, 100, 84, 8, 10) + '"/></svg>' +
            '<span class="mdx-seal"><svg class="mdx-seal-ico" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2.5 4.5 5.6v5.7c0 4.6 3.1 8.2 7.5 10.2 4.4-2 7.5-5.6 7.5-10.2V5.6L12 2.5Zm-1.3 13.4-3.2-3.2 1.4-1.4 1.8 1.8 4.4-4.4 1.4 1.4-5.8 5.8Z"/></svg>' +
            '<b data-k="blobCount">0</b><em>blocked</em></span>';
        statsSlot.appendChild(card); statsSlot.appendChild(blob);
        stats.card = card; stats.blob = blob;
        var toggle = function () { send("privacy:" + (state && state.privacy && state.privacy.visible === false ? "show" : "hide")); };
        card.querySelector(".mdx-eye").onclick = toggle;
        card.querySelector(".mdx-hiddenchip").onclick = toggle;
        blob.onclick = function (ev) { ev.stopPropagation(); toggleSealPopover(); };
    }
    // Quick Shields status next to the seal (no navigation): state, the live count, savings and a link to the full settings.
    function closeSealPopover() { var o = document.querySelector(".mdx-pop"); if (o) o.remove(); if (stats.blob) stats.blob.setAttribute("aria-expanded", "false"); }
    function toggleSealPopover() {
        if (document.querySelector(".mdx-pop")) { closeSealPopover(); return; }
        var p = (state && state.privacy) || {}, on = p.protected !== false, shown = p.visible !== false;
        var pop = h("div", "mdx-pop mdx-pill", "");
        pop.setAttribute("role", "dialog"); pop.setAttribute("aria-label", "Shields");
        pop.innerHTML = '<div class="mdx-pop-title"><i class="mdx-dot ' + (on ? "on" : "off") + '"></i><b>Shields ' + (on ? "protecting" : "paused") + '</b></div>' +
            '<div class="mdx-pop-line">' + (shown ? esc(fmt(p.blocked || 0)) : "\u2022\u2022\u2022") + ' trackers &amp; ads blocked</div>' +
            '<div class="mdx-pop-line mdx-pop-sub">' + (shown ? esc((p.data || "0 KB") + " \u00b7 " + (p.time || "0 s") + " saved") : "Stats are hidden") + '</div>' +
            '<button type="button" class="mdx-pop-btn">Shields settings</button>';
        pop.querySelector("button").onclick = function () { closeSealPopover(); send("open:mackdex://settings#privacy"); };
        stats.blob.parentNode.appendChild(pop); stats.blob.setAttribute("aria-expanded", "true");
    }
    document.addEventListener("click", function (ev) { var o = document.querySelector(".mdx-pop"); if (o && !o.contains(ev.target)) closeSealPopover(); });
    document.addEventListener("keydown", function (ev) { if (ev.key === "Escape") closeSealPopover(); });
    function setText(root, key, text) { var e = root.querySelector('[data-k="' + key + '"]'); if (e) e.textContent = text; }
    function fmt(n) { try { return Number(n).toLocaleString(document.documentElement.lang || "en"); } catch (e) { return String(n); } }
    function renderStats(p) {
        buildStats(); if (!stats.card) return;
        p = p || {};
        var shown = p.visible !== false, on = p.protected !== false;
        stats.card.classList.toggle("mdx-masked", !shown);
        setText(stats.card, "data", shown ? (p.data || "0 KB") : "\u2022\u2022\u2022");
        setText(stats.card, "time", shown ? (p.time || "0 s") : "\u2022\u2022\u2022");
        setText(stats.blob, "blobCount", shown ? fmt(p.blocked || 0) : "\u2022\u2022\u2022");
        setText(stats.card, "stateText", on ? "Protected" : "Paused");
        stats.card.querySelector('[data-k="state"]').classList.toggle("mdx-paused", !on);
        stats.card.querySelector(".mdx-eye").setAttribute("aria-pressed", String(!shown));
        stats.blob.classList.toggle("mdx-paused", !on);
        document.body.classList.toggle("mdx-no-stats", ls("mdxStatsHidden") === "1");
    }

    // ------------------------------------------------------------------ Meetings card
    var meetSlot = $("mackdexMeetingsSlot"), meet = {};
    // One-line labels on a single baseline; the official names stay in title / aria-label.
    var SHORT = { meet: "Meet", zoho: "Zoho", jitsi: "Jitsi" };
    function shortLabel(m) { return SHORT[m.id] || m.name; }
    function buildMeetings(list) {
        if (!meetSlot) return;
        meetSlot.innerHTML = "";
        var card = h("section", "mdx-meet", "");
        card.setAttribute("aria-label", "Meetings");
        card.innerHTML =
            '<div class="mdx-joinrow"><form class="mdx-join" novalidate><input type="text" inputmode="url" autocomplete="off" spellcheck="false" placeholder="Join a meeting link\u2026" aria-label="Join with a link"><button type="submit" aria-label="Join">Join</button></form>' +
            '<span class="mdx-chip" role="status"><i class="mdx-dot"></i><span class="mdx-status-text">Local</span></span></div>' +
            '<div class="mdx-hint" role="status" aria-live="polite"></div><div class="mdx-strip"><div class="mdx-tiles"></div></div>';
        var tiles = card.querySelector(".mdx-tiles");
        (list || []).forEach(function (m) {
            var a = h("a", "mdx-tile", '<span class="mdx-ico">' + (m.img ? '<img alt="" src="' + esc(m.img) + '">' : '<i>' + esc(m.name.charAt(0)) + '</i>') + '</span><span class="mdx-lab">' + esc(shortLabel(m)) + '</span>');
            a.href = m.url; a.title = m.name + " \u2013 " + m.sub; a.setAttribute("aria-label", m.name);
            tiles.appendChild(a);
        });
        wireStrip(card.querySelector(".mdx-strip"), tiles);
        var form = card.querySelector("form"), input = form.querySelector("input"), hint = card.querySelector(".mdx-hint");
        input.addEventListener("input", function () { hint.textContent = ""; input.classList.remove("mdx-bad"); });
        form.addEventListener("submit", function (ev) {
            ev.preventDefault();
            var r = joinLink(input.value);
            if (r.url) { hint.textContent = ""; send("open:" + r.url); }
            else { hint.textContent = r.hint; input.classList.add("mdx-bad"); }
        });
        meetSlot.appendChild(card); meet.card = card;
    }
    // The icon strip scrolls inside a bounded box (Join stays pinned above it): wheel -> horizontal, touch/drag native, edge fade only while more items exist.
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
        setTimeout(update, 0); setTimeout(update, 400);
    }
    // Test hook: localStorage.mdxMockMeetings = "12" pads the list with that many tiles (remove the key to restore the real services).
    function withMock(list) {
        var n = parseInt(ls("mdxMockMeetings"), 10); list = (list || []).slice();
        for (var i = list.length; n > 0 && i < n; i++) list.push({ id: "mock" + i, name: "Mock " + (i + 1), sub: "test", url: "https://example.com/" + i });
        return list;
    }
    // Adaptive Icons (Customize > Shortcuts) also tints the meeting circles, matching the Shortcuts dock.
    function syncAdaptive() { var c = $("shortcutsContainer"); document.body.classList.toggle("mdx-adaptive", !!(c && c.classList.contains("adaptive-icons"))); }
    (function () { var c = $("shortcutsContainer"); if (c && window.MutationObserver) new MutationObserver(syncAdaptive).observe(c, { attributes: true, attributeFilter: ["class"] }); setTimeout(syncAdaptive, 300); })();
    // Mirrors MeetingServices.parseJoinLink in the app (same rules, unit-tested there).
    function joinLink(text) {
        var t = String(text || "").trim();
        if (!t) return { hint: "Paste a meeting link first" };
        if (/\s/.test(t)) return { hint: "A link has no spaces" };
        var bad = { hint: "Paste an https:// meeting link" };
        var m = /^([a-zA-Z][a-zA-Z0-9+.-]*):/.exec(t), scheme = m ? m[1].toLowerCase() : null, full;
        if (scheme === "http" || scheme === "https") full = t;
        else if (scheme) { if (scheme.indexOf(".") > 0 && /^\d/.test(t.charAt(scheme.length + 1))) full = "https://" + t; else return bad; }
        else full = "https://" + t;
        var hm = /^https?:\/\/([^\/?#]+)/i.exec(full); if (!hm) return bad;
        var host = hm[1].split("@").pop().split(":")[0].toLowerCase();
        return (host.indexOf(".") > 0 && host.charAt(host.length - 1) !== "." && /^[\p{L}\p{N}.-]+$/u.test(host)) ? { url: full } : bad;
    }
    function renderMeetings(s) {
        var ml = withMock(s.meetings); var sig = JSON.stringify(ml.map(function (m) { return m.id + (m.img ? 1 : 0); }));
        if (meet.sig !== sig || !meet.card) { meet.sig = sig; buildMeetings(ml); }
        var ready = s.helper === "ready";
        meet.card.classList.toggle("mdx-ready", ready);
        meet.card.querySelector(".mdx-status-text").textContent = ready ? "MDX IPC" : "Local";
        meet.card.querySelector(".mdx-chip").title = ready ? "MackDex Work Mode IPC is ready" : "Standalone mode: meetings open in this browser only";
        document.body.classList.toggle("mdx-no-meet", s.privacy && s.privacy.meetings === false);
    }

    // ------------------------------------------------------------------ Search engines from the browser's own list
    var eng = { done: false };
    function engineIcon(e) { return e.img ? '<img alt="" src="' + esc(e.img) + '">' : '<i style="background:' + esc(e.color || "#6b7280") + '">' + esc(e.name.charAt(0)) + "</i>"; }
    function renderEngines(list, current) {
        var old = document.querySelector("#searchbar .dropdown.search-dropdown"); if (!old || !list || !list.length) return;
        var cur = list.filter(function (e) { return e.id === current; })[0] || list[0];
        if (!eng.done) { var c = old.cloneNode(true); old.parentNode.replaceChild(c, old); old = c; eng.done = true; eng.node = c; }
        else old = eng.node;
        var btn = old.querySelector(".dropdown-btn"), box = old.querySelector(".dropdown-content");
        btn.innerHTML = '<div class="dropdown-item mdx-eng" data-default>' + engineIcon(cur) + '<span class="engine-name">' + esc(cur.name) + "</span></div>";
        btn.setAttribute("aria-label", "Search engine: " + cur.name);
        box.innerHTML = "";
        list.forEach(function (e) {
            var it = h("div", "dropdown-item mdx-eng" + (e.id === cur.id ? " selected" : ""), engineIcon(e) + '<span class="engine-name">' + esc(e.name) + "</span>");
            it.setAttribute("role", "option");
            it.onclick = function (ev) { ev.stopPropagation(); box.classList.remove("show"); send("engine:set:" + e.id); };
            box.appendChild(it);
        });
        if (!eng.bound) {
            eng.bound = true;
            btn.addEventListener("click", function (ev) { ev.stopPropagation(); box.classList.toggle("show"); });
            document.addEventListener("click", function () { box.classList.remove("show"); });
        }
        // the button was re-created above only once; keep the handler on the live node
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
        var list = readShortcuts(); if (!list) return;
        sc.rendered = hashOf(list);
        send("sc:" + JSON.stringify({ op: "set", list: list.map(function (p) { return { name: p[0], url: p[1] }; }) }));
    }
    try {
        var origSet = Storage.prototype.setItem, origDel = Storage.prototype.removeItem;
        var watch = function (k) { if (!sc.muted && /^shortcut(Name|URL|Amount)/.test(String(k))) { clearTimeout(sc.timer); sc.timer = setTimeout(pushShortcuts, 500); } };
        Storage.prototype.setItem = function (k, v) { origSet.call(this, k, v); if (this === window.localStorage) watch(k); };
        Storage.prototype.removeItem = function (k) { origDel.call(this, k); if (this === window.localStorage) watch(k); };
    } catch (e) { /* storage hooks unavailable: the page still works, just without syncing */ }
    function syncShortcuts(list) {
        if (!list) return;
        var native = list.map(function (s) { return [s.n, s.u]; });
        if (hashOf(native) === sc.rendered) return;
        if (document.querySelector(".shortcuts-edit-open, #shortcutEditPanel.show")) return; // never reload under an open editor
        writeShortcuts(native); sc.rendered = hashOf(native);
        location.reload();
    }

    // ------------------------------------------------------------------ Theme: browser Light/Dark/System and its colour palette
    function syncTheme(t) {
        if (!t) return;
        if (t.mode && t.mode !== ls("mdxModeSeen")) {
            lset("mdxModeSeen", t.mode);
            var b = document.querySelector('#themeSegment .themeSegBtn[data-theme="' + t.mode + '"]'); if (b) b.click();
        }
        var pal = t.palette || "default";
        if (pal !== ls("mdxPaletteSeen")) {
            var first = ls("mdxPaletteSeen") === null;
            lset("mdxPaletteSeen", pal);
            try {
                if (t.accent) applyCustomTheme(t.accent);
                else if (!first && typeof applySelectedTheme === "function") applySelectedTheme("blue");
            } catch (e) { console.error(e); }
        }
    }
    document.addEventListener("click", function (ev) {
        var b = ev.target.closest && ev.target.closest("#themeSegment .themeSegBtn");
        if (b && ev.isTrusted) { lset("mdxModeSeen", b.dataset.theme); send("mode:" + ({ light: "LIGHT", dark: "DARK" }[b.dataset.theme] || "SYSTEM")); }
    }, true);

    // ------------------------------------------------------------------ Customize: show or hide the two cards
    function buildCustomize() {
        var host = document.querySelector(".toggleTextsCont"); if (!host || $("mdxSection")) return;
        var sec = h("div", "section expanded", "");
        sec.id = "mdxSection";
        sec.innerHTML = '<div class="sectionOuter"><div class="sectionHeader" role="button"><span class="sectionTitle">MackDex</span><span class="sectionChevron"></span></div><div class="sectionInner">' +
            row("mdxStatsToggle", "Privacy Stats", "Show the card and Shields blob") + row("mdxEyeToggle", "Show numbers", "Off hides the counts behind dots") + row("mdxMeetToggle", "Meetings", "Show Join with a link and meeting services") + "</div></div>";
        host.insertBefore(sec, host.firstChild);
        sec.querySelector(".sectionHeader").onclick = function () { sec.classList.toggle("expanded"); };
        $("mdxStatsToggle").onchange = function () { lset("mdxStatsHidden", this.checked ? "0" : "1"); document.body.classList.toggle("mdx-no-stats", !this.checked); };
        $("mdxEyeToggle").onchange = function () { send("privacy:" + (this.checked ? "show" : "hide")); };
        $("mdxMeetToggle").onchange = function () { send("meetings:" + (this.checked ? "show" : "hide")); };
        function row(id, title, info) {
            return '<div class="ttcont"><div class="texts"><div class="bigText">' + title + '</div><div class="infoText">' + info + '</div></div><label class="switch"><input id="' + id + '" type="checkbox"><span class="toggle"></span></label></div>';
        }
    }

    // ------------------------------------------------------------------ apply a state
    function apply(s) {
        state = s;
        if (s.privacy) renderStats(s.privacy);
        renderMeetings(s);
        buildCustomize();
        var a = $("mdxStatsToggle"), b = $("mdxMeetToggle"), c = $("mdxEyeToggle");
        if (a) a.checked = ls("mdxStatsHidden") !== "1";
        if (b) b.checked = !(s.privacy && s.privacy.meetings === false);
        if (c) c.checked = !(s.privacy && s.privacy.visible === false);
        renderEngines(s.engines, s.engine);
        syncShortcuts(s.shortcuts); syncTheme(s.theme);
    }
    if (window.mackdexOn) window.mackdexOn(function (m) {
        if (m.type === "my") apply(m);
        else if (m.type === "newtab") send("my"); // Classic-state change (palette, mode, privacy): ask for the full state
    });
    buildStats(); buildCustomize();
    send("my");
    document.addEventListener("visibilitychange", function () { if (!document.hidden) send("my"); });
    window.addEventListener("focus", function () { send("my"); });
    setInterval(function () { if (!document.hidden) send("my"); }, 5000);
    if (!(window.SpeechRecognition || window.webkitSpeechRecognition)) document.documentElement.classList.add("mdx-no-voice");

    // ------------------------------------------------------------------ Shortcuts dock: never vanish silently when the profile list is empty
    (function () {
        var box = $("shortcutsContainer"); if (!box) return;
        function fix() {
            var real = box.querySelector(".shortcuts:not(.mdx-add-sc)"), add = box.querySelector(".mdx-add-sc");
            var on = ls("shortcutsCheckboxState") !== "unchecked";
            if (real || !on) { if (add) add.remove(); return; }
            if (add) return;
            var d = h("div", "shortcuts mdx-add-sc", '<a href="#" role="button" aria-label="Add a shortcut" title="Add a shortcut"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M11 5h2v6h6v2h-6v6h-2v-6H5v-2h6V5Z"/></svg></a>');
            d.querySelector("a").onclick = function (ev) { ev.preventDefault(); var m = $("menuButton"); if (m) m.click(); setTimeout(function () { var e = $("shortcutEditButton"); if (e) e.click(); }, 350); };
            box.appendChild(d);
        }
        if (window.MutationObserver) new MutationObserver(fix).observe(box, { childList: true });
        setTimeout(fix, 400); setTimeout(fix, 1500);
    })();
})();
