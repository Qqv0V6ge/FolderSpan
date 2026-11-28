const viewportPath = require('node:path');
const viewportFs = require('node:fs');
const viewportResources = viewportPath.join(__dirname, 'kotlin');

if (viewportFs.existsSync(viewportPath.join(viewportResources, 'folderspan-plugin-engine.worker.mjs'))) {
    // The rebuilt Skiko uses the original Web symbol aliases. Bundle this before Main so
    // the aliases and Compose share the same Skiko module and native heap.
    config.entry.main.unshift(viewportPath.join(viewportResources, 'js-reexport-symbols.mjs'));
}
