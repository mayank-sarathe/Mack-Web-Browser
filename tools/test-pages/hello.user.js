// ==UserScript==
// @name         Mack test script
// @namespace    mack-web-browser-tests
// @version      1.0
// @description  Shows a small banner on example.com. For testing userscript install from a link.
// @match        https://example.com/*
// @grant        none
// ==/UserScript==
(function () {
  var b = document.createElement('div');
  b.textContent = 'Mack test userscript is running';
  b.style.cssText = 'position:fixed;left:0;right:0;bottom:0;padding:12px;background:#0047ab;color:#fff;text-align:center;font:16px sans-serif';
  document.body.appendChild(b);
})();
