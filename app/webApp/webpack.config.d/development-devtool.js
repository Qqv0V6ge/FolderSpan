// Kotlin omits devtool when sourceMaps is off. Webpack otherwise defaults to
// eval in development, wrapping every module in a second JS source string.
if (config.mode === "development" && config.devtool === undefined) {
    config.devtool = false;
}
