"use strict";

const fs = require("fs");
const path = require("path");
const vm = require("vm");

const workerDirectory = path.resolve(
  __dirname,
  "../core/src/commonMain/composeResources/files/share-file/static/workers"
);
const messages = [];
const acknowledgedOutputIds = new Set();

global.self = global;
global.I18N = {
  worker: {
    zipModuleUnavailable: (message) => String(message || "unavailable"),
    zipFailed: "zip failed"
  },
  common: { canceled: "canceled" }
};
global.module = { exports: {} };
global.exports = global.module.exports;
global.importScripts = (...sources) => {
  for (const source of sources) {
    if (source.endsWith("i18n.js")) continue;
    const scriptPath = path.join(workerDirectory, "fflate.min.js");
    vm.runInThisContext(fs.readFileSync(scriptPath, "utf8"), { filename: scriptPath });
  }
};
global.postMessage = (message) => messages.push(message);

const workerPath = path.join(workerDirectory, "folder-zip-worker.js");
vm.runInThisContext(fs.readFileSync(workerPath, "utf8"), { filename: workerPath });

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

function send(data) {
  global.onmessage({ data });
}

function acknowledgeExactlyOneOutput(key) {
  const outstanding = messages.filter((item) =>
    item.type === "FOLDER_ZIP_CHUNK" &&
    item.key === key &&
    !acknowledgedOutputIds.has(item.outputId)
  );
  assert(outstanding.length === 1, "worker must expose exactly one unacknowledged output");
  const output = outstanding[0];
  acknowledgedOutputIds.add(output.outputId);
  send({ type: "FOLDER_ZIP_CHUNK_ACK", key, outputId: output.outputId });
}

function hasMessage(type, key, predicate = () => true) {
  return messages.some((item) => item.type === type && item.key === key && predicate(item));
}

const normalKey = "backpressure-normal";
send({ type: "INIT_FOLDER_TASK", key: normalKey, rootPrefix: "root", fileCount: 1 });
send({
  type: "BEGIN_FILE_ENTRY",
  key: normalKey,
  relativePath: "file.bin",
  filePath: "file.bin",
  messageId: 1
});
const chunkStart = messages.length;
const input = new Uint8Array(256 * 1024);
input.fill(7);
send({
  type: "FOLDER_FILE_CHUNK",
  key: normalKey,
  filePath: "file.bin",
  chunk: input.buffer,
  isLast: true,
  messageId: 2
});
assert(
  messages.slice(chunkStart).some((item) => item.type === "FOLDER_ZIP_CHUNK"),
  "worker did not emit ZIP output"
);
assert(
  !hasMessage("FOLDER_INPUT_ACK", normalKey, (item) => item.messageId === 2),
  "input was acknowledged before disk credit"
);
for (
  let guard = 0;
  guard < 32 && !hasMessage("FOLDER_INPUT_ACK", normalKey, (item) => item.messageId === 2);
  guard += 1
) {
  acknowledgeExactlyOneOutput(normalKey);
}
assert(
  hasMessage("FOLDER_INPUT_ACK", normalKey, (item) => item.messageId === 2),
  "input was not acknowledged after all output reached disk"
);

send({ type: "FINALIZE_FOLDER_TASK", key: normalKey });
for (let guard = 0; guard < 32 && !hasMessage("FOLDER_ZIP_DONE", normalKey); guard += 1) {
  acknowledgeExactlyOneOutput(normalKey);
}
assert(
  hasMessage("FOLDER_ZIP_DONE", normalKey),
  "worker did not finish after final output acknowledgement"
);

const overflowKey = "backpressure-overflow";
send({ type: "INIT_FOLDER_TASK", key: overflowKey, rootPrefix: "root", fileCount: 1 });
send({
  type: "BEGIN_FILE_ENTRY",
  key: overflowKey,
  relativePath: "large.bin",
  filePath: "large.bin",
  messageId: 1
});
send({
  type: "FOLDER_FILE_CHUNK",
  key: overflowKey,
  filePath: "large.bin",
  chunk: new Uint8Array(9 * 1024 * 1024).buffer,
  isLast: true,
  messageId: 2
});
assert(
  hasMessage(
    "FOLDER_ZIP_ERROR",
    overflowKey,
    (item) => String(item.message || "").includes("pending byte budget")
  ),
  "worker did not reject output above the pending byte budget"
);

console.log(JSON.stringify({
  ok: true,
  normalZipChunks: messages.filter((item) =>
    item.type === "FOLDER_ZIP_CHUNK" && item.key === normalKey
  ).length,
  inputAcknowledgements: messages.filter((item) =>
    item.type === "FOLDER_INPUT_ACK" && item.key === normalKey
  ).length,
  overflowRejected: true
}));
