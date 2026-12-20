const skikoTestRuntime = require('path').resolve(config.basePath, 'kotlin/skiko-test-runtime.mjs');
// Pixel comparisons cover every native variant and need more than Mocha's 2s default.
config.client.mocha = {...(config.client.mocha || {}), timeout: 120000};
// Synchronous Skiko pixel comparisons can block Socket.IO's default 5s heartbeat.
config.pingTimeout = 30000;
if (require('fs').existsSync(skikoTestRuntime)) {
    config.files.unshift(skikoTestRuntime);
    config.preprocessors[skikoTestRuntime] = ['webpack'];
}
