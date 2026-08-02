package com.folderspan.utils

/** Copies access-control metadata from an existing local file to a staged replacement. */
internal expect fun copyLocalFileAccessMetadata(sourcePath: String, targetPath: String): Result<Unit>
