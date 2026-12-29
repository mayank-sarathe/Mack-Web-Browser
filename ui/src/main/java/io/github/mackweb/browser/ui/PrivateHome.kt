package io.github.mackweb.browser.ui

/**
 * The new-tab page of a private tab, the same for both Start Page choices. It is self-contained: nothing from the network, no links, no
 * shortcuts and nothing of the profile. Its one script hands what is typed in the box to the browser, which reads it as the address bar does.
 */
object PrivateHome {
    /** [words] is [StartWords.block] and [wordsScript] is mack-words.js, which puts them into the page as text. */
    fun html(ui: PrivateUi, words: String = "{}", wordsScript: String = ""): String {
        fun hex(c: Int) = String.format("#%06x", c and 0xFFFFFF)
        return page(hex(ui.surface), hex(ui.onSurface), hex(ui.onSurfaceMute), hex(ui.surfaceAccent))
            .replace("<!--words-->", "<script type=\"application/json\" id=\"mw\">$words</script>\n<script>$wordsScript</script>")
    }

    private fun page(bg: String, ink: String, mute: String, accent: String) = """<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>New Tab</title>
<style>
  *{box-sizing:border-box;margin:0;padding:0}
  html{background:$bg;color:$ink;font:100%/1.5 system-ui,sans-serif;color-scheme:dark}
  body{min-height:100vh;display:flex;align-items:center;justify-content:center;padding:1.5rem 1rem}
  main{width:100%;max-width:560px;text-align:center}
  .em{width:4.5rem;height:4.5rem;border-radius:50%;margin:0 auto 1rem;display:flex;align-items:center;justify-content:center;background:rgba(255,255,255,.08);color:$accent}
  .em svg{width:2.5rem;height:2.5rem;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
  h1{font-size:1.5rem;line-height:1.25}
  .lead{color:$mute;margin-top:.25rem}
  form{display:flex;gap:.5rem;margin-top:1.25rem}
  input,button{font:inherit;min-height:3rem;border-radius:1.5rem;border:1px solid rgba(255,255,255,.24)}
  input{flex:1;min-width:0;padding:0 1.25rem;background:rgba(255,255,255,.07);color:$ink}
  input::placeholder{color:$mute}
  button{padding:0 1.25rem;background:$accent;border-color:$accent;color:$bg;font-weight:700}
  input:focus-visible,button:focus-visible{outline:2px solid $ink;outline-offset:2px}
  .cards{display:grid;gap:.75rem;margin-top:1.25rem;text-align:start}
  section{border:1px solid rgba(255,255,255,.14);border-radius:20px;padding:1rem}
  h2{font-size:1rem;margin-bottom:.25rem}
  section p,footer{color:$mute;font-size:.875rem}
  footer{margin-top:1.25rem}
  @media (min-width:600px){.cards{grid-template-columns:1fr 1fr}}
  @media (max-height:480px){body{padding:.75rem 1rem}.em{width:3rem;height:3rem;margin-bottom:.5rem}.em svg{width:1.75rem;height:1.75rem}h1{font-size:1.25rem}form,.cards,footer{margin-top:.75rem}section{padding:.75rem}}
</style></head>
<body><main>
  <div class="em" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M3 12c2-5 16-5 18 0 M7 14.5a2.5 2.5 0 1 0 0 .01 M17 14.5a2.5 2.5 0 1 0 0 .01 M9.5 14.5h5"/></svg></div>
  <h1>Private tab</h1>
  <p class="lead">Search or enter an address below, or use the address bar.</p>
  <form id="sf" role="search">
    <input id="q" type="text" inputmode="url" placeholder="Search or enter address" aria-label="Search or enter address" autocomplete="off" autocapitalize="none" autocorrect="off" spellcheck="false" enterkeyhint="go">
    <button type="submit">Go</button>
  </form>
  <div class="cards">
    <section><h2>Not saved</h2><p>Browsing history, page pictures, site icons and To-Do.</p></section>
    <section><h2>Still visible</h2><p>Websites, your network provider and your employer or school can see what you visit. Files you download and bookmarks you add stay on this device.</p></section>
  </div>
  <footer>Closing the last private tab clears its cookies and site data.</footer>
</main>
<!--words-->
<script>
  if (window._apply) { window._apply(document.body); document.title = window._t(document.title); }
  document.getElementById('sf').addEventListener('submit', function (e) {
    e.preventDefault();
    var q = document.getElementById('q').value.trim(), b = window.${PrefKeys.HOME_BRIDGE};
    if (q && b) b.postMessage('open:' + q);
  });
</script>
</body></html>"""
}
