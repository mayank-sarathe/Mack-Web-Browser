package io.github.mackweb.browser.userscripts

import org.json.JSONArray
import org.json.JSONObject

/**
 * The document-start JavaScript of one userscript. It shares the page's world, so it is built to keep two things from the page: the
 * script's secret [token] and its `GM_*` functions. It cannot keep the script itself from the page: a function of the page that the
 * script calls can reach the script's function through `caller` and run it again, with its `GM_*` functions.
 *
 * - The token is written only inside a strict function nothing outside can reach; the script itself is a separate function beside it.
 * - Everything the glue calls is taken before any page script has run. Objects handed to `JSON.stringify` have no prototype.
 * - The script's function gets the `GM_*` functions from a one-shot getter, so reading its `arguments` later gives nothing.
 * - Answers come back as return values of the bridge (requests are polled), never as messages the page could listen to.
 */
object GmWrapper {
    private val API = listOf("GM_info", "GM_addStyle", "GM_getValue", "GM_setValue", "GM_deleteValue", "GM_listValues", "GM_setClipboard", "GM_openInTab", ScriptRules.XHR, "unsafeWindow")

    fun build(script: Userscript, bridge: String, token: String): String {
        val meta = script.meta
        val info = JSONObject().put("scriptHandler", "Mack").put("version", "1").put("script", JSONObject()
            .put("name", script.name).put("version", meta.version).put("description", meta.description).put("namespace", meta.namespace)
            .put("matches", JSONArray(script.matches)).put("includes", JSONArray(script.includes)).put("excludes", JSONArray(meta.excludes)).put("grant", JSONArray(script.grants)))
        val label = ScriptRules.label(script.name)
        val runAt = when (meta.runAt) { "document-start" -> "start"; "document-end", "document-body" -> "end"; else -> "idle" }
        val granted = (script.grants + listOf("GM_info", "GM_addStyle", "unsafeWindow")).filter { it in API }.joinToString(",") { "$it:1" }
        val code = (script.requires.map { it.code } + script.source).joinToString("\n;\n")
        val vars = API.joinToString(",") { "$it=__mk.$it" }
        return GLUE
            .replace("__BRIDGE__", quote(bridge)).replace("__TOKEN__", quote(token)).replace("__INFO__", quote(info.toString()))
            .replace("__RUNAT__", quote(runAt)).replace("__LABEL__", quote(label)).replace("__GRANTED__", "{$granted}") +
            // Last, so that nothing in the script is read as a placeholder. `take` must be called before any code of the script.
            "(function(__take){var __mk=__take(),$vars;__take=__mk=void 0;\n(function(){\n$code\n})();\n});"
    }

    private fun quote(s: String): String = JSONObject.quote(s).replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")

    private val GLUE = """
;(function(main){'use strict';
if(window.top!==window)return;
var bridge=window[__BRIDGE__];if(!bridge)return;
var call=bridge.c.bind(bridge),TOKEN=__TOKEN__,href=window.location.href;
if(call(TOKEN,'runs',href,'')!=='1')return;
var apply=Reflect.apply,S=String,N=Number,J=JSON,parse=J.parse,str=J.stringify,create=Object.create,keys=Object.keys,own=Object.prototype.hasOwnProperty,isArr=Array.isArray,finite=Number.isFinite;
var doc=document,later=window.setTimeout.bind(window),onWin=window.addEventListener.bind(window),onDoc=doc.addEventListener.bind(doc),element=doc.createElement.bind(doc),log=console.error.bind(console);
function has(o,k){return o!==null&&(typeof o==='object'||typeof o==='function')&&apply(own,o,[k])}
function enc(v,d){
if(d>20)throw new RangeError('value is nested too deeply');
if(v===null)return 'null';var t=typeof v;
if(t==='string')return str(v);if(t==='number')return finite(v)?''+v:'null';if(t==='boolean')return v?'true':'false';if(t!=='object')return 'null';
var out='',i,k;
if(isArr(v)){for(i=0;i<v.length;i++)out+=(i?',':'')+enc(v[i],d+1);return '['+out+']'}
k=keys(v);for(i=0;i<k.length;i++)out+=(i?',':'')+str(k[i])+':'+enc(v[k[i]],d+1);return '{'+out+'}'}
function addStyle(css){
var s=element('style');s.textContent=S(css);
function put(){var at=doc.head||doc.documentElement;if(at)at.appendChild(s);return !!at}
if(!put())onDoc('DOMContentLoaded',put,true);return s}
function getValue(key,fallback){var r=call(TOKEN,'get',S(key),'');return r===''?fallback:parse(r)}
function setValue(key,value){if(value===void 0)call(TOKEN,'delete',S(key),'');else call(TOKEN,'set',S(key),enc(value,0))}
function deleteValue(key){call(TOKEN,'delete',S(key),'')}
function listValues(){return parse(call(TOKEN,'keys','','')||'[]')}
function setClipboard(text){call(TOKEN,'clip',S(text),'')}
function openInTab(url,options){var back=options===true||(has(options,'active')&&!options.active);call(TOKEN,'open',S(url),back?'':'1')}
function fire(details,name,answer){if(has(details,name)){var f=details[name];if(typeof f==='function'){try{apply(f,details,[answer])}catch(e){log(e)}}}}
function request(details){
var req=create(null),names=['method','url','data','responseType'],i;
for(i=0;i<names.length;i++)if(has(details,names[i])&&details[names[i]]!==null&&details[names[i]]!==void 0)req[names[i]]=S(details[names[i]]);
if(has(details,'timeout'))req.timeout=N(details.timeout)||0;
if(has(details,'headers')&&details.headers){var from=details.headers,to=create(null),k=keys(from);for(i=0;i<k.length;i++)to[k[i]]=S(from[k[i]]);req.headers=to}
var id=call(TOKEN,'xhr',str(req),''),wait=20,over=false;
function poll(){
if(over)return;
var r=call(TOKEN,'poll',id,'');
if(r===''){later(poll,wait);if(wait<500)wait*=2;return}
over=true;var a=parse(r);
if(a.kind==='load'&&req.responseType==='json'){try{a.response=parse(a.responseText)}catch(e){a.response=null}}
else if(a.kind==='load')a.response=a.responseText;
fire(details,'onreadystatechange',a);fire(details,'on'+a.kind,a);fire(details,'onloadend',a)}
later(poll,0);
return {abort:function(){if(over)return;over=true;call(TOKEN,'abort',id,'');fire(details,'onabort',{readyState:4,status:0})}}}
var granted=__GRANTED__,all={GM_info:parse(__INFO__),GM_addStyle:addStyle,GM_getValue:getValue,GM_setValue:setValue,GM_deleteValue:deleteValue,GM_listValues:listValues,GM_setClipboard:setClipboard,GM_openInTab:openInTab,GM_xmlhttpRequest:request,unsafeWindow:window};
var api=create(null),names=keys(all),i;
for(i=0;i<names.length;i++)api[names[i]]=has(granted,names[i])?all[names[i]]:void 0;
var taken=false,ran=false;
function take(){if(taken)return void 0;taken=true;return api}
function go(){if(ran)return;ran=true;try{apply(main,window,[take])}catch(e){log('userscript "'+__LABEL__+'" failed',e)}}
var at=__RUNAT__;
if(at==='start')go();
else if(at==='end')onDoc('DOMContentLoaded',go,true);
else onWin('load',function(){later(go,0)},true);
})
""".trimIndent()
}
