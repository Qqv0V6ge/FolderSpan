package com.folderspan.security

enum class ShellArtifactTarget {
    Bash,
    PowerShell,
    Cmd,
}

object ShellArtifactValueCodec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    fun encode(target: ShellArtifactTarget, value: String): String {
        target.name.length
        val bytes = value.encodeToByteArray()
        return buildString((bytes.size * 4 + 2) / 3) {
            var index = 0
            while (index < bytes.size) {
                val first = bytes[index].toInt() and 0xff
                val second = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xff else -1
                val third = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xff else -1
                append(ALPHABET[first ushr 2])
                append(ALPHABET[((first and 0x03) shl 4) or (if (second >= 0) second ushr 4 else 0)])
                if (second >= 0) {
                    append(ALPHABET[((second and 0x0f) shl 2) or (if (third >= 0) third ushr 6 else 0)])
                }
                if (third >= 0) {
                    append(ALPHABET[third and 0x3f])
                }
                index += 3
            }
        }
    }

    fun decode(value: String): String {
        if (value.any { char -> char !in ALPHABET }) {
            throw SecurityBoundaryException("INVALID_MANIFEST_ENCODING", "Manifest value is not base64url")
        }
        val bytes = mutableListOf<Byte>()
        var index = 0
        while (index < value.length) {
            val remaining = value.length - index
            if (remaining == 1) {
                throw SecurityBoundaryException("INVALID_MANIFEST_ENCODING", "Invalid base64url length")
            }
            val first = ALPHABET.indexOf(value[index])
            val second = ALPHABET.indexOf(value[index + 1])
            val third = if (remaining > 2) ALPHABET.indexOf(value[index + 2]) else -1
            val fourth = if (remaining > 3) ALPHABET.indexOf(value[index + 3]) else -1
            bytes += ((first shl 2) or (second ushr 4)).toByte()
            if (third >= 0) {
                bytes += (((second and 0x0f) shl 4) or (third ushr 2)).toByte()
            }
            if (fourth >= 0) {
                bytes += (((third and 0x03) shl 6) or fourth).toByte()
            }
            index += minOf(4, remaining)
        }
        return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
    }
}

object BashControlText {
    fun encodeManifestValue(value: String): String = ShellArtifactValueCodec.encode(ShellArtifactTarget.Bash, value)
}

object PowerShellControlText {
    fun encodeManifestValue(value: String): String =
        ShellArtifactValueCodec.encode(ShellArtifactTarget.PowerShell, value)
}

object CmdControlText {
    fun encodeManifestValue(value: String): String = ShellArtifactValueCodec.encode(ShellArtifactTarget.Cmd, value)
}

object FtpCommandText {
    fun requireSafePath(value: String): String {
        if (value.isBlank() || value.any { char -> char.code in 0..31 || char.code == 127 }) {
            throw SecurityBoundaryException("INVALID_FTP_COMMAND_TEXT", "FTP command path contains a delimiter")
        }
        return value
    }
}

object HttpHeaderText {
    fun requireSafeName(value: String): String {
        if (value.isBlank() || value.any { char -> !char.isLetterOrDigit() && char !in "!#$%&'*+-.^_`|~" }) {
            throw SecurityBoundaryException("INVALID_HEADER_NAME", "HTTP header name is invalid")
        }
        return value
    }

    fun requireSafeValue(value: String): String {
        if (value.any { char -> char == '\r' || char == '\n' || char == '\u0000' || char.code == 127 }) {
            throw SecurityBoundaryException("INVALID_HEADER_VALUE", "HTTP header value contains a delimiter")
        }
        return value
    }

    fun contentDispositionAttachment(fileName: String): String {
        requireSafeValue(fileName)
        val fallback = buildString {
            fileName.forEach { char ->
                when {
                    char.code in 0x20..0x7e && char != '"' && char != '\\' -> append(char)
                    char == '"' || char == '\\' -> {
                        append('\\')
                        append(char)
                    }
                    else -> append('_')
                }
            }
        }.ifBlank { "download" }
        val encoded = fileName.encodeToByteArray().joinToString("") { byte ->
            val unsigned = byte.toInt() and 0xff
            val char = unsigned.toChar()
            if (
                char in 'A'..'Z' ||
                char in 'a'..'z' ||
                char in '0'..'9' ||
                char == '-' ||
                char == '.' ||
                char == '_' ||
                char == '~'
            ) {
                char.toString()
            } else {
                "%${unsigned.toString(16).uppercase().padStart(2, '0')}"
            }
        }
        return "attachment; filename=\"$fallback\"; filename*=UTF-8''$encoded"
    }
}
