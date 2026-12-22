(function(){
if (window.__mdx && window.__mdx.v === 3) return;
var A = window.__mdx = {v:3, net:[], seq:0, cfg:{thr:null, geo:null, dpr:null}, ids:[], rec:{on:false, steps:[]}, fps:[], fpsOn:false, cls:0, lcp:0, fcp:0, lt:[0,0], src:{}, st:{}};
function abs(u){ try { return new URL(u, location.href).href } catch(e){ return String(u) } }
function trunc(s,n){ s = String(s); return s.length>n ? s.slice(0,n) : s }
function rec(r){ A.net.push(r); if (A.net.length > 400) A.net.shift() }

// ---- network: fetch / XHR / sendBeacon with status, headers, body preview and timing ----
var of = window.fetch;
if (of) window.fetch = function(inp, init){
  var id = ++A.seq, t = performance.now(), url = typeof inp === 'string' ? inp : (inp && inp.url) || String(inp);
  var method = ((init && init.method) || (inp && inp.method) || 'GET').toUpperCase(), rh = {};
  try { new Headers((init && init.headers) || (inp && inp.headers) || {}).forEach(function(v,k){ rh[k] = v }) } catch(e){}
  var row = {id:id, type:'fetch', method:method, url:abs(url), t:Date.now(), start:Math.round(t), rh:rh, body:(init && typeof init.body === 'string') ? trunc(init.body, 2000) : null, status:0, pending:true};
  rec(row);
  var thr = A.cfg.thr;
  if (thr && thr.off) { row.error = 'Offline (throttling profile)'; row.pending = false; row.dur = 0; return Promise.reject(new TypeError('Failed to fetch')) }
  var go = function(){ return of.call(window, inp, init) };
  var p = (thr && thr.lat) ? new Promise(function(r){ setTimeout(r, thr.lat) }).then(go) : go();
  return p.then(function(res){
    row.status = res.status; row.rs = res.statusText; var hh = {}; res.headers.forEach(function(v,k){ hh[k] = v }); row.hh = hh;
    row.mime = (res.headers.get('content-type') || '').split(';')[0]; row.size = +res.headers.get('content-length') || 0;
    row.dur = Math.round(performance.now() - t); row.pending = false;
    try { if (/json|text|xml|javascript|html|svg/i.test(row.mime)) res.clone().text().then(function(tx){ row.preview = trunc(tx, 4000); row.size = row.size || tx.length }) } catch(e){}
    if (thr && thr.kbps && row.size) return new Promise(function(r){ setTimeout(function(){ r(res) }, Math.round(row.size * 8 / thr.kbps)) });
    return res;
  }, function(err){ row.error = String(err); row.dur = Math.round(performance.now() - t); row.pending = false; throw err });
};
var XO = XMLHttpRequest.prototype.open, XS = XMLHttpRequest.prototype.send, XH = XMLHttpRequest.prototype.setRequestHeader;
XMLHttpRequest.prototype.open = function(m, u){ this.__m = {method:String(m).toUpperCase(), url:abs(u), rh:{}}; return XO.apply(this, arguments) };
XMLHttpRequest.prototype.setRequestHeader = function(k, v){ if (this.__m) this.__m.rh[k] = v; return XH.apply(this, arguments) };
XMLHttpRequest.prototype.send = function(b){
  var x = this, m = x.__m;
  if (m) {
    var id = ++A.seq, t = performance.now();
    var row = {id:id, type:'xhr', method:m.method, url:m.url, t:Date.now(), start:Math.round(t), rh:m.rh, body:typeof b === 'string' ? trunc(b, 2000) : null, status:0, pending:true};
    rec(row);
    x.addEventListener('loadend', function(){
      row.status = x.status; row.rs = x.statusText; row.dur = Math.round(performance.now() - t); row.pending = false; if (!x.status) row.error = 'Network error';
      var hh = {}; (x.getAllResponseHeaders() || '').trim().split(/[\r\n]+/).forEach(function(l){ var i = l.indexOf(':'); if (i > 0) hh[l.slice(0,i).toLowerCase()] = l.slice(i+1).trim() }); row.hh = hh;
      row.mime = (hh['content-type'] || '').split(';')[0]; row.size = +hh['content-length'] || 0;
      try { if (!x.responseType || x.responseType === 'text') { row.preview = trunc(x.responseText, 4000); row.size = row.size || x.responseText.length } } catch(e){}
    });
    var thr = A.cfg.thr;
    if (thr && thr.off) { row.error = 'Offline (throttling profile)'; row.pending = false; setTimeout(function(){ x.dispatchEvent(new Event('error')); x.dispatchEvent(new Event('loadend')) }, 0); return }
    if (thr && thr.lat) { var args = arguments; setTimeout(function(){ XS.apply(x, args) }, thr.lat); return }
  }
  return XS.apply(this, arguments);
};
var SB = navigator.sendBeacon;
if (SB) navigator.sendBeacon = function(u, d){ var ok = SB.apply(navigator, arguments); rec({id:++A.seq, type:'beacon', method:'POST', url:abs(u), t:Date.now(), start:Math.round(performance.now()), status:ok ? 202 : 0, pending:false, dur:0, body:typeof d === 'string' ? trunc(d, 2000) : null}); return ok };

A.net_ = function(){ return JSON.stringify(A.net.map(function(r){ return {id:r.id, type:r.type, method:r.method, url:r.url, status:r.status, dur:r.dur, size:r.size, start:r.start, pending:r.pending, mime:r.mime, error:r.error} })) };
A.detail = function(id){ var r = A.net.filter(function(x){ return x.id === id })[0]; return JSON.stringify(r || null) };
A.res = function(){ var nv = performance.getEntriesByType('navigation')[0]; var main = nv ? [{u:location.href, i:'navigation', s:0, d:Math.round(nv.duration || nv.responseEnd || 0), z:nv.transferSize || nv.encodedBodySize || 0, c:nv.responseStatus || 200}] : []; return JSON.stringify(main.concat(performance.getEntriesByType('resource').map(function(e){ return {u:e.name, i:e.initiatorType, s:Math.round(e.startTime), d:Math.round(e.duration), z:e.transferSize || e.encodedBodySize || 0, c:e.responseStatus || 0} }).slice(-500))) };
A.clearNet = function(){ A.net.length = 0; try { performance.clearResourceTimings() } catch(e){} };

// ---- element picker, DOM tree, styles ----
function nid(n){ var i = A.ids.indexOf(n); if (i < 0) { A.ids.push(n); i = A.ids.length - 1 } return i }
function info(n){ var o = {id:nid(n), nt:n.nodeType};
  if (n.nodeType === 1) { o.t = n.tagName.toLowerCase(); o.a = {}; for (var i = 0; i < n.attributes.length; i++) o.a[n.attributes[i].name] = trunc(n.attributes[i].value, 200);
    var k = 0; for (var c = n.firstChild; c; c = c.nextSibling) if (c.nodeType === 1 || (c.nodeType === 3 && c.nodeValue.trim())) k++; o.k = k; }
  else o.tx = trunc(n.nodeValue.trim(), 300);
  return o }
A.root = function(){ A.ids = []; return JSON.stringify(info(document.documentElement)) };
A.kids = function(id){ var n = A.ids[id], r = []; if (!n) return '[]'; for (var c = n.firstChild; c; c = c.nextSibling) if (c.nodeType === 1 || (c.nodeType === 3 && c.nodeValue.trim())) r.push(info(c)); return JSON.stringify(r) };
A.chain = function(id){ var n = A.ids[id], r = []; while (n && n.nodeType === 1) { r.unshift(nid(n)); n = n.parentElement } return JSON.stringify(r) };
A.use = function(id){ var n = A.ids[id]; if (n && n.nodeType === 1) { window['$0'] = n; return JSON.stringify(info(n)) } return 'null' };
A.setAttr = function(id, k, v){ var n = A.ids[id]; if (n) n.setAttribute(k, v); return 'ok' };
A.delAttr = function(id, k){ var n = A.ids[id]; if (n) n.removeAttribute(k); return 'ok' };
A.setText = function(id, v){ var n = A.ids[id]; if (n) n.nodeValue = v; return 'ok' };
A.setStyle = function(id, v){ var n = A.ids[id]; if (n) n.setAttribute('style', v); return 'ok' };
A.styles = function(id){ var n = A.ids[id], rules = []; if (!n || n.nodeType !== 1) return '{}';
  for (var s = 0; s < document.styleSheets.length; s++) { var sh = document.styleSheets[s], rs; try { rs = sh.cssRules } catch(e){ continue } if (!rs) continue;
    for (var i = 0; i < rs.length; i++) { var r = rs[i]; if (r.type === 1) { try { if (n.matches(r.selectorText)) rules.push({s:r.selectorText, c:r.style.cssText, f:(sh.href || 'inline').split('/').pop()}) } catch(e){} } } }
  return JSON.stringify({inline:n.getAttribute('style') || '', rules:rules.slice(0, 60)}) };
A.computed = function(id){ var n = A.ids[id]; if (!n || n.nodeType !== 1) return '{}'; var cs = getComputedStyle(n), o = {}; for (var i = 0; i < cs.length; i++) o[cs[i]] = cs.getPropertyValue(cs[i]); return JSON.stringify(o) };
A.box = function(id){ var n = A.ids[id]; if (!n || n.nodeType !== 1) return '{}'; var cs = getComputedStyle(n), r = n.getBoundingClientRect(); function f(p){ return parseFloat(cs.getPropertyValue(p)) || 0 }
  return JSON.stringify({m:[f('margin-top'), f('margin-right'), f('margin-bottom'), f('margin-left')], b:[f('border-top-width'), f('border-right-width'), f('border-bottom-width'), f('border-left-width')], p:[f('padding-top'), f('padding-right'), f('padding-bottom'), f('padding-left')], w:Math.round(r.width * 100) / 100, h:Math.round(r.height * 100) / 100}) };

var ov = null;
function mk(css){ var d = document.createElement('div'); d.style.cssText = 'position:fixed;pointer-events:none;box-sizing:border-box;' + css; return d }
function hl(el){
  if (!ov) { ov = mk('left:0;top:0;width:0;height:0;z-index:2147483647'); ov.setAttribute('data-mdx', '1'); ov.m = mk(''); ov.b = mk(''); ov.p = mk(''); ov.c = mk(''); ov.t = mk('background:#1f2430;color:#fff;font:11px/1.3 monospace;padding:3px 6px;border-radius:4px;white-space:nowrap;z-index:2147483647');
    [ov.m, ov.b, ov.p, ov.c, ov.t].forEach(function(x){ ov.appendChild(x) }); (document.documentElement).appendChild(ov) }
  if (!el || el.nodeType !== 1) { ov.style.display = 'none'; return } ov.style.display = 'block';
  var r = el.getBoundingClientRect(), cs = getComputedStyle(el); function f(p){ return parseFloat(cs.getPropertyValue(p)) || 0 }
  var m = [f('margin-top'), f('margin-right'), f('margin-bottom'), f('margin-left')], b = [f('border-top-width'), f('border-right-width'), f('border-bottom-width'), f('border-left-width')], p = [f('padding-top'), f('padding-right'), f('padding-bottom'), f('padding-left')];
  function box(d, x, y, w, h, bg){ d.style.left = x + 'px'; d.style.top = y + 'px'; d.style.width = Math.max(0, w) + 'px'; d.style.height = Math.max(0, h) + 'px'; d.style.background = bg }
  box(ov.m, r.left - m[3], r.top - m[0], r.width + m[1] + m[3], r.height + m[0] + m[2], 'rgba(246,178,107,.55)');
  box(ov.b, r.left, r.top, r.width, r.height, 'rgba(255,229,153,.7)');
  box(ov.p, r.left + b[3], r.top + b[0], r.width - b[1] - b[3], r.height - b[0] - b[2], 'rgba(147,196,125,.7)');
  box(ov.c, r.left + b[3] + p[3], r.top + b[0] + p[0], r.width - b[1] - b[3] - p[1] - p[3], r.height - b[0] - b[2] - p[0] - p[2], 'rgba(111,168,220,.75)');
  ov.t.textContent = el.tagName.toLowerCase() + (el.id ? '#' + el.id : '') + (el.classList && el.classList.length ? '.' + Array.prototype.slice.call(el.classList, 0, 2).join('.') : '') + '  ' + Math.round(r.width * 10) / 10 + '\u00d7' + Math.round(r.height * 10) / 10;
  ov.t.style.left = Math.max(0, Math.min(r.left, innerWidth - 220)) + 'px'; ov.t.style.top = (r.top > 26 ? r.top - 24 : r.bottom + 4) + 'px';
}
A.hl = function(id){ hl(id == null ? null : A.ids[id]); return 'ok' };
var pk = null;
A.pick = function(on){
  if (pk) { pk(); pk = null } if (!on) { return 'off' }
  A.picked = null;
  function at(e){ var t = e.touches && e.touches[0] || e; if (ov) ov.style.display = 'none'; var el = document.elementFromPoint(t.clientX, t.clientY); if (ov) ov.style.display = 'block'; return el }
  function mv(e){ var el = at(e); if (el && el.getAttribute && !el.getAttribute('data-mdx')) hl(el) }
  function dn(e){ var el = at(e); if (!el) return; e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation(); hl(el); window['$0'] = el; A.picked = nid(el); pk && pk(); pk = null }
  function sw(e){ e.preventDefault(); e.stopPropagation() }
  ['pointermove', 'touchmove', 'mousemove'].forEach(function(t){ document.addEventListener(t, mv, true) });
  ['pointerdown', 'mousedown', 'touchstart'].forEach(function(t){ document.addEventListener(t, dn, true) });
  ['click', 'pointerup', 'mouseup', 'touchend'].forEach(function(t){ document.addEventListener(t, sw, true) });
  pk = function(){ ['pointermove', 'touchmove', 'mousemove'].forEach(function(t){ document.removeEventListener(t, mv, true) }); ['pointerdown', 'mousedown', 'touchstart'].forEach(function(t){ document.removeEventListener(t, dn, true) }); setTimeout(function(){ ['click', 'pointerup', 'mouseup', 'touchend'].forEach(function(t){ document.removeEventListener(t, sw, true) }) }, 400) };
  return 'on' };
A.inspectAt = function(){ var el = window.__mdxInspect; window.__mdxInspect = null; if (!el || el.nodeType !== 1) return 'null'; hl(el); window['$0'] = el; A.picked = nid(el); return 'ok' };
A.picked_ = function(){ var p = A.picked; A.picked = null; return p == null ? 'null' : String(p) };

// ---- console helper: evaluates user code and formats the result ----
A.fmt = function(v, d){ d = d || 0; try { if (v === undefined) return 'undefined'; if (v === null) return 'null'; if (typeof v === 'function') return String(v).slice(0, 200); if (typeof v === 'string') return d ? JSON.stringify(v) : v;
  if (v instanceof Element) return '<' + v.tagName.toLowerCase() + (v.id ? ' id="' + v.id + '"' : '') + (v.className && typeof v.className === 'string' ? ' class="' + v.className + '"' : '') + '>';
  if (typeof v === 'object') { var seen = []; return JSON.stringify(v, function(k, x){ if (typeof x === 'object' && x) { if (seen.indexOf(x) >= 0) return '[Circular]'; seen.push(x) } if (typeof x === 'function') return 'ƒ ' + (x.name || ''); if (x instanceof Element) return '<' + x.tagName.toLowerCase() + '>'; return x }, 2) }
  return String(v) } catch(e){ return String(v) } };
A.run = function(code){ try { var r = (0, eval)(code); return A.fmt(r) } catch(e){ return 'Error: ' + e.message } };

// ---- performance ----
try { new PerformanceObserver(function(l){ l.getEntries().forEach(function(e){ if (e.name === 'first-contentful-paint') A.fcp = Math.round(e.startTime) }) }).observe({type:'paint', buffered:true}) } catch(e){}
try { new PerformanceObserver(function(l){ l.getEntries().forEach(function(e){ A.lcp = Math.round(e.startTime) }) }).observe({type:'largest-contentful-paint', buffered:true}) } catch(e){}
try { new PerformanceObserver(function(l){ l.getEntries().forEach(function(e){ if (!e.hadRecentInput) A.cls += e.value }) }).observe({type:'layout-shift', buffered:true}) } catch(e){}
try { new PerformanceObserver(function(l){ l.getEntries().forEach(function(e){ A.lt[0]++; A.lt[1] += Math.round(e.duration) }) }).observe({type:'longtask', buffered:true}) } catch(e){}
A.fpsStart = function(){ if (A.fpsOn) return 'on'; A.fpsOn = true; var n = 0, t0 = performance.now(); (function loop(t){ if (!A.fpsOn) return; n++; if (t - t0 >= 1000) { A.fps.push(Math.round(n * 1000 / (t - t0))); if (A.fps.length > 90) A.fps.shift(); n = 0; t0 = t } requestAnimationFrame(loop) })(t0); return 'on' };
A.fpsStop = function(){ A.fpsOn = false; return 'off' };
A.perf = function(){ var nv = performance.getEntriesByType('navigation')[0] || {}; var m = performance.memory || {};
  return JSON.stringify({ttfb:Math.round(nv.responseStart || 0), dcl:Math.round(nv.domContentLoadedEventEnd || 0), load:Math.round(nv.loadEventEnd || 0), fcp:A.fcp, lcp:A.lcp, cls:Math.round(A.cls * 1000) / 1000, lt:A.lt, fps:A.fps, dom:document.getElementsByTagName('*').length, iframes:document.getElementsByTagName('iframe').length, scripts:document.scripts.length, heapUsed:m.usedJSHeapSize || 0, heapTotal:m.totalJSHeapSize || 0, heapLimit:m.jsHeapSizeLimit || 0, type:nv.type || ''}) };

// ---- application storage ----
A.store_ = function(kind){ var s = kind === 'session' ? sessionStorage : localStorage, r = []; try { for (var i = 0; i < s.length; i++) { var k = s.key(i); r.push([k, trunc(s.getItem(k), 600)]) } } catch(e){} return JSON.stringify(r) };
A.sset = function(kind, k, v){ (kind === 'session' ? sessionStorage : localStorage).setItem(k, v); return 'ok' };
A.sdel = function(kind, k){ (kind === 'session' ? sessionStorage : localStorage).removeItem(k); return 'ok' };
A.cookies = function(){ return JSON.stringify(document.cookie ? document.cookie.split('; ').map(function(c){ var i = c.indexOf('='); return [c.slice(0, i), trunc(c.slice(i + 1), 300)] }) : []) };
A.cdel = function(name){ var h = location.hostname.split('.'); var d = ['', ';domain=' + location.hostname]; for (var i = 1; i < h.length - 1; i++) d.push(';domain=.' + h.slice(i).join('.')); d.forEach(function(x){ document.cookie = name + '=;expires=Thu, 01 Jan 1970 00:00:00 GMT;path=/' + x }); return 'ok' };
A.cset = function(name, v){ document.cookie = name + '=' + v + ';path=/'; return 'ok' };
A.scan = function(){ A.st = {}; try { indexedDB.databases().then(function(dbs){ A.st.idb = []; dbs.forEach(function(d){ var o = {n:d.name, v:d.version, s:[]}; A.st.idb.push(o); try { var rq = indexedDB.open(d.name); rq.onsuccess = function(){ o.s = Array.prototype.slice.call(rq.result.objectStoreNames); rq.result.close() } } catch(e){} }) }) } catch(e){ A.st.idb = [] }
  try { caches.keys().then(function(ks){ A.st.caches = []; ks.forEach(function(k){ var o = {n:k, c:0}; A.st.caches.push(o); caches.open(k).then(function(c){ return c.keys() }).then(function(r){ o.c = r.length }) }) }) } catch(e){ A.st.caches = [] }
  try { navigator.serviceWorker.getRegistrations().then(function(rs){ A.regs = rs; A.st.sw = rs.map(function(r){ return {scope:r.scope, state:(r.active || r.waiting || r.installing || {}).state || '?'} }) }) } catch(e){ A.st.sw = [] }
  try { var l = document.querySelector('link[rel=manifest]'); if (l) fetch(l.href).then(function(r){ return r.text() }).then(function(t){ A.st.manifest = {u:l.href, t:trunc(t, 6000)} }).catch(function(){ A.st.manifest = {u:l.href, t:'(could not load)'} }); else A.st.manifest = null } catch(e){}
  return 'scanning' };
A.scan_ = function(){ return JSON.stringify(A.st) };
A.swUnreg = function(i){ if (A.regs && A.regs[i]) A.regs[i].unregister(); return 'ok' };
A.clearAll = function(){ try { localStorage.clear(); sessionStorage.clear() } catch(e){} document.cookie.split('; ').forEach(function(c){ A.cdel(c.split('=')[0]) });
  try { caches.keys().then(function(ks){ ks.forEach(function(k){ caches.delete(k) }) }) } catch(e){} try { navigator.serviceWorker.getRegistrations().then(function(rs){ rs.forEach(function(r){ r.unregister() }) }) } catch(e){}
  try { indexedDB.databases().then(function(d){ d.forEach(function(x){ indexedDB.deleteDatabase(x.name) }) }) } catch(e){} return 'ok' };

// ---- sources ----
A.files = function(){ var r = [], seen = {}; function add(u, t){ if (u && !seen[u]) { seen[u] = 1; r.push({u:u, t:t}) } }
  add(location.href, 'html'); performance.getEntriesByType('resource').forEach(function(e){ if (e.initiatorType === 'script' || e.initiatorType === 'link' || e.initiatorType === 'css' || /\.(js|mjs|css)(\?|$)/.test(e.name)) add(e.name, /css/.test(e.name) || e.initiatorType === 'css' ? 'css' : 'js') });
  for (var i = 0; i < document.scripts.length; i++) if (document.scripts[i].src) add(document.scripts[i].src, 'js');
  var inl = 0; for (var j = 0; j < document.scripts.length; j++) if (!document.scripts[j].src && document.scripts[j].textContent.trim()) { inl++; A.src['inline-script-' + inl] = {s:'ok', t:document.scripts[j].textContent}; add('inline-script-' + inl, 'js') }
  return JSON.stringify(r) };
A.getSrc = function(u){ if (A.src[u]) return JSON.stringify(A.src[u]); A.src[u] = {s:'loading'}; if (u === location.href) A.src[u] = {s:'ok', t:'<!doctype html>\n' + document.documentElement.outerHTML}; else fetch(u).then(function(r){ return r.text() }).then(function(t){ A.src[u] = {s:'ok', t:t.slice(0, 600000)} }).catch(function(e){ A.src[u] = {s:'error', t:'Could not load (' + e + '). Cross-origin files without CORS cannot be read from the page.'} }); return JSON.stringify(A.src[u]) };
A.pretty = function(s){ var o = '', ind = 0, q = null, esc = false, i, c;
  for (i = 0; i < s.length; i++) { c = s[i];
    if (q) { o += c; if (esc) esc = false; else if (c === '\\') esc = true; else if (c === q) q = null; continue }
    if (c === '"' || c === "'" || c === '`') { q = c; o += c; continue }
    if (c === '/' && s[i + 1] === '/') { var e = s.indexOf('\n', i); if (e < 0) e = s.length; o += s.slice(i, e); i = e - 1; continue }
    if (c === '/' && s[i + 1] === '*') { var e2 = s.indexOf('*/', i + 2); if (e2 < 0) e2 = s.length; o += s.slice(i, e2 + 2); i = e2 + 1; continue }
    if (c === '{') { ind++; o += '{\n' + new Array(ind + 1).join('  '); continue }
    if (c === '}') { ind = Math.max(0, ind - 1); o = o.replace(/[ \t]+$/, '') + (o.slice(-1) === '\n' ? '' : '\n') + new Array(ind + 1).join('  ') + '}'; if (s[i + 1] !== ';' && s[i + 1] !== ',' && s[i + 1] !== ')') o += '\n' + new Array(ind + 1).join('  '); continue }
    if (c === ';') { var inFor = /for\s*\([^)]*$/.test(o.slice(-60)); o += ';'; if (!inFor) o += '\n' + new Array(ind + 1).join('  '); continue }
    if (c === '\n') { o += '\n'; continue }
    o += c }
  return o.replace(/\n\s*\n\s*\n/g, '\n\n') };
A.prettyOf = function(u){ var e = A.src[u]; if (!e || e.s !== 'ok') return 'null'; if (!e.pt) e.pt = /\.css(\?|$)/.test(u) ? e.t.replace(/\{/g, ' {\n  ').replace(/;/g, ';\n  ').replace(/\}/g, '\n}\n') : A.pretty(e.t); return JSON.stringify({s:'ok', t:e.pt}) };

// ---- security ----
A.sec = function(){ var mixed = []; if (location.protocol === 'https:') performance.getEntriesByType('resource').forEach(function(e){ if (e.name.indexOf('http://') === 0) mixed.push(e.name) });
  if (!A.st.csp) { A.st.csp = 'loading'; fetch(location.href, {method:'HEAD', cache:'no-store'}).then(function(r){ A.st.csp = r.headers.get('content-security-policy') || ''; A.st.hdrs = {}; r.headers.forEach(function(v, k){ if (/strict-transport|x-frame|x-content-type|referrer-policy|permissions-policy|cross-origin/.test(k)) A.st.hdrs[k] = v }) }).catch(function(){ A.st.csp = '(unavailable)' }) }
  return JSON.stringify({proto:location.protocol, mixed:mixed.slice(0, 20), csp:A.st.csp || '', hdrs:A.st.hdrs || {}}) };

// ---- lighthouse facts ----
function lum(c){ var m = c.match(/[\d.]+/g); if (!m) return null; var a = m.length > 3 ? +m[3] : 1; if (a === 0) return null; var v = m.slice(0, 3).map(function(x){ x = x / 255; return x <= .03928 ? x / 12.92 : Math.pow((x + .055) / 1.055, 2.4) }); return {l:.2126 * v[0] + .7152 * v[1] + .0722 * v[2], a:a} }
function bgOf(el){ while (el) { var l = lum(getComputedStyle(el).backgroundColor); if (l && l.a > .9) return l.l; el = el.parentElement } return 1 }
A.lh = function(){ var o = {}, nv = performance.getEntriesByType('navigation')[0] || {};
  o.ttfb = Math.round(nv.responseStart || 0); o.fcp = A.fcp; o.lcp = A.lcp; o.cls = Math.round(A.cls * 1000) / 1000; o.lt = A.lt[1]; o.https = location.protocol === 'https:'; o.dom = document.getElementsByTagName('*').length;
  var res = performance.getEntriesByType('resource'); o.requests = res.length; o.bytes = res.reduce(function(a, e){ return a + (e.transferSize || 0) }, 0);
  o.mixed = o.https ? res.filter(function(e){ return e.name.indexOf('http://') === 0 }).length : 0;
  o.renderBlocking = res.filter(function(e){ return e.renderBlockingStatus === 'blocking' }).length;
  if (!('renderBlockingStatus' in (res[0] || {}))) o.renderBlocking = document.querySelectorAll('head script[src]:not([async]):not([defer]):not([type=module]), head link[rel=stylesheet]:not([media=print])').length;
  o.imgs = document.images.length; o.noAlt = Array.prototype.filter.call(document.images, function(i){ return !i.hasAttribute('alt') }).length;
  var ins = document.querySelectorAll('input:not([type=hidden]):not([type=submit]):not([type=button]), select, textarea'); o.inputs = ins.length;
  o.noLabel = Array.prototype.filter.call(ins, function(e){ return !(e.labels && e.labels.length) && !e.getAttribute('aria-label') && !e.getAttribute('aria-labelledby') && !e.title && !e.placeholder }).length;
  var hs = Array.prototype.map.call(document.querySelectorAll('h1,h2,h3,h4,h5,h6'), function(h){ return +h.tagName[1] }); o.h1 = hs.filter(function(x){ return x === 1 }).length; o.skips = 0; for (var i = 1; i < hs.length; i++) if (hs[i] - hs[i - 1] > 1) o.skips++;
  var vp = document.querySelector('meta[name=viewport]'); o.viewport = !!vp; o.zoomBlocked = !!(vp && /user-scalable\s*=\s*(no|0)|maximum-scale\s*=\s*1(\.0)?\b/.test(vp.content));
  var tg = Array.prototype.slice.call(document.querySelectorAll('a[href],button,[role=button],input:not([type=hidden])'), 0, 200); o.targets = tg.length; o.small = tg.filter(function(e){ var r = e.getBoundingClientRect(); return r.width > 0 && r.height > 0 && (r.width < 24 || r.height < 24) }).length;
  var tx = Array.prototype.slice.call(document.querySelectorAll('p,li,span,a,h1,h2,h3,td,label,button'), 0, 400).filter(function(e){ return e.childNodes.length && e.textContent.trim().length > 2 && e.getBoundingClientRect().height > 0 }).slice(0, 80); o.sampled = 0; o.lowContrast = 0;
  tx.forEach(function(e){ var cs = getComputedStyle(e), fg = lum(cs.color); if (!fg) return; var b = bgOf(e), l1 = Math.max(fg.l, b) + .05, l2 = Math.min(fg.l, b) + .05, ratio = l1 / l2, big = parseFloat(cs.fontSize) >= 24 || (parseFloat(cs.fontSize) >= 18.66 && +cs.fontWeight >= 700); o.sampled++; if (ratio < (big ? 3 : 4.5)) o.lowContrast++ });
  o.title = document.title.trim().length; o.desc = !!document.querySelector('meta[name=description][content]'); o.canonical = !!document.querySelector('link[rel=canonical]'); o.lang = !!document.documentElement.lang; o.robots = !/noindex/i.test((document.querySelector('meta[name=robots]') || {}).content || '');
  o.linksNoText = Array.prototype.filter.call(document.querySelectorAll('a[href]'), function(a){ return !a.textContent.trim() && !a.getAttribute('aria-label') && !a.querySelector('img[alt]') }).length;
  o.doctype = !!document.doctype; o.charset = !!document.characterSet; o.consoleErrors = 0;
  return JSON.stringify(o) };

// ---- recorder ----
function selOf(el){ if (!el || el.nodeType !== 1) return ''; if (el.id && document.querySelectorAll('#' + CSS.escape(el.id)).length === 1) return '#' + CSS.escape(el.id);
  var t = el.getAttribute('data-testid') || el.getAttribute('data-test'); if (t) return '[data-testid="' + t + '"]';
  var al = el.getAttribute('aria-label'); if (al) { var s0 = el.tagName.toLowerCase() + '[aria-label="' + al.replace(/"/g, '\\"') + '"]'; if (document.querySelectorAll(s0).length === 1) return s0 }
  var nm = el.getAttribute('name'); if (nm) { var s1 = el.tagName.toLowerCase() + '[name="' + nm + '"]'; if (document.querySelectorAll(s1).length === 1) return s1 }
  var p = [], n = el; while (n && n.nodeType === 1 && n !== document.body && p.length < 5) { var tag = n.tagName.toLowerCase(), sib = n.parentElement ? Array.prototype.filter.call(n.parentElement.children, function(c){ return c.tagName === n.tagName }) : [n]; p.unshift(sib.length > 1 ? tag + ':nth-of-type(' + (sib.indexOf(n) + 1) + ')' : tag); n = n.parentElement } return p.join(' > ') }
A.sel = selOf;
function rl(e){ if (!A.rec.on) return; var el = e.target; if (!el || (el.getAttribute && el.getAttribute('data-mdx'))) return;
  if (e.type === 'click') A.rec.steps.push({k:'click', s:selOf(el), t:trunc((el.innerText || el.value || '').trim(), 40)});
  else if (e.type === 'change') { if (el.tagName === 'SELECT') A.rec.steps.push({k:'select', s:selOf(el), v:el.value}); else if (el.type === 'checkbox' || el.type === 'radio') A.rec.steps.push({k:'click', s:selOf(el), t:''}); else A.rec.steps.push({k:'type', s:selOf(el), v:el.value}) } }
['click', 'change'].forEach(function(t){ document.addEventListener(t, rl, true) });
A.recStart = function(){ A.rec.on = true; A.rec.steps = []; return 'on' }; A.recStop = function(){ A.rec.on = false; return 'off' };
A.recGet = function(){ return JSON.stringify({on:A.rec.on, steps:A.rec.steps}) }; A.recPush = function(s){ A.rec.steps.push(s); return 'ok' };
A.play = function(s){ var el = s.s ? document.querySelector(s.s) : null; if (!el) return 'missing'; el.scrollIntoView({block:'center'}); hl(el); setTimeout(function(){ hl(null) }, 500);
  if (s.k === 'click') { el.click(); return 'ok' } if (s.k === 'type' || s.k === 'select') { el.focus(); el.value = s.v; el.dispatchEvent(new Event('input', {bubbles:true})); el.dispatchEvent(new Event('change', {bubbles:true})); return 'ok' } return 'skip' };

// ---- sensors / device ----
A.geo = function(g){ A.cfg.geo = g; if (!g) return 'off';
  function pos(){ return {coords:{latitude:g.lat, longitude:g.lng, accuracy:g.acc || 10, altitude:null, altitudeAccuracy:null, heading:null, speed:null}, timestamp:Date.now()} }
  function def(k, f){ try { Object.defineProperty(navigator.geolocation, k, {value:f, writable:true, configurable:true}) } catch(e){ try { navigator.geolocation[k] = f } catch(e2){} } }
  def('getCurrentPosition', function(ok){ setTimeout(function(){ ok(pos()) }, 0) }); def('watchPosition', function(ok){ setTimeout(function(){ ok(pos()) }, 0); return 1 }); def('clearWatch', function(){});
  return 'on' };
A.dpr = function(v){ A.cfg.dpr = v; if (v) try { Object.defineProperty(window, 'devicePixelRatio', {get:function(){ return v }, configurable:true}) } catch(e){} return 'ok' };
A.thr = function(t){ A.cfg.thr = t; return 'ok' };
})();
