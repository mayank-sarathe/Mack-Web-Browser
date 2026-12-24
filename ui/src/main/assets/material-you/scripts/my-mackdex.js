/*
 * Mack Web Browser layer for the bundled Material You New Tab (GPL-3.0, see NOTICE). Loaded after every extension script.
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
            '<span class="mdx-state" data-k="state" role="status" title="Shields protection status" aria-label="Shields protection status"><i class="mdx-dot"></i><span data-k="stateText">Protected today</span></span>' +
            '<div class="mdx-figures"><div class="mdx-fig" title="Estimated data saved today"><span class="mdx-fico">' + ICON_DATA + '</span><b data-k="data">0 KB</b><span class="mdx-funit">data</span></div>' +
            '<i class="mdx-vsep" aria-hidden="true"></i>' +
            '<div class="mdx-fig" title="Estimated time saved today"><span class="mdx-fico">' + ICON_TIME + '</span><b data-k="time">0 s</b><span class="mdx-funit">time</span></div></div>' +
            '<button type="button" class="mdx-eye" aria-label="Hide or show privacy stats"><svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true"><path class="mdx-eye-open" d="M12 5C7 5 2.7 8.1 1 12c1.7 3.9 6 7 11 7s9.3-3.1 11-7c-1.7-3.9-6-7-11-7Zm0 11a4 4 0 1 1 0-8 4 4 0 0 1 0 8Zm0-6.4a2.4 2.4 0 1 0 0 4.8 2.4 2.4 0 0 0 0-4.8Z"/>' +
            '<path class="mdx-eye-shut" d="M2.3 3.7 3.7 2.3l18 18-1.4 1.4-3-3A11.7 11.7 0 0 1 12 19C7 19 2.7 15.9 1 12c.9-2 2.4-3.7 4.3-5L2.3 3.7ZM12 5c5 0 9.3 3.1 11 7-.7 1.6-1.8 3-3.1 4.2l-2.9-2.9A5 5 0 0 0 9.7 7.1L8 5.4C9.2 5.1 10.6 5 12 5Z"/></svg></button></div>' +
            '<button type="button" class="mdx-hiddenchip" aria-label="Show privacy stats">Stats hidden \u00b7 <u>Show</u></button>';
        var blob = h("button", "mdx-blob", "");
        blob.type = "button"; blob.setAttribute("aria-label", "Shields status and settings"); blob.setAttribute("aria-haspopup", "dialog");
        blob.innerHTML = '<svg viewBox="0 0 200 200" aria-hidden="true"><path class="mdx-blob-shape" d="' + blobPath(100, 100, 84, 8, 10) + '"/></svg>' +
            '<span class="mdx-seal"><svg class="mdx-seal-ico" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 2.5 4.5 5.6v5.7c0 4.6 3.1 8.2 7.5 10.2 4.4-2 7.5-5.6 7.5-10.2V5.6L12 2.5Zm-1.3 13.4-3.2-3.2 1.4-1.4 1.8 1.8 4.4-4.4 1.4 1.4-5.8 5.8Z"/></svg>' +
            '<b data-k="blobCount">0</b><em>blocked today</em></span>';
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
            '<div class="mdx-pop-line"><b>Today</b> \u00b7 ' + (shown ? esc(fmt(p.today || 0)) : "\u2022\u2022\u2022") + ' trackers &amp; ads blocked</div>' +
            '<div class="mdx-pop-line"><b>All-time</b> \u00b7 ' + (shown ? esc(fmt(p.all || 0)) : "\u2022\u2022\u2022") + ' blocked</div>' +
            '<div class="mdx-pop-line mdx-pop-sub">' + (shown ? esc("Saved today " + (p.dataToday || "0 KB") + " \u00b7 " + (p.timeToday || "0 s")) : "Stats are hidden") + '</div>' +
            '<div class="mdx-pop-line mdx-pop-sub">' + (shown ? esc("Saved all-time " + (p.dataAll || "0 KB") + " \u00b7 " + (p.timeAll || "0 s")) : "") + '</div>' +
            '<button type="button" class="mdx-pop-btn" data-go="history">Shields history</button>' +
            '<button type="button" class="mdx-pop-btn" data-go="settings">Shields settings</button>';
        // The WebView refuses mack:// addresses, so the page asks the browser for its own screens by name (page:shields, page:settings:privacy).
        pop.querySelector('[data-go="history"]').onclick = function () { closeSealPopover(); send("page:shields"); };
        pop.querySelector('[data-go="settings"]').onclick = function () { closeSealPopover(); send("page:settings:privacy"); };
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
        setText(stats.card, "data", shown ? (p.dataToday || "0 KB") : "\u2022\u2022\u2022");
        setText(stats.card, "time", shown ? (p.timeToday || "0 s") : "\u2022\u2022\u2022");
        setText(stats.blob, "blobCount", shown ? fmt(p.today || 0) : "\u2022\u2022\u2022");
        setText(stats.card, "stateText", on ? "Protected today" : "Paused");
        stats.card.querySelector('[data-k="state"]').classList.toggle("mdx-paused", !on);
        stats.card.querySelector(".mdx-eye").setAttribute("aria-pressed", String(!shown));
        stats.blob.classList.toggle("mdx-paused", !on);
        document.body.classList.toggle("mdx-no-stats", ls("mdxStatsHidden") === "1");
    }

    // ------------------------------------------------------------------ Status chips (GPC, MackDex) above the Shields card + Turbo Downloads card below it
    // State and every action come from the shared Kotlin handler (ChipsController, the same one the Classic page uses): this only draws and sends chip:<key>.
    var chipRow = null, turboCard = null;
    var CHIPS = [["gpc", "gpc"], ["mackdex", "mackdex"]];
    var HSUB = { ready: "Work Mode IPC ready", untrusted: "Not signed like Mack", missing: "Desktop mode for Android" };
    function renderChips(c) {
        if (!c || !statsSlot || !statsSlot.parentNode) return;
        if (!chipRow) {
            chipRow = h("div", "mdx-chiprow", "");
            chipRow.setAttribute("role", "group"); chipRow.setAttribute("aria-label", "Privacy and MackDex status");
            CHIPS.forEach(function (p) {
                var b = h("button", "mdx-chipbtn", '<i class="mdx-dot"></i><span class="mdx-ct1"></span><span class="mdx-ct2"></span>');
                b.type = "button"; b.setAttribute("data-chip", p[0]);
                b.onclick = function () { send("chip:" + p[0]); };
                chipRow.appendChild(b);
            });
            statsSlot.parentNode.insertBefore(chipRow, statsSlot);
        }
        CHIPS.forEach(function (p) {
            var s = c[p[1]]; var b = chipRow.querySelector('[data-chip="' + p[0] + '"]'); if (!s || !b) return;
            b.querySelector(".mdx-ct1").textContent = s.label;
            b.querySelector(".mdx-ct2").textContent = p[0] === "gpc" ? "Main-frame header" : (HSUB[s.state] || "");
            b.setAttribute("data-state", s.state); b.setAttribute("aria-label", s.label);
        });
    }
    // Turbo Downloads: the real Connections setting; the wording comes from Kotlin (TurboDownloads) so it never claims more than that setting measured.
    function renderTurbo(t) {
        if (!t || !t.pill || !statsSlot || !statsSlot.parentNode) return;
        if (!turboCard) {
            turboCard = h("section", "mdx-turbo", '<div class="mdx-lanes" aria-hidden="true"></div><div class="mdx-tt"><b>Turbo Downloads</b><span class="mdx-tsub"></span></div>' +
                '<button type="button" class="mdx-cpill" aria-haspopup="true" aria-label="Connections per download"><span></span><i aria-hidden="true">\u25BE</i></button><div class="mdx-cpop" role="group" aria-label="Connections per download"></div>');
            turboCard.setAttribute("role", "link"); turboCard.tabIndex = 0; turboCard.setAttribute("aria-label", "Turbo Downloads");
            var open = function () { send("page:downloads"); };
            turboCard.addEventListener("click", function (ev) { if (ev.target.closest(".mdx-cpill,.mdx-cpop")) return; open(); });
            turboCard.addEventListener("keydown", function (ev) { if (ev.target === turboCard && (ev.key === "Enter" || ev.key === " ")) { ev.preventDefault(); open(); } });
            turboCard.querySelector(".mdx-cpill").onclick = function (ev) { ev.stopPropagation(); turboCard.querySelector(".mdx-cpop").classList.toggle("on"); };
            document.addEventListener("click", function () { var p = turboCard.querySelector(".mdx-cpop"); if (p) p.classList.remove("on"); });
            statsSlot.parentNode.insertBefore(turboCard, statsSlot.nextSibling);
        }
        turboCard.querySelector(".mdx-cpill span").textContent = t.pill;
        turboCard.querySelector(".mdx-tsub").textContent = t.subtitle;
        var L = turboCard.querySelector(".mdx-lanes"), k = Math.min(t.connections || 1, 8);
        if (L.children.length !== k) { L.innerHTML = ""; for (var i = 0; i < k; i++) { var x = document.createElement("i"); x.style.animationDelay = (-i * 0.23) + "s"; L.appendChild(x); } }
        var pop = turboCard.querySelector(".mdx-cpop"); pop.innerHTML = "";
        (t.choices || []).forEach(function (c) {
            var bt = h("button", c.k === t.threads ? "on" : "", esc(c.label)); bt.type = "button";
            bt.onclick = function (ev) { ev.stopPropagation(); pop.classList.remove("on"); send("dl:threads:" + c.k); };
            pop.appendChild(bt);
        });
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
        var ipc = card.querySelector(".mdx-chip"); ipc.style.cursor = "pointer"; ipc.setAttribute("role", "button"); ipc.tabIndex = 0;
        ipc.onclick = function () { send("chip:mackdex"); };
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
        var native = list.map(function (s) { return [s.n, s.u]; });
        if (hashOf(native) === sc.rendered) return;
        if (document.querySelector(".shortcuts-edit-open, #shortcutEditPanel.show")) return; // never reload under an open editor
        writeShortcuts(native); sc.rendered = hashOf(native);
        location.reload();
    }

    // ------------------------------------------------------------------ Theme: browser Light/Dark/System and its colour palette
    function syncTheme(t) {
        if (!t) return;
        var segEl = $("themeSegment");
        // the browser's resolved Light/Dark is the source of truth: whenever the page disagrees (first load, a Settings change, the system flipping) follow it
        if (t.mode && (t.mode !== ls("mdxModeSeen") || (segEl && segEl.dataset.active !== t.mode))) {
            lset("mdxModeSeen", t.mode);
            var b = document.querySelector('#themeSegment .themeSegBtn[data-theme="' + t.mode + '"]'); if (b) b.click();
        }
        var pal = t.palette || "default";
        // the page's own pure-black "Dark" colour plate is a dark-only look: under a Light browser theme it would leave a black page, so release it
        var forced = false;
        if (t.mode === "light" && document.documentElement.classList.contains("black-theme") && typeof resetDarkTheme === "function") {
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
    }
    document.addEventListener("click", function (ev) {
        var b = ev.target.closest && ev.target.closest("#themeSegment .themeSegBtn");
        if (b && ev.isTrusted) { lset("mdxModeSeen", b.dataset.theme); send("mode:" + ({ light: "LIGHT", dark: "DARK" }[b.dataset.theme] || "SYSTEM")); }
    }, true);

    // ------------------------------------------------------------------ Customize sidebar: cards of uniform rows; the Classic settings mirrored through the same bridge messages
    var mirror = { built: false };
    function seg(key, opts) {
        return '<div class="mdx-seg' + (opts.length > 3 ? " mdx-wrap" : "") + '" role="radiogroup" data-key="' + key + '">' + opts.map(function (o) {
            return '<button type="button" role="radio" aria-checked="false" data-v="' + esc(o[0]) + '">' + esc(o[1]) + '</button>';
        }).join("") + '</div>';
    }
    function srow(key, title, sub, opts) {
        return '<div class="mdx-row"><div class="mdx-rl"><b>' + title + '</b>' + (sub ? '<span>' + sub + '</span>' : "") + '</div>' + seg(key, opts) + '</div>';
    }
    function trow(id, title, info) {
        return '<div class="mdx-trow"><div class="mdx-rl"><b>' + title + '</b><span>' + info + '</span></div><label class="switch"><input id="' + id + '" type="checkbox" aria-label="' + esc(title) + '"><span class="toggle"></span></label></div>';
    }
    function buildCustomize() {
        var host = document.querySelector(".toggleTextsCont"); if (!host || $("mdxCards")) return;
        var wrap = h("div", "mdx-cards", "");
        wrap.id = "mdxCards";
        wrap.innerHTML =
            '<section class="mdx-card" id="mdxThemeSection" aria-label="Appearance"><h3 class="mdx-ct">Appearance</h3>' +
            srow("mode", "Mack theme", null, [["SYSTEM", "System"], ["LIGHT", "Light"], ["DARK", "Dark"]]) +
            srow("bgKind", "New Tab background", "Classic start page only", [["CLEAN", "Clean"], ["GRADIENT", "Gradients"], ["IMAGE", "Image"]]) + '</section>' +
            '<section class="mdx-card" id="mdxLayoutSection" aria-label="Layout"><h3 class="mdx-ct">Layout</h3>' +
            srow("style", "Layout style", null, [["AUTO", "Auto"], ["MACOS", "macOS"], ["WIN11", "Win 11"], ["WIN10", "Win 10"], ["CHROMEOS", "ChromeOS"]]) +
            srow("abar", "Address bar position", null, [["SPLIT", "Split"], ["BOTTOM", "Bottom"], ["TOP", "Top"]]) +
            srow("bar", "Bookmarks bar", null, [["ALWAYS", "Always"], ["NEW_TAB", "New Tab"], ["HIDE", "Hide"]]) + '</section>' +
            '<section class="mdx-card" id="mdxSection" aria-label="Mack"><h3 class="mdx-ct">Mack</h3>' +
            trow("mdxStatsToggle", "Privacy Stats", "Show the card and Shields blob") + trow("mdxEyeToggle", "Show numbers", "Off hides the counts behind dots") +
            trow("mdxMeetToggle", "Meetings", "Show Join with a link and meeting services") + trow("mdxHeroToggle", "Status chips & Turbo Downloads", "GPC, MackDex and the download card") + '</section>';
        host.insertBefore(wrap, host.firstChild);
        wrap.querySelectorAll(".mdx-seg button").forEach(function (b) {
            b.onclick = function () {
                var k = b.parentNode.getAttribute("data-key"), v = b.getAttribute("data-v");
                if (k === "mode") send("mode:" + v);
                else if (k === "bgKind") send(v === "CLEAN" ? "bg:clean" : v === "IMAGE" ? "bg:image" : "bg:grad:0");
                else send({ style: "style:", abar: "abar:", bar: "bar:" }[k] + v);
                paintSeg(b.parentNode, v);
            };
        });
        wrap.querySelectorAll(".mdx-trow").forEach(function (r) { // the whole row (56 px tall) is the touch target, not only the 34 px switch
            r.addEventListener("click", function (ev) { if (ev.target.closest(".switch")) return; var i = r.querySelector("input"); if (i) i.click(); });
        });
        $("mdxStatsToggle").onchange = function () { lset("mdxStatsHidden", this.checked ? "0" : "1"); document.body.classList.toggle("mdx-no-stats", !this.checked); };
        $("mdxEyeToggle").onchange = function () { send("privacy:" + (this.checked ? "show" : "hide")); };
        $("mdxMeetToggle").onchange = function () { send("meetings:" + (this.checked ? "show" : "hide")); };
        $("mdxHeroToggle").onchange = function () { send("hero:" + (this.checked ? "show" : "hide")); };
        mirror.built = true;
    }
    function paintSeg(g, v) {
        g.querySelectorAll("button").forEach(function (b) { var on = b.getAttribute("data-v") === v; b.classList.toggle("on", on); b.setAttribute("aria-checked", String(on)); });
    }
    function renderMirror(c) {
        if (!c || !mirror.built) return;
        var vals = { mode: c.mode, style: c.style, bar: c.bar, abar: c.abar, bgKind: c.bgKind };
        document.querySelectorAll("#mdxCards .mdx-seg").forEach(function (g) { paintSeg(g, vals[g.getAttribute("data-key")]); });
        var ab = document.querySelector('#mdxCards .mdx-seg[data-key="abar"]'); if (ab) ab.classList.toggle("mdx-dim", c.touch === false);
    }

    // The page darkens by inverting the whole document: mark when that filter is on, so images can cancel it and keep their true colours.
    (function () {
        var root = document.documentElement;
        function mark() { var on = /invert/.test(getComputedStyle(root).filter || ""); if (root.classList.contains("mdx-inv") !== on) root.classList.toggle("mdx-inv", on); }
        setInterval(mark, 400); mark();
    })();

    // ------------------------------------------------------------------ Bookmarks sidebar: count, add / close, folder counts, letter tiles, empty state, footer link
    function bookmarksSidebar() {
        var list = $("bookmarkList"); if (!list || bookmarksSidebar.done) return; bookmarksSidebar.done = true;
        var on = function (id, fn) { var e = $(id); if (e) e.addEventListener("click", fn); };
        on("mdxBmAdd", function () { var a = $("bookmarkMenuAdd"); if (a) a.click(); });
        on("mdxBmEmptyAdd", function () { var a = $("bookmarkMenuAdd"); if (a) a.click(); });
        on("mdxBmClose", function () { var b = $("bookmarkButton"); if (b) b.click(); });
        on("mdxBmManage", function () { send("page:bookmarks"); });
        var queued = false;
        function refresh() {
            queued = false;
            var items = list.querySelectorAll("li[data-url]"), seen = {}, n = 0;
            items.forEach(function (li) { var u = li.getAttribute("data-url"); if (!seen[u]) { seen[u] = 1; n++; } });
            var c = $("mdxBmCount"); if (c) c.textContent = String(n);
            var empty = $("mdxBmEmpty"); if (empty) empty.hidden = n > 0;
            document.getElementById("bookmarkSidebar").classList.toggle("mdx-bm-none", n === 0);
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

    // ------------------------------------------------------------------ Shortcuts are only ever created by Save in this form (taps, scrolls, Cancel and outside taps create nothing)
    function addShortcutDialog() {
        if ($("mdxShortcutDlg")) return;
        var d = h("div", "mdx-dlg", '<form class="mdx-dlgbox" novalidate role="dialog" aria-modal="true" aria-label="Add shortcut"><h3>Add shortcut</h3>' +
            '<input type="text" name="n" placeholder="Name" maxlength="40" autocomplete="off"><input type="text" name="u" inputmode="url" placeholder="Address, for example example.com" autocomplete="off" autocapitalize="off">' +
            '<div class="mdx-dlgerr" role="alert"></div><div class="mdx-dlgbtns"><button type="button" class="mdx-cancel">Cancel</button><button type="submit" class="mdx-save">Save</button></div></form>');
        d.id = "mdxShortcutDlg";
        var f = d.firstChild, close = function () { d.remove(); };
        d.addEventListener("click", function (ev) { if (ev.target === d) close(); });
        f.querySelector(".mdx-cancel").onclick = close;
        f.onsubmit = function (ev) {
            ev.preventDefault();
            var u = f.u.value.trim(), n = f.n.value.trim();
            if (!u || /\s/.test(u) || (u.indexOf(".") < 1 && !/^https?:\/\//i.test(u))) { f.querySelector(".mdx-dlgerr").textContent = "Enter a web address, for example example.com"; return; }
            if (!/^[a-z][a-z0-9+.-]*:/i.test(u)) u = "https://" + u;
            if (!/^https?:/i.test(u)) { f.querySelector(".mdx-dlgerr").textContent = "Only http and https addresses"; return; }
            close();
            if (typeof globalThis.addNewShortcut === "function") globalThis.addNewShortcut(n || u.replace(/^https?:\/\/(www\.)?/i, "").split("/")[0], u);
        };
        document.body.appendChild(d); f.n.focus();
    }
    document.addEventListener("click", function (ev) {
        var b = ev.target.closest && ev.target.closest("#newShortcutButton");
        if (b) { ev.preventDefault(); ev.stopImmediatePropagation(); addShortcutDialog(); }
    }, true);

    // ------------------------------------------------------------------ apply a state
    function apply(s) {
        state = s;
        if (s.privacy) renderStats(s.privacy);
        renderMeetings(s);
        renderChips(s.chips);
        renderTurbo(s.turbo);
        document.body.classList.toggle("mdx-no-hero", s.hero === false);
        buildCustomize();
        var a = $("mdxStatsToggle"), b = $("mdxMeetToggle"), c = $("mdxEyeToggle");
        if (a) a.checked = ls("mdxStatsHidden") !== "1";
        if (b) b.checked = !(s.privacy && s.privacy.meetings === false);
        if (c) c.checked = !(s.privacy && s.privacy.visible === false);
        var hg = $("mdxHeroToggle"); if (hg) hg.checked = s.hero !== false;
        renderEngines(s.engines, s.engine);
        renderMirror(s.classic);
        syncShortcuts(s.shortcuts); syncTheme(s.theme);
    }
    if (window.mackdexOn) window.mackdexOn(function (m) {
        if (m.type === "my") apply(m);
        else if (m.type === "newtab") send("my"); // Classic-state change (palette, mode, privacy): ask for the full state
    });
    buildStats(); buildCustomize(); bookmarksSidebar();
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

    // ------------------------------------------------------------------ Portrait utility bar: To-Do | Bookmarks | Apps | AI | Customize (one panel at a time)
    (function () {
        var mq = window.matchMedia("(max-width: 500px)");
        var P = {
            todo: { label: "To-Do", ico: "M7 4C5.3 4 4 5.3 4 7v6c0 1.7 1.3 3 3 3h6c1.7 0 3-1.3 3-3V7c0-1.7-1.3-3-3-3Zm12 2a1 1 0 1 0 0 2h2a1 1 0 1 0 0-2Zm-3 6a1 1 0 1 0 0 2h5a1 1 0 1 0 0-2ZM4 19a1 1 0 1 0 0 2h17a1 1 0 1 0 0-2Z", btn: "todoListCont", open: function () { var e = $("todoContainer"); return e && e.style.display === "grid"; } },
            bookmarks: { label: "Bookmarks", ico: "M7 2a3 3 0 0 0-3 3v15.1a1.5 1.5 0 0 0 2.2 1.3l5.3-3a1 1 0 0 1 1 0l5.3 3A1.5 1.5 0 0 0 20 20.1V5a3 3 0 0 0-3-3z", btn: "bookmarkButton", open: function () { var e = $("bookmarkSidebar"); return e && e.classList.contains("open"); } },
            apps: { label: "Apps", ico: "M6 6a2 2 0 1 1-4 0 2 2 0 0 1 4 0Zm8 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0Zm8 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0ZM6 14a2 2 0 1 1-4 0 2 2 0 0 1 4 0Zm8 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0Zm8 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0ZM6 22a2 2 0 1 1-4 0 2 2 0 0 1 4 0Zm8 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0Zm8 0a2 2 0 1 1-4 0 2 2 0 0 1 4 0Z", btn: "googleAppsCont", open: function () { var e = $("iconContainer"); return e && e.style.display === "grid"; } },
            ai: { label: "AI", ico: "M12 2l1.9 5.6L19.5 9.5l-5.6 1.9L12 17l-1.9-5.6L4.5 9.5l5.6-1.9L12 2Zm7 12l.9 2.6 2.6.9-2.6.9L19 21l-.9-2.6-2.6-.9 2.6-.9L19 14Z", btn: "aiToolsIcon", open: function () { var e = $("aiToolsCont"); return e && e.dataset.open === "true"; } },
            custom: { label: "Customize", ico: "M3 17v2h6v-2H3Zm0-12v2h10V5H3Zm10 16v-2h8v-2h-8v-2h-2v6h2ZM7 9v2H3v2h4v2h2V9H7Zm14 4v-2H11v2h10Zm-6-4h2V7h4V5h-4V3h-2v6Z", btn: "menuButton", open: function () { var e = $("menuBar"); return e && e.style.display === "block"; } }
        };
        var order = ["todo", "bookmarks", "apps", "ai", "custom"], bar = null;
        function refresh() { document.body.classList.toggle('mdx-panel', ['todo','bookmarks','apps','custom'].some(function (k) { return !!P[k].open(); })); if (!bar) return; order.forEach(function (k) { var b = bar.querySelector('[data-k="' + k + '"]'); if (b) { var on = !!P[k].open(); b.classList.toggle("on", on); b.setAttribute("aria-pressed", String(on)); } }); }
        function closeAll(except) { order.forEach(function (k) { if (k !== except && P[k].open()) { var t = $(P[k].btn); if (t) t.click(); } }); }
        function pick(k) { var t = $(P[k].btn); if (!t) return; if (P[k].open()) t.click(); else { closeAll(k); t.click(); } setTimeout(refresh, 80); setTimeout(refresh, 600); }
        function build() {
            if (bar) return;
            bar = h("nav", "", ""); bar.id = "mdxUtil"; bar.setAttribute("aria-label", "Tools");
            order.forEach(function (k) {
                var b = h("button", "", '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="' + P[k].ico + '"/></svg><span>' + P[k].label + '</span>');
                b.type = "button"; b.dataset.k = k; b.setAttribute("aria-label", P[k].label);
                b.addEventListener("click", function (ev) { ev.stopPropagation(); pick(k); });
                bar.appendChild(b);
            });
            document.body.appendChild(bar);
        }
        // upstream closes To-Do, Apps and Bookmarks on an outside tap; the AI strip needs the same
        document.addEventListener("click", function (ev) {
            if (!mq.matches) return;
            var ai = $("aiToolsCont");
            if (ai && ai.dataset.open === "true" && !ai.contains(ev.target) && !(bar && bar.contains(ev.target))) { var t = $("aiToolsIcon"); if (t) t.click(); }
            setTimeout(refresh, 80);
        });
        build();
    })();

    // ------------------------------------------------------------------ Soft keyboard: the browser tells us (window.mdxIme); visualViewport and focus are the fallback
    (function () {
        var kb = false, native = false, base = Math.max(window.innerHeight, (window.visualViewport && window.visualViewport.height) || 0), lastW = window.innerWidth;
        function set(v) {
            v = !!v; if (v === kb) return; kb = v;
            document.documentElement.classList.toggle("mdx-kb", v); if (document.body) document.body.classList.toggle("mdx-kb", v);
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
    // so in Dark the icon is also drawn by a top-layer popover (top-layer content is not part of the filtered root) exactly over the tile.
    (function () {
        if (!HTMLElement.prototype.showPopover) return;
        var root = document.documentElement, ov = null, oi = null, raf = 0, shownFor = null;
        function dark() { return (getComputedStyle(root).filter || "").indexOf("invert") >= 0; }
        // a panel that actually covers the tile hides the top-layer copy (it would paint over the panel); other open panels leave it alone
        function covered(r) {
            var els = [$("todoContainer"), $("iconContainer"), $("bookmarkSidebar"), $("menuBar"), $("aiToolsCont"), $("resultBox")].concat([].slice.call(document.querySelectorAll("#searchbar .dropdown-content.show")));
            return els.some(function (e) {
                if (!e) return false; var cs = getComputedStyle(e); if (cs.display === "none" || cs.visibility === "hidden" || +cs.opacity === 0) return false;
                var q = e.getBoundingClientRect(); if (q.width < 2 || q.height < 2) return false;
                if (e.id === "bookmarkSidebar" && !e.classList.contains("open")) return false;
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
        function tick() {
            raf = 0;
            var tile = document.querySelector('.mdx-tile[aria-label="Google Meet"] .mdx-ico img'), strip = document.querySelector(".mdx-tiles");
            var bs = $("bookmarkSidebar");
            if (!tile || !strip || !dark() || document.hidden || (bs && bs.classList.contains("open")) || covered(tile.getBoundingClientRect())) { release(); }
            else {
                var r = tile.getBoundingClientRect(), c = strip.getBoundingClientRect();
                var l = Math.max(r.left, c.left), t = Math.max(r.top, c.top), rr = Math.min(r.right, c.right), bb = Math.min(r.bottom, c.bottom);
                if (rr - l < 2 || bb - t < 2 || r.width < 2) release();
                else {
                    ensure();
                    if (oi.getAttribute("src") !== tile.getAttribute("src")) oi.setAttribute("src", tile.getAttribute("src"));
                    ov.style.cssText = "left:" + r.left + "px;top:" + r.top + "px;width:" + r.width + "px;height:" + r.height + "px;clip-path:inset(" + (t - r.top) + "px " + (r.right - rr) + "px " + (r.bottom - bb) + "px " + (l - r.left) + "px)";
                    if (!ov.matches(":popover-open")) { try { ov.showPopover(); } catch (e) {} }
                    if (shownFor !== tile) { if (shownFor) shownFor.style.visibility = ""; shownFor = tile; }
                    tile.style.visibility = "hidden";
                }
            }
            if (!document.hidden && dark()) raf = requestAnimationFrame(tick);
        }
        function kick() { if (!raf) raf = requestAnimationFrame(tick); }
        setInterval(kick, 800); document.addEventListener("visibilitychange", kick); window.addEventListener("resize", kick); kick();
    })();
})();
