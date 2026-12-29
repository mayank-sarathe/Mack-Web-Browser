/*
 * Mack Web Browser: To-Do deadlines, for BOTH Start Pages (the Material You page loads this file, HomePage.kt writes it into the
 * Classic page), so the two never disagree about what is overdue. No DOM is touched until the picker is asked for.
 *
 * A deadline is a LOCAL wall-clock value, "YYYY-MM-DD" or "YYYY-MM-DDTHH:MM": a date-only deadline is that calendar day wherever
 * the device is, and nothing is ever converted through a time zone. "Now" is read from the device's local calendar. Values compare
 * as text (a date-only one sorts after every time of its day), and days are counted on the calendar, so a 23 or 25 hour day (DST)
 * changes nothing.
 */
(function (root) {
    "use strict";
    var RE = /^(\d{4})-(\d{2})-(\d{2})(?:T([01]\d|2[0-3]):([0-5]\d))?$/, MIN = 2000, MAX = 2100;

    // The words in the app's language (mack-words.js). Without it, as here, the English.
    function t(s) { return root._t ? root._t(s) : s; }
    function f(s, a) { return t(s).replace("%1$s", a); }
    function locale() { var l = root.mackWords ? root.mackWords.lang() : "en"; return l === "en" ? [] : l; }

    function parts(s) {
        var m = typeof s === "string" ? RE.exec(s) : null; if (!m) return null;
        var y = +m[1], mo = +m[2], d = +m[3], c = new Date(Date.UTC(y, mo - 1, d));
        if (y < MIN || y > MAX || c.getUTCFullYear() !== y || c.getUTCMonth() !== mo - 1 || c.getUTCDate() !== d) return null;
        return { y: y, mo: mo, d: d, day: s.slice(0, 10), time: m[4] === undefined ? "" : m[4] + ":" + m[5] };
    }
    function valid(s) { return parts(s) !== null; }
    function two(n) { return (n < 10 ? "0" : "") + n; }
    function dayOf(now) { return now.getFullYear() + "-" + two(now.getMonth() + 1) + "-" + two(now.getDate()); }
    function minuteOf(now) { return dayOf(now) + "T" + two(now.getHours()) + ":" + two(now.getMinutes()); }
    function addDays(day, n) { var p = parts(day), c = new Date(Date.UTC(p.y, p.mo - 1, p.d + n)); return c.getUTCFullYear() + "-" + two(c.getUTCMonth() + 1) + "-" + two(c.getUTCDate()); }
    function daysBetween(a, b) { var p = parts(a), q = parts(b); return Math.round((Date.UTC(q.y, q.mo - 1, q.d) - Date.UTC(p.y, p.mo - 1, p.d)) / 86400000); }
    function order(s) { return s.length === 10 ? s + "T24:00" : s; }
    function overdue(s, now) { var p = parts(s); return !!p && (p.time ? s < minuteOf(now) : p.day < dayOf(now)); }

    function clock(time) { return new Date(2001, 0, 1, +time.slice(0, 2), +time.slice(3)).toLocaleTimeString(locale(), { hour: "numeric", minute: "2-digit" }); }
    function date(p, n) { var o = { day: "numeric", month: "short" }; if (n > 300 || n < -300) o.year = "numeric"; return new Date(p.y, p.mo - 1, p.d, 12).toLocaleDateString(locale(), o); }
    /** The short words under a task: { text, late, soon }; null without a (valid) deadline. A completed task only names its date. */
    function line(s, now, done) {
        var p = parts(s); if (!p) return null;
        var n = daysBetween(dayOf(now), p.day), late = !done && overdue(s, now), at = p.time ? " " + clock(p.time) : "", text;
        if (done) return { text: f("Due %1$s", date(p, n) + at), late: false, soon: false };
        if (late) text = n === 0 ? f("Overdue since %1$s", clock(p.time)) : -n === 1 ? t("Overdue by 1 day") : f("Overdue by %1$s days", -n);
        else if (n === 0) text = t("Due today") + at;
        else if (n === 1) text = t("Due tomorrow") + at;
        else text = f("Due %1$s", date(p, n) + at);
        return { text: text, late: late, soon: !late && n === 0 };
    }
    /**
     * The one task a headline names: the open task with the earliest deadline (so every overdue one comes first, the oldest before
     * the newer, then the nearest to come). When no open task has a deadline: the first pinned open task, else the first open task
     * in the user's own order. The list itself is never reordered.
     */
    function headline(items) {
        var open = (items || []).filter(function (x) { return !x.done; }), best = null;
        open.forEach(function (x) { if (valid(x.due) && (!best || order(x.due) < order(best.due))) best = x; });
        return best || open.filter(function (x) { return x.pinned; })[0] || open[0] || null;
    }
    /** "1 overdue · 2 due today" over the open tasks, or "". */
    function summary(items, now) {
        var late = 0, soon = 0;
        (items || []).forEach(function (x) { if (x.done) return; var l = line(x.due, now); if (l && l.late) late++; else if (l && l.soon) soon++; });
        return [late ? f("%1$s overdue", late) : "", soon ? f("%1$s due today", soon) : ""].filter(Boolean).join(" \u00b7 ");
    }
    /** Changes exactly when any words on screen would: a page left open redraws at midnight or when a time passes. */
    function stamp(items, now) { return (items || []).map(function (x) { var l = x.done ? null : line(x.due, now); return l ? l.text : ""; }).join("|") + "|" + dayOf(now); }

    // ---- the picker: one small modal dialog with native date and time inputs. Each page styles `.tddlg` with its own tokens.
    var dlg = null, ended = null;
    function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
    function btn(cls, text) { var b = el("button", cls, text); b.type = "button"; return b; }
    function close() {
        if (!dlg) return false;
        var d = dlg, f = ended; dlg = null; ended = null;
        if (d.open) d.close(); if (d.parentNode) d.parentNode.removeChild(d);
        if (f) f();
        return true;
    }
    /** o.value: the current deadline or ""; o.done(value): "" removes it; o.closed(): always, after done. */
    function ask(o) {
        close();
        var cur = parts(o.value), today = dayOf(new Date());
        var d = el("dialog", "tddlg"); d.setAttribute("aria-label", t("Deadline"));
        d.appendChild(el("h3", null, t("Deadline")));
        var quick = el("div", "tddlg-q"), a = btn("tddlg-b", t("Today")), b = btn("tddlg-b", t("Tomorrow"));
        quick.appendChild(a); quick.appendChild(b); d.appendChild(quick);
        function field(label, type, value) {
            var w = el("label", "tddlg-f"), i = el("input"); i.type = type; i.value = value; w.appendChild(el("span", null, label)); w.appendChild(i); d.appendChild(w); return i;
        }
        var day = field(t("Date"), "date", cur ? cur.day : ""), time = field(t("Time (optional)"), "time", cur ? cur.time : "");
        day.min = MIN + "-01-01"; day.max = MAX + "-12-31";
        var foot = el("div", "tddlg-a"), rm = btn("tddlg-b", t("Remove")), no = btn("tddlg-b", t("Cancel")), ok = btn("tddlg-b pri", t("Set"));
        rm.hidden = !cur; foot.appendChild(rm); foot.appendChild(el("span")); foot.appendChild(no); foot.appendChild(ok); d.appendChild(foot);
        function value(on) { var v = on + (time.value ? "T" + time.value.slice(0, 5) : ""); return valid(v) ? v : ""; }
        function give(v) { if (o.done) o.done(v); close(); }
        function check() { ok.disabled = !value(day.value); }
        a.onclick = function () { give(value(today)); };
        b.onclick = function () { give(value(addDays(today, 1))); };
        day.oninput = check; day.onchange = check; time.oninput = check; time.onchange = check;
        ok.onclick = function () { var v = value(day.value); if (v) give(v); };
        rm.onclick = function () { give(""); };
        no.onclick = close;
        d.addEventListener("cancel", function (e) { e.preventDefault(); close(); });
        d.addEventListener("click", function (e) { e.stopPropagation(); if (e.target !== d) return;
            var r = d.getBoundingClientRect(); if (e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom) close(); });   // a tap on the backdrop
        d.addEventListener("keydown", function (e) { e.stopPropagation(); });   // the panel under it neither closes on Escape nor takes the focus back
        check();
        document.body.appendChild(d); dlg = d; ended = o.closed || null;
        d.showModal(); a.focus();
    }

    root.TodoDue = { valid: valid, line: line, overdue: overdue, headline: headline, summary: summary, stamp: stamp, addDays: addDays, ask: ask, back: close,
        isOpen: function () { return dlg !== null; } };
})(typeof window === "object" ? window : globalThis);
