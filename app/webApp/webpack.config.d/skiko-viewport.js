const viewportPath = require('node:path');
const viewportFs = require('node:fs');
const viewportResources = viewportPath.join(__dirname, 'kotlin');

if (viewportFs.existsSync(viewportPath.join(viewportResources, 'folderspan-plugin-engine.worker.mjs'))) {
    // Register the locked Skiko symbols before Main, in Compose's own native heap.
    config.entry.main.unshift(viewportPath.join(viewportResources, 'js-skiko-reexport-symbols.mjs'));
}
