const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const {test} = require('node:test');
const {runInNewContext} = require('node:vm');

const snippet = readFileSync(path.join(__dirname, '../webpack.config.d/quickjs-wasm.js'), 'utf8');

for (const withPlugin of [false, true]) {
    test('webpack registers worker resources only for a plugin build: ' + withPlugin, () => {
        const config = {module: {rules: []}};
        let loaded = 0;
        runInNewContext(snippet, {
            config, __dirname,
            require(id) {
                if (id === 'node:path') return path;
                if (id === 'node:fs') return {existsSync(file) {
                    assert.equal(file, path.join(__dirname, 'kotlin', 'folderspan-plugin-engine.worker.mjs'));
                    return withPlugin;
                }};
                assert.equal(id, '../../../../plugin/webpack-worker-resources.cjs');
                assert.ok(withPlugin);
                return target => {
                    assert.equal(target, config);
                    loaded++;
                };
            }
        });
        assert.equal(loaded, Number(withPlugin));
    });
}
