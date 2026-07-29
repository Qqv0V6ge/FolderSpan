package com.folderspan.security

class SecurityBoundaryException(
    val code: String,
    message: String,
) : IllegalArgumentException(message)
