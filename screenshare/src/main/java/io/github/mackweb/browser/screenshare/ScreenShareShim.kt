package io.github.mackweb.browser.screenshare

/**
 * `navigator.mediaDevices.getDisplayMedia` for pages, injected at document start. Android's WebView has none.
 *
 * Native sends the screen as H.264 access units over the `mdxScreen` bridge; this script decodes them with
 * WebCodecs, paints the newest frame to a canvas at most 15 times a second, and hands the page the canvas's
 * `captureStream()`. The page's own `track.stop()` ends the share, and a native stop calls the real `stop()`
 * and fires `ended` / `inactive` so meeting apps drop the screen tile.
 *
 * Wire format (page <- native): strings `opened:W:H`, `config:CODEC`, `denied:CODE`, `ended:CODE`, `stop`;
 * binary frames `[1 = key | 0 = delta][Annex-B access unit]`. (page -> native): `request`, `stop`, `stats:FPS:W:H`.
 */
object ScreenShareShim {
    const val BRIDGE = "mdxScreen"

    val SCRIPT: String = """
(function () {
  if (window.__mdxScreenShim || !navigator.mediaDevices) return;
  window.__mdxScreenShim = true;
  var FPS = 15, FRAME_US = Math.round(1e6 / FPS);
  var REASON = {0: 'Permission denied by the user', 1: 'MackDex does not trust this browser',
    2: 'Screen sharing is switched off in MackDex settings', 3: 'The MackDex screen helper is unavailable',
    4: 'Another screen share is already open', 5: 'MackDex rejected the request', 9: 'MackDex is not available'};
  var S = null, pending = null;

  function err(name, msg) { try { return new DOMException(msg, name); } catch (e) { var x = new Error(msg); x.name = name; return x; } }
  function bridge() { return window.$BRIDGE; }
  function send(m) { try { bridge().postMessage(m); } catch (e) {} }
  function dbg(m) { send('log:' + m); }

  function newDecoder(s) {
    return new VideoDecoder({
      output: function (f) { s.decoded++; if (s.latest) s.latest.close(); s.latest = f; },
      error: function (e) {
        dbg('decoder error ' + (e && e.message));
        // Corrupt data (for example the cut-off frame when screenrecord restarts): rebuild and wait for a key frame.
        s.needKey = true; s.decoder = null;
        if (!s.done && s.codec) configure(s, s.codec, true);
      }
    });
  }

  function configure(s, codec, force) {
    if (!s.decoder) s.decoder = newDecoder(s);
    if (!force && s.codec === codec && s.decoder.state === 'configured') { s.needKey = true; return; }
    s.codec = codec;
    try { s.decoder.configure({ codec: codec, optimizeForLatency: true }); s.needKey = true; }
    catch (e) { dbg('configure failed ' + codec + ' ' + e); finish(s, true); }
  }

  function onFrame(buf) {
    var s = S;
    if (!s || !s.decoder || s.decoder.state !== 'configured') return;
    var v = new Uint8Array(buf), key = v[0] === 1;
    if (s.needKey && !key) return;
    if (s.decoder.decodeQueueSize > 6 && !key) return;
    try {
      s.decoder.decode(new EncodedVideoChunk({ type: key ? 'key' : 'delta', timestamp: s.ts, data: v.subarray(1) }));
      s.ts += FRAME_US;
      if (key) s.needKey = false;
    } catch (e) { dbg('decode threw ' + e); s.needKey = true; }
  }

  function draw(s) {
   try {
    var f = s.latest;
    if (f) {
      var w = f.displayWidth, h = f.displayHeight;
      if (w && (s.canvas.width !== w || s.canvas.height !== h)) { s.canvas.width = w; s.canvas.height = h; }
      s.ctx.drawImage(f, 0, 0, s.canvas.width, s.canvas.height);
    }
    var now = performance.now();
    if (now - s.lastStat > 2000) {
      send('stats:' + (s.decoded * 1000 / (now - s.lastStat)).toFixed(1) + ':' + s.canvas.width + ':' + s.canvas.height);
      s.decoded = 0; s.lastStat = now;
    }
   } catch (e) { dbg('draw threw ' + e); }
  }

  function finish(s, notifyNative) {
    if (!s || s.done) return;
    s.done = true;
    clearInterval(s.timer);
    try { if (s.decoder) s.decoder.close(); } catch (e) {}
    if (s.latest) { try { s.latest.close(); } catch (e) {} s.latest = null; }
    if (notifyNative) send('stop');
    try { s.realStop(); } catch (e) {}
    try { s.track.dispatchEvent(new Event('ended')); } catch (e) {}
    try { s.stream.dispatchEvent(new Event('inactive')); } catch (e) {}
    if (S === s) S = null;
  }

  function start(w, h) {
    if (!pending) { send('stop'); return; }
    var s = { canvas: document.createElement('canvas'), latest: null, decoder: null, codec: null, needKey: true,
              decoded: 0, ts: 0, done: false, lastStat: performance.now() };
    s.canvas.width = w || 1280; s.canvas.height = h || 800;
    s.ctx = s.canvas.getContext('2d', { alpha: false });
    s.ctx.fillStyle = '#000'; s.ctx.fillRect(0, 0, s.canvas.width, s.canvas.height);
    s.stream = s.canvas.captureStream(FPS);
    s.track = s.stream.getVideoTracks()[0];
    s.realStop = s.track.stop.bind(s.track);
    var realSettings = s.track.getSettings.bind(s.track);
    s.track.stop = function () { finish(s, true); };
    s.track.getSettings = function () { var o = realSettings(); o.displaySurface = 'monitor'; return o; };
    s.timer = setInterval(function () { draw(s); }, Math.round(1000 / FPS));
    S = s;
    var p = pending; pending = null; p.resolve(s.stream);
  }

  function onNative(ev) {
    var d = ev.data;
    if (typeof d === 'string') {
      var p = d.split(':');
      if (p[0] === 'opened') start(+p[1], +p[2]);
      else if (p[0] === 'config') { dbg('config ' + p[1] + ' S=' + !!S); if (S) configure(S, p[1], false); }
      else if (p[0] === 'denied') {
        if (pending) { var c = +p[1]; var r = pending; pending = null; r.reject(err(c === 9 ? 'NotReadableError' : 'NotAllowedError', REASON[c] || 'Denied')); }
      }
      else if (p[0] === 'ended' || p[0] === 'stop') {
        if (pending) { var r2 = pending; pending = null; r2.reject(err('NotAllowedError', REASON[0])); }
        if (S) finish(S, false);
      }
    } else {
      if (d instanceof ArrayBuffer) onFrame(d); else if (d && d.buffer instanceof ArrayBuffer) onFrame(d.buffer);
    }
  }

  navigator.mediaDevices.getDisplayMedia = function () {
    return new Promise(function (resolve, reject) {
      if (typeof VideoDecoder === 'undefined' || !bridge()) { reject(err('NotSupportedError', 'Screen sharing is not available in this browser')); return; }
      if (pending || S) { reject(err('InvalidStateError', 'A screen share is already in progress')); return; }
      pending = { resolve: resolve, reject: reject };
      bridge().onmessage = onNative;
      send('request');
    });
  };
})();
"""
}
