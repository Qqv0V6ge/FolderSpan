// The plugin build links Kotlin/JS as a single 100 MiB module. Terser's
// compression passes on that entry exceed the release worker's 8 GiB heap.
if (config.mode === 'production' &&
    config.entry?.main?.some(file => file.endsWith('.js')) &&
    require('node:fs').existsSync(require('node:path').join(__dirname, 'kotlin', 'folderspan-plugin-engine.worker.mjs'))) {
    const MinimizerPlugin = require('minimizer-webpack-plugin');
    config.optimization = {
        ...config.optimization,
        minimizer: [
            new MinimizerPlugin({
                test: /^webApp\.js$/,
                minify: MinimizerPlugin.esbuildMinify,
                minimizerOptions: {minify: true, legalComments: 'inline'}
            }),
            new MinimizerPlugin({exclude: /^webApp\.js$/})
        ]
    };
}
