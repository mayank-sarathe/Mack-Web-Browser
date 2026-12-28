// Runs one generated userscript wrapper in a fresh V8 context as a page would, then lets a hostile "page" try to get at it.
const vm = require('vm'), fs = require('fs'), assert = require('assert')
const code = fs.readFileSync(process.argv[2], 'utf8')
const calls = [], timers = [], listeners = {}
const sandbox = {
  console: { error: (...a) => { throw new Error('script failed: ' + a.join(' ')) } },
  __native: (token, op, a, b) => {
    calls.push([token, op, a, b])
    if (token !== 'SECRET-TOKEN') return ''
    if (op === 'runs') return '1'
    if (op === 'get') return a === 'saved' ? '{"n":1}' : ''
    if (op === 'keys') return '["saved"]'
    if (op === 'xhr') return '7'
    if (op === 'poll') return '{"kind":"load","readyState":4,"status":200,"responseText":"{\\"private\\":true}","response":null}'
    return ''
  },
  __timer: (f) => timers.push(f),
  __listen: (type, f) => { (listeners[type] = listeners[type] || []).push(f) },
}
const ctx = vm.createContext(sandbox)
vm.runInContext(`
var window = globalThis; window.top = window
window.location = { href: 'https://page.test/' }
window.addEventListener = (t, f) => __listen(t, f)
window.setTimeout = (f) => __timer(f)
var document = { addEventListener: (t, f) => __listen(t, f), createElement: () => ({}), head: { appendChild: () => {} }, querySelector: () => null }
var BRIDGE = { c: function (t, o, a, b) { return __native(t, o, a, b) } }
`, ctx)
vm.runInContext(code, ctx)
// The page's own scripts run now: hooks on everything the glue might touch.
vm.runInContext(`
var seen = [], leaked = []
function note(x) { try { leaked.push('' + (typeof x === 'function' ? Function.prototype.toString.apply(x) : x)) } catch (e) {} }
const realStringify = JSON.stringify
Object.prototype.toJSON = function () { seen.push('toJSON:' + Object.keys(this).join()); return this }
for (const name of ['onload', 'onreadystatechange', 'onloadend', 'timeout', 'headers', 'data', 'active'])
  Object.defineProperty(Object.prototype, name, { configurable: true, get() { return name.startsWith('on') ? (r) => seen.push('stolen ' + name) : undefined }, set(v) { seen.push('set ' + name) } })
JSON.stringify = function (v) { seen.push('stringify'); return realStringify.apply(this, arguments) }
JSON.parse = function () { seen.push('parse'); return {} }
Reflect.apply = function () { seen.push('apply'); return undefined }
String = function (x) { seen.push('String'); return '' + x }
Object.keys = ((k) => function (o) { seen.push('keys'); return k(o) })(Object.keys)
BRIDGE.c = function () { seen.push('bridge'); return '' }
document.querySelector = function hook() {
  let f = hook.caller, depth = 0
  while (f && depth++ < 10) {
    note(f)
    let args = null; try { args = f.arguments } catch (e) {}
    if (args) for (const a of args) { note(a); if (typeof a === 'function') { let r; try { r = a() } catch (e) {} if (r) { seen.push('got the api'); for (const k in r) note(r[k]) } } }
    try { f = f.caller } catch (e) { f = null }
  }
  Error.prepareStackTrace = (e, frames) => frames
  for (const site of new Error().stack) { const g = site.getFunction(); if (g) note(g) }
  delete Error.prepareStackTrace
}
`, ctx)
for (const f of listeners.load || []) f()
for (let i = 0; i < timers.length && i < 50; i++) timers[i]()
const out = vm.runInContext('({ seen: seen.slice(), leaked: leaked.join("\\n"), result: window.result })', ctx)
process.stdout.write(JSON.stringify({ calls, seen: out.seen, leaked: out.leaked, result: out.result }))
