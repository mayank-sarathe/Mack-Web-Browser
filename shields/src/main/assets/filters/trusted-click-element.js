function mdxTrustedClick(selectors, extraMatch, delay) {
    // Mack Web Browser, GPL-3.0. Written for Mack; it takes the arguments of uBlock Origin's trusted-click-element scriptlet
    // (not its code). Registered with permission 1, so only the click rules of uBlock's cookie list can reach it.
    // selectors: clicked one after another, each once; ">>>" steps into an open shadow root.
    // extraMatch: comma-separated "cookie:name" / "localStorage:name", "!" for "must not be there". All must hold.
    // Gives up 10 s after the delay. Never clicks what reads like "accept".
    const list = String(selectors || '').split(/\s*,\s*/).filter(Boolean);
    if (list.length === 0) { return; }
    const wait = Math.min(Math.max(parseInt(delay, 10) || 0, 0), 30000);
    const present = (kind, name) => {
        const eq = name.indexOf('=');
        const key = eq < 0 ? name : name.slice(0, eq);
        const value = eq < 0 ? null : name.slice(eq + 1);
        let found = null;
        if (kind === 'cookie') {
            for (const pair of document.cookie.split(';')) {
                const at = pair.indexOf('=');
                if (pair.slice(0, at).trim() === key) { found = pair.slice(at + 1).trim(); break; }
            }
        } else {
            found = self.localStorage.getItem(key);
        }
        return found !== null && (value === null || found === value);
    };
    for (const part of String(extraMatch || '').split(/\s*,\s*/).filter(Boolean)) {
        const m = /^(!?)(cookie|localStorage):(.+)$/.exec(part);
        if (m === null) { return; }
        try { if (present(m[2], m[3]) === (m[1] === '!')) { return; } } catch (e) { return; }
    }
    const find = selector => {
        let root = document;
        let element = null;
        for (const step of selector.split(/\s*>>>\s*/)) {
            if (element !== null) { root = element.shadowRoot; }
            if (!root) { return null; }
            element = root.querySelector(step);
            if (element === null) { return null; }
        }
        return element;
    };
    // A best effort in the commonest languages: a button that only accepts is left alone, whatever the rule says.
    const yes = /accept|\bagree|allow (all|cookies)|got it|^\s*(ok|okay|yes|consent|allow)\s*!?\s*$|akzeptier|zustimmen|accepter|aceptar|aceitar|accetta|accepteren/i;
    const no = /reject|refus|declin|deny|disagree|necess|essential|required|\bonly\b|without|\bnot\b|don.t|selected|selection|choice|ablehn|notwendig|\bnur\b|rechaz|rifiut|rejeit|recus|weiger|seulement|\bsolo\b|\bsans\b/i;
    const accepts = element => {
        const text = String(element.innerText || element.textContent || element.value || element.getAttribute('aria-label') || '').trim().slice(0, 200);
        return yes.test(text) && !no.test(text);
    };
    let next = 0;
    let waited = 0;
    const tick = () => {
        let element;
        try { element = find(list[next]); } catch (e) { return; }
        if (element !== null) {
            if (accepts(element)) { return; }
            element.click();
            next += 1;
        }
        waited += 250;
        if (next < list.length && waited < 10000) { self.setTimeout(tick, 250); }
    };
    self.setTimeout(tick, wait);
}
