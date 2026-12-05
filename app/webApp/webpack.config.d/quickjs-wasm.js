config.module.rules.push({
    test: /emscripten-module\.wasm$/,
    type: "asset/resource"
});

require("../../../../plugin/webpack-worker-resources.cjs")(config);
