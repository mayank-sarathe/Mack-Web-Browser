package io.github.mackweb.browser.screenshare

/**
 * Android's WebView answers `navigator.permissions.query` for camera and microphone with "denied" even though asking would
 * show the browser's prompt. Sites that check first (Microsoft Teams) then never ask. This reports "prompt" until the page has
 * actually asked, then what came of it. It grants nothing: the browser's own prompt still decides every request.
 *
 * It also tells native which kinds are being captured (`live:camera:mic`), so the call can go on behind other apps.
 */
object MediaPermissionShim {
    val SCRIPT: String = """
(function () {
  if (window.__mdxPerms || !navigator.permissions || !navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) return;
  window.__mdxPerms = true;
  var status = {};
  ['camera', 'microphone'].forEach(function (name) {
    var t = new EventTarget(), state = 'prompt';
    Object.defineProperty(t, 'name', { get: function () { return name; } });
    Object.defineProperty(t, 'state', { get: function () { return state; } });
    t.onchange = null;
    t.set = function (next) {
      if (next === state) return;
      state = next;
      var e = new Event('change'); t.dispatchEvent(e);
      if (typeof t.onchange === 'function') t.onchange(e);
    };
    status[name] = t;
  });
  var query = navigator.permissions.query.bind(navigator.permissions);
  navigator.permissions.query = function (d) {
    if (d && status.hasOwnProperty(d.name)) return Promise.resolve(status[d.name]);
    return query(d);
  };
  var media = navigator.mediaDevices, ask = media.getUserMedia.bind(media);
  var live = [], last = '0:0';
  function report() {
    live = live.filter(function (t) { return t.readyState !== 'ended'; });
    function any(k) { return live.some(function (t) { return t.kind === k; }) ? 1 : 0; }
    var now = any('video') + ':' + any('audio');
    if (now === last) return;
    last = now;
    try { window.mdxScreen.postMessage('live:' + now); } catch (e) {}
  }
  function watch(t) {
    // Native only hears the top page: a same-site frame hands its tracks up, so the call still counts.
    if (window.top !== window) { try { if (window.top.__mdxWatch) { window.top.__mdxWatch(t); return; } } catch (e) {} }
    live.push(t);
    var clone = t.clone.bind(t);
    t.clone = function () { var c = clone(); watch(c); return c; };
  }
  setInterval(report, 1000); // track.stop() fires no event
  window.__mdxWatch = function (t) { watch(t); report(); };
  media.getUserMedia = function (c) {
    function mark(s) { if (c && c.video) status.camera.set(s); if (c && c.audio) status.microphone.set(s); }
    return ask(c).then(function (stream) { mark('granted'); if (stream && stream.getTracks) { stream.getTracks().forEach(watch); report(); } return stream; },
      function (e) { if (e && e.name === 'NotAllowedError' && !(c && c.video && c.audio)) mark('denied'); throw e; });
  };
})();
"""
}
