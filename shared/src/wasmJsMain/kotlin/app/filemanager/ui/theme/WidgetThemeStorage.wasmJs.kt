package app.filemanager.ui.theme

actual object WidgetThemeStorage {
    private var themeJson: String? = null

    actual fun readThemeJson(): String? = themeJson

    actual fun writeThemeJson(json: String) {
        themeJson = json
    }

    actual fun clear() {
        themeJson = null
    }
}
