// Runs the Bergamot engine. This file is appended to bergamot-translator.js (which defines loadBergamot) in a worker.
// The engine calls follow Firefox's translations-engine.worker.js (Mozilla Public License 2.0).
/* global loadBergamot */
"use strict";

const ALIGNMENT = { model: 256, lex: 64, vocab: 64, srcvocab: 64, trgvocab: 64 };

let bergamot = null;
let service = null;
const models = new Map();
let waiting = [];

self.onmessage = event => {
  if (event.data.type === "init") return init(event.data.wasm);
  if (waiting) return waiting.push(event.data);
  handle(event.data);
};

function init(wasm) {
  const engine = loadBergamot({
    INITIAL_MEMORY: 41943040,
    print: () => {},
    printErr: () => {},
    onAbort: () => postMessage({ type: "failed", reason: "the engine stopped" }),
    onRuntimeInitialized: async () => {
      await null;
      bergamot = engine;
      service = new bergamot.BlockingService({ cacheSize: 0 });
      const held = waiting;
      waiting = null;
      postMessage({ type: "ready" });
      held.forEach(handle);
    },
    wasmBinary: wasm,
  });
}

function handle(message) {
  if (message.type === "load") {
    try {
      models.set(message.key, build(message));
      postMessage({ type: "loaded", key: message.key });
    } catch (error) {
      postMessage({ type: "failed", reason: String(error && error.message || error) });
    }
  } else if (message.type === "translate") {
    let text = null;
    try {
      text = translate(message.keys, message.text);
    } catch (error) {
      console.error(error);
    }
    postMessage({ type: "result", id: message.id, text });
  }
}

function build({ from, to, files }) {
  const memory = {};
  for (const [kind, buffer] of Object.entries(files)) {
    if (!ALIGNMENT[kind]) throw new Error(`unknown model file: ${kind}`);
    memory[kind] = new bergamot.AlignedMemory(buffer.byteLength, ALIGNMENT[kind]);
    memory[kind].getByteArrayView().set(new Uint8Array(buffer));
  }
  const vocabularies = new bergamot.AlignedMemoryList();
  if (memory.vocab) vocabularies.push_back(memory.vocab);
  else {
    vocabularies.push_back(memory.srcvocab);
    vocabularies.push_back(memory.trgvocab);
  }
  const config = {
    "beam-size": "1",
    normalize: "1.0",
    "word-penalty": "0",
    "max-length-break": "128",
    "mini-batch-words": "1024",
    workspace: "128",
    "max-length-factor": "2.0",
    "skip-cost": "true",
    "cpu-threads": "0",
    quiet: "true",
    "quiet-translation": "true",
    "gemm-precision": "int8shiftAlphaAll",
    alignment: "soft",
  };
  const indent = "            ";
  const yaml = "\n" + Object.entries(config).map(([k, v]) => `${indent}${k}: ${v}\n`).join("") + indent;
  return new bergamot.TranslationModel(from, to, yaml, memory.model, memory.lex, vocabularies, null);
}

// One model, or two through English.
function translate(keys, source) {
  const text = source.replaceAll("\u00AD", "");
  const chosen = keys.map(key => models.get(key));
  if (!text.trim() || chosen.some(model => !model)) return null;
  const messages = new bergamot.VectorString();
  const options = new bergamot.VectorResponseOptions();
  let responses = null;
  try {
    messages.push_back(text);
    options.push_back({ qualityScores: false, alignment: true, html: false });
    responses = chosen.length === 2
      ? service.translateViaPivoting(chosen[0], chosen[1], messages, options)
      : service.translate(chosen[0], messages, options);
    return responses.get(0).getTranslatedText();
  } finally {
    messages.delete();
    options.delete();
    if (responses) responses.delete();
  }
}
