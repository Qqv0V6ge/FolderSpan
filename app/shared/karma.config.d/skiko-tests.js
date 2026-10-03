const skikoTestRuntime = require('path').resolve(config.basePath, 'kotlin/skiko-test-runtime.mjs');
if (require('fs').existsSync(skikoTestRuntime)) {
    config.files.unshift(skikoTestRuntime);
    config.preprocessors[skikoTestRuntime] = ['webpack'];
    config.client.mocha = {...(config.client.mocha || {}), timeout: 10000};
}
