/*
 * Mack Web Browser: the words of its own Start Pages in the app's language. One file for the Material You page (which loads it),
 * the Classic page and the private tab's page (the app writes it into them).
 *
 * The browser hands the words over as data: {lang, dir, words: {"English text": "translated text"}}. The pages are written in
 * English, so English needs no words and anything without one stays as it is. Words are only ever put in as text or attribute
 * values, never as markup. A built-in page finds them in a JSON block (#mw); the Material You page, which is a file of the app,
 * is told in its state message and keeps them for its next load.
 */
(function (root) {
    "use strict";
    var W = {}, LANG = "en", DIR = "ltr", doc = root.document;
    var KEEP = "mdxWords", CHOSEN = "mdxLanguagePicked", FOLLOWED = "mdxLanguageFollowed", PICKED = "selectedLanguage";

    function use(d) { if (d && d.words && d.lang) { W = d.words; LANG = String(d.lang); DIR = d.dir === "rtl" ? "rtl" : "ltr"; return true; } return false; }
    function read(k) { try { return root.localStorage.getItem(k); } catch (e) { return null; } }
    function write(k, v) { try { root.localStorage.setItem(k, v); } catch (e) { /* blocked */ } return read(k) === v; }

    function t(s) { return Object.prototype.hasOwnProperty.call(W, s) ? W[s] : s; }
    // t() with places: f("%1$s of %2$s", "1 MB", "4 MB")
    function f(s) { var a = arguments; return t(s).replace(/%(\d)\$[sd]/g, function (m, i) { return a[i] === undefined ? m : String(a[i]); }); }
    // Every text and spoken name written in the page itself, in the app's words. Run once, before anything of the user's is drawn.
    function apply(from) {
        if (!from) return;
        Array.prototype.forEach.call(from.querySelectorAll("*"), function (e) {
            if (e.tagName === "SCRIPT" || e.tagName === "STYLE") return;
            if (e.tagName === "TEMPLATE") apply(e.content);
            ["aria-label", "placeholder", "title", "alt"].forEach(function (n) {
                var v = e.getAttribute(n); if (v && t(v) !== v) e.setAttribute(n, t(v));
            });
            Array.prototype.forEach.call(e.childNodes, function (c) {
                if (c.nodeType !== 3) return;
                var v = c.nodeValue.replace(/\s+/g, " ").trim(); if (v && t(v) !== v) c.nodeValue = c.nodeValue.replace(c.nodeValue.trim(), t(v));
            });
        });
    }
    function mark() { if (doc && doc.documentElement) { doc.documentElement.lang = LANG; doc.documentElement.dir = DIR; } }

    /*
     * The Material You page has a language list of its own (Customize, More options). It follows the app's language until the user
     * picks one there; a language other than English that was already chosen before this is taken as picked.
     * [d] is what the browser says now. True when the page has to load again to be drawn in it.
     */
    function follow(d) {
        if (!d || !d.lang || !d.words) return false;
        var stored = read(PICKED), followed = read(FOLLOWED), again = false;
        var picked = read(CHOSEN) === "1" || (!!stored && stored !== "en" && stored !== followed);
        if (!picked && (stored || "en") !== d.lang) again = write(PICKED, d.lang) && write(FOLLOWED, d.lang);
        var before = read(KEEP), now = JSON.stringify({ lang: d.lang, dir: d.dir, words: d.words });
        if (before !== now && write(KEEP, now) && ((read(PICKED) || "en") === d.lang) && (before !== null || d.lang !== "en")) again = true;
        return again;
    }

    var block = doc && doc.getElementById ? doc.getElementById("mw") : null;
    if (block) { try { if (use(JSON.parse(block.textContent))) mark(); } catch (e) { /* the page stays English */ } }
    else {
        try { var kept = JSON.parse(read(KEEP)); if (kept && (read(PICKED) || "en") === kept.lang && use(kept)) mark(); } catch (e) { /* none yet */ }
    }

    root._t = t; root._f = f; root._apply = apply;
    root.mackWords = { follow: follow, picked: function () { write(CHOSEN, "1"); }, lang: function () { return LANG; } };
})(typeof window === "object" ? window : globalThis);
