const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const path = require('node:path');
const {test} = require('node:test');
const {runInNewContext} = require('node:vm');

const snippet = readFileSync(path.join(__dirname, '../webpack.config.d/production-minify.js'), 'utf8');

function configure(mode, main, withPlugin) {
    const config = {mode, entry: {main}, optimization: {splitChunks: false}};
    runInNewContext(snippet, {
        config, __dirname,
        require(name) {
            if (name === 'node:fs') return {
                existsSync: file => withPlugin && file === path.join(__dirname, 'kotlin', 'folderspan-plugin-engine.worker.mjs')
            };
            if (name === 'minimizer-webpack-plugin') return class {
                static esbuildMinify = 'esbuild';
                constructor(options) { this.options = options; }
            };
            return require(name);
        }
    });
    return config.optimization;
}

test('only the large plugin JS entry uses esbuild and keeps legal comments', () => {
    const result = configure('production', ['viewport.mjs', 'app.js'], true);
    assert.equal(result.splitChunks, false);
    const [entry, other] = result.minimizer.map(plugin => plugin.options);
    assert.equal(entry.minify, 'esbuild');
    assert.equal(entry.minimizerOptions.minify, true);
    assert.equal(entry.minimizerOptions.legalComments, 'inline');
    assert.equal(entry.test.test('webApp.js'), true);
    assert.equal(other.exclude.test('webApp.js'), true);
    assert.equal(entry.test.test('webApp-123.js'), false);
    assert.equal(other.exclude.test('webApp-123.js'), false);
});

test('standard JS, Wasm, development and non-app entries retain Webpack defaults', () => {
    assert.equal(configure('production', ['app.js'], false).minimizer, undefined);
    assert.equal(configure('production', ['app.mjs'], true).minimizer, undefined);
    assert.equal(configure('development', ['app.js'], true).minimizer, undefined);
    assert.equal(configure('production', undefined, true).minimizer, undefined);
});
