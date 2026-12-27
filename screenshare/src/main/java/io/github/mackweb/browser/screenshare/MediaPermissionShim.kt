package io.github.mackweb.browser.screenshare

/**
 * Android's WebView answers `navigator.permissions.query` for camera and microphone with "denied" even though asking would
 * show the browser's prompt. Sites that check first (Microsoft Teams) then never ask. This reports "prompt" until the page has
 * actually asked, then what came of it. It grants nothing: the browser's own prompt still decides every request.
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
  media.getUserMedia = function (c) {
    function mark(s) { if (c && c.video) status.camera.set(s); if (c && c.audio) status.microphone.set(s); }
    return ask(c).then(function (stream) { mark('granted'); return stream; },
      function (e) { if (e && e.name === 'NotAllowedError' && !(c && c.video && c.audio)) mark('denied'); throw e; });
  };
})();
"""
}
