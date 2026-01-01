package app.filemanager.extensions

actual fun Throwable.classNames(): List<String> = buildList {
    this@classNames::class.simpleName?.let { add(it) }
    this@classNames::class.qualifiedName?.let { add(it) }
    add(this@classNames.javaClass.name)
}
