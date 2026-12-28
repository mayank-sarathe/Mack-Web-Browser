// Carries messages between the app (a message port handed over once) and the translation worker.
// The worker is built from a blob, so everything it needs is fetched here, by the page the app serves.
"use strict";

let port = null;
let worker = null;
let queue = Promise.resolve();

async function fetchBytes(url, type) {
  const response = await fetch(url, { cache: "no-store" });
  if (!response.ok) throw new Error(`${url}: ${response.status}`);
  return type === "text" ? response.text() : response.arrayBuffer();
}

async function start() {
  const [engine, code, wasm] = await Promise.all([
    fetchBytes("bergamot-translator.js", "text"),
    fetchBytes("worker.js", "text"),
    fetchBytes("bergamot-translator.wasm"),
  ]);
  worker = new Worker(URL.createObjectURL(new Blob([engine, "\n", code], { type: "text/javascript" })));
  worker.onmessage = event => port.postMessage(JSON.stringify(event.data));
  worker.onerror = event => port.postMessage(JSON.stringify({ type: "failed", reason: String(event.message) }));
  worker.postMessage({ type: "init", wasm }, [wasm]);
}

async function send(message) {
  if (message.type !== "load") return worker.postMessage(message);
  const files = {};
  for (const [kind, url] of Object.entries(message.files)) files[kind] = await fetchBytes(url);
  worker.postMessage({ ...message, files }, Object.values(files));
}

function fail(error) {
  port.postMessage(JSON.stringify({ type: "failed", reason: String(error) }));
}

window.addEventListener("message", event => {
  if (port || event.data !== "port" || !event.ports[0]) return;
  port = event.ports[0];
  queue = start().catch(fail);
  port.onmessage = received => {
    queue = queue.then(() => send(JSON.parse(received.data))).catch(fail);
  };
});
