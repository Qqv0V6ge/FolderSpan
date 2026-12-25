config.module.rules.push({
    test: /emscripten-module\.wasm$/,
    type: "asset/resource"
});

if (require('node:fs').existsSync(require('node:path').join(__dirname, 'kotlin', 'folderspan-plugin-engine.worker.mjs'))) {
    require("../../../../plugin/webpack-worker-resources.cjs")(config);
}
