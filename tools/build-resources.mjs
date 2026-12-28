// Builds shields/src/main/assets/filters/resources.json (adblock-rust Resource list) from a checkout of
// gorhill/uBlock (GPL-3.0): `node tools/build-resources.mjs <uBlock checkout> <out.json>`.
// Original glue written for Mack Web Browser; the scriptlet and redirect resource contents are uBlock Origin's.
// When <out.json> is the bundled file, the checkout's commit is recorded in shields/filter-sources.json.
import { execFileSync } from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const [ubo, out] = process.argv.slice(2);
if (!ubo || !out) { console.error('usage: build-resources.mjs <uBlock checkout> <out.json>'); process.exit(2); }

// Asked before anything is written: a build whose source cannot be named is not made.
const git = (...a) => execFileSync('git', ['-C', ubo, ...a], { encoding: 'utf8' }).trim();
const commit = git('rev-parse', 'HEAD');
if (git('status', '--porcelain', '--untracked-files=no')) { console.error('the uBlock checkout has local changes'); process.exit(2); }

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
console.log(`${resources.length} resources, ${fs.statSync(out).size} bytes, from uBlock ${commit}`);
const tools = path.dirname(fileURLToPath(import.meta.url));
if (path.resolve(out) === path.resolve(tools, '../shields/src/main/assets/filters/resources.json'))
  execFileSync('python3', [path.join(tools, 'record-filter-sources.py'), '--ublock-commit', commit], { stdio: 'inherit' });
