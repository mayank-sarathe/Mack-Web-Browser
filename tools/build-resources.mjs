// Builds shields/src/main/assets/filters/resources.json (adblock-rust Resource list) from a checkout of
// gorhill/uBlock (GPL-3.0): `node tools/build-resources.mjs <uBlock checkout> <out.json>`.
// Original glue written for Mack Web Browser; the scriptlet and redirect resource contents are uBlock Origin's.
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';

const [ubo, out] = process.argv.slice(2);
if (!ubo || !out) { console.error('usage: build-resources.mjs <uBlock checkout> <out.json>'); process.exit(2); }

const b64 = (b) => Buffer.from(b).toString('base64');
const resources = [];
const JS = { mime: 'application/javascript' };

// 1. Scriptlets (ES modules registering themselves in base.js).
const { builtinScriptlets } = await import(pathToFileURL(path.join(ubo, 'src/js/resources/scriptlets.js')));
for (const d of builtinScriptlets) {
  if (d.requiresTrust) continue;                     // trusted-* scriptlets are not usable by third-party lists
  const isFn = d.name.endsWith('.fn');
  const src = d.fn.toString();
  resources.push({
    name: d.name,
    aliases: d.aliases || [],
    kind: isFn ? { mime: 'fn/javascript' } : JS,
    content: b64(src),
    ...(d.dependencies && d.dependencies.length ? { dependencies: d.dependencies } : {}),
  });
}

// 2. Redirect resources (web accessible resources + their aliases).
const map = (await import(pathToFileURL(path.join(ubo, 'src/js/redirect-resources.js')))).default;
const MIME = { js: 'application/javascript', css: 'text/css', html: 'text/html', json: 'application/json', txt: 'text/plain',
  xml: 'text/xml', gif: 'image/gif', png: 'image/png', mp3: 'audio/mp3', mp4: 'video/mp4' };
for (const [name, props] of map) {
  if (builtinScriptlets.some((d) => d.name === name)) continue;
  const file = path.join(ubo, 'src/web_accessible_resources', name);
  if (!fs.existsSync(file)) continue;
  const mime = name === 'empty' ? 'text/plain' : MIME[name.split('.').pop()];
  if (!mime) continue;
  const alias = props.alias ? [].concat(props.alias) : [];
  resources.push({ name, aliases: alias, kind: { mime }, content: b64(fs.readFileSync(file)) });
}

fs.writeFileSync(out, JSON.stringify(resources));
console.log(`${resources.length} resources, ${fs.statSync(out).size} bytes`);
