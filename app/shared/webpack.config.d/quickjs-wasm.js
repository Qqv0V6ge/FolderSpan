// QuickJS is loaded in a module worker by plugin/src/webMain/resources.
config.module.rules.push({
    test: /emscripten-module\.wasm$/,
    type: "asset/resource"
});
