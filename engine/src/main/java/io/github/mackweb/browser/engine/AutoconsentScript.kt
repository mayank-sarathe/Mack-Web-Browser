package io.github.mackweb.browser.engine

/**
 * DuckDuckGo's autoconsent, which answers cookie banners by refusing them. Its content script was written for a browser extension,
 * so it is wrapped here with the few `chrome.runtime` calls it makes, answered inside the page: nothing is sent to Mack or anywhere
 * else. It runs in the top page only (banners inside another site's frame are missed), once per document.
 */
object AutoconsentScript {
    const val SCRIPT_ASSET = "autoconsent/content.js"
    const val RULES_ASSET = "autoconsent/rules.json"

    /** Refuse, hide the banners that have no button to press, and never guess at a popup no rule names. */
    const val CONFIG = "{\"enabled\":true,\"autoAction\":\"optOut\",\"enablePrehide\":false,\"enableCosmeticRules\":true," +
        "\"isMainWorld\":true,\"enableHeuristicDetection\":false,\"heuristicMode\":\"off\",\"enablePopupMutationObserver\":false," +
        "\"logs\":{\"lifecycle\":false,\"rulesteps\":false,\"detectionsteps\":false,\"evals\":false,\"errors\":false,\"messages\":false,\"waits\":false}}"

    /** [bundle] is the library's content script and [rules] its compact rule set, both as shipped. */
    fun wrap(bundle: String, rules: String): String = buildString(bundle.length + rules.length + 800) {
        append("(function(){if(window.top!==window||window.__mdxAc||!/^https?:$/.test(location.protocol))return;window.__mdxAc=1;")
        append("var listener,chrome={runtime:{sendMessage:function(m){if(m&&m.type==='init')setTimeout(function(){")
        append("listener&&listener({type:'initResp',config:").append(CONFIG).append(",rules:{autoconsent:[],compact:").append(rules).append("}})},0);")
        append("return Promise.resolve()},onMessage:{addListener:function(f){listener=f}},connect:function(){}}};\n")
        append(bundle).append("\n})()")
    }
}
