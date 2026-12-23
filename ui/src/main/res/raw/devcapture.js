// Document-start network capture: runs before the page's own scripts, so load-time fetch/XHR/beacon calls are buffered (400 rows, in page memory only) until DevTools attaches.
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
})();
