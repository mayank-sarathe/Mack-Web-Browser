package io.github.mackweb.browser.engine

/**
 * Sites that call getCurrentPosition/watchPosition without saying how exact the answer should be get the coarse network fix. For those,
 * ask for the best the device has (GPS/fused, fresh). A page that sets `enableHighAccuracy` itself, true or false, is obeyed. The
 * values still come from the system untouched: full double precision.
 */
object GeoScript {
    const val JS = "try{var g=navigator.geolocation;if(g){var gc=g.getCurrentPosition.bind(g),wp=g.watchPosition.bind(g);var fix=function(o){var h=o?o.enableHighAccuracy:undefined;o=Object.assign({},o||{});o.enableHighAccuracy=h===undefined?true:h;if(o.maximumAge===undefined)o.maximumAge=0;if(!o.timeout)o.timeout=30000;return o};Object.defineProperty(g,'getCurrentPosition',{value:function(s,e,o){return gc(s,e,fix(o))},writable:true,configurable:true});Object.defineProperty(g,'watchPosition',{value:function(s,e,o){return wp(s,e,fix(o))},writable:true,configurable:true})}}catch(e){}"
}
