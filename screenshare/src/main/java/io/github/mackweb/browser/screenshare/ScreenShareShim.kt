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
  var REASON = {0: 'Permission denied by the user', 4: 'Another screen share is already open', 9: 'This device cannot capture the screen'};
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

  // Share of the picture that is not black, from a 16x16 thumbnail: tells an empty capture from a working one.
  function lit(s) {
    try {
      var c = document.createElement('canvas'); c.width = c.height = 16;
      var x = c.getContext('2d', { willReadFrequently: true }); x.drawImage(s.canvas, 0, 0, 16, 16);
      var d = x.getImageData(0, 0, 16, 16).data, n = 0;
      for (var i = 0; i < d.length; i += 4) if (d[i] + d[i + 1] + d[i + 2] > 24) n++;
      return Math.round(n * 100 / 256);
    } catch (e) { return -1; }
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
      send('stats:' + (s.decoded * 1000 / (now - s.lastStat)).toFixed(1) + ':' + s.canvas.width + ':' + s.canvas.height + ':lit ' + lit(s) + '%');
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
    if (notifyNative && !s.retired) send('stop');
    try { s.realStop(); } catch (e) {}
    s.clones.forEach(function (c) { try { MediaStreamTrack.prototype.stop.call(c); } catch (e) {} });
    try { s.track.dispatchEvent(new Event('ended')); } catch (e) {}
    try { s.stream.dispatchEvent(new Event('inactive')); } catch (e) {}
    if (S === s) S = null;
  }

  // Makes a canvas track answer like a screen track, and logs what the page does with it (method names and error names only).
  function dress(s, t) {
    var realSettings = t.getSettings.bind(t), realApply = t.applyConstraints.bind(t), realClone = t.clone.bind(t), realStop = t.stop.bind(t);
    t.__mdxShare = s;
    try { t.contentHint = 'detail'; } catch (e) {} // a screen: senders should keep it sharp rather than shrink it
    t.stop = function () { dbg('page called stop'); finish(s, true); };
    t.getSettings = function () {
      var o = realSettings(); o.displaySurface = 'monitor'; o.logicalSurface = true; o.cursor = 'always'; return o;
    };
    t.applyConstraints = function (c) {
      dbg('applyConstraints ' + Object.keys(c || {}).join(','));
      return realApply(c).catch(function (e) { dbg('applyConstraints refused ' + e.name + ', ignored'); });
    };
    t.clone = function () {
      dbg('page cloned the track');
      var copy = realClone(); dress(s, copy);
      copy.stop = function () { realStop.call(copy); };
      s.clones.push(copy); return copy;
    };
    try { Object.defineProperty(t, 'label', { configurable: true, get: function () { return 'screen:0:0'; } }); } catch (e) {}
  }

  // A page can stop a track without calling the property set above (MediaStreamTrack.prototype.stop.call): the capture must end then too.
  setInterval(function () { if (S && !S.done && S.track && S.track.readyState === 'ended') { dbg('track ended by the page'); finish(S, true); } }, 500);

  // A newer share took over ("present something else"). The old track stays live briefly so the page can swap it out itself.
  function retire(s) {
    s.retired = true;
    clearInterval(s.timer);
    try { if (s.decoder) s.decoder.close(); } catch (e) {}
    s.decoder = null;
    setTimeout(function () { finish(s, false); }, 3000);
  }

  function start(w, h) {
    if (!pending) { send('stop'); return; }
    var s = { canvas: document.createElement('canvas'), latest: null, decoder: null, codec: null, needKey: true,
              decoded: 0, ts: 0, done: false, clones: [], lastStat: performance.now() };
    s.canvas.width = w || 1280; s.canvas.height = h || 800;
    s.ctx = s.canvas.getContext('2d', { alpha: false });
    s.ctx.fillStyle = '#000'; s.ctx.fillRect(0, 0, s.canvas.width, s.canvas.height);
    s.stream = s.canvas.captureStream(FPS);
    s.track = s.stream.getVideoTracks()[0];
    s.realStop = s.track.stop.bind(s.track);
    dress(s, s.track);
    s.timer = setInterval(function () { draw(s); }, Math.round(1000 / FPS));
    if (S) retire(S);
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

  // Diagnostics while a share is live: which step of sending it the page finds failing.
  if (window.RTCRtpSender) ['replaceTrack', 'setParameters'].forEach(function (name) {
    var real = RTCRtpSender.prototype[name];
    if (!real) return;
    RTCRtpSender.prototype[name] = function () {
      var p = real.apply(this, arguments);
      if (S) p.catch(function (e) { dbg(name + ' failed ' + e.name + ' ' + String(e.message).slice(0, 80)); });
      return p;
    };
  });

  navigator.mediaDevices.getDisplayMedia = function (options) {
    dbg('getDisplayMedia ' + Object.keys(options || {}).join(','));
    return new Promise(function (resolve, reject) {
      if (typeof VideoDecoder === 'undefined' || !bridge()) { reject(err('NotSupportedError', 'Screen sharing is not available in this browser')); return; }
      if (pending) { reject(err('InvalidStateError', 'A screen share is already in progress')); return; }
      pending = { resolve: resolve, reject: reject };
      bridge().onmessage = onNative;
      send('request');
    });
  };
})();
"""
}
