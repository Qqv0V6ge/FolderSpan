if (!process.env.CHROME_BIN) {
    const fs = require('fs');
    const path = require('path');
    const cache = path.join(require('os').homedir(), '.cache', 'ms-playwright');
    const browser = fs.existsSync(cache) && fs.readdirSync(cache).filter(name => name.startsWith('chromium-')).sort().reverse()
        .map(name => path.join(cache, name, 'chrome-linux', 'chrome')).find(file => fs.existsSync(file));
    if (browser) process.env.CHROME_BIN = browser;
}
config.client = config.client || {};
// Match the real Runtime suite's cloud snapshot budget, including browser reporting overhead.
config.client.mocha = Object.assign({}, config.client.mocha, {
    timeout: process.env.FOLDERSPAN_STORAGE_CONTENT_RUNTIME_FIXTURE_URL ? 920000 : 60000,
});
config.failOnEmptyTestSuite = true;
config.browserNoActivityTimeout = process.env.FOLDERSPAN_STORAGE_CONTENT_RUNTIME_FIXTURE_URL ? 925000 : 65000;
