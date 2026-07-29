package com.folderspan.security

class UntrustedRelativePath private constructor(
    segments: List<String>,
) {
    val segments: List<String> = segments.toList()
    val normalized: String = segments.joinToString("/")

    override fun equals(other: Any?): Boolean =
        other is UntrustedRelativePath && segments == other.segments

    override fun hashCode(): Int = segments.hashCode()

    override fun toString(): String = normalized

    companion object {
        private const val MAX_PATH_BYTES = 16 * 1024
        private const val MAX_SEGMENT_BYTES = 1024

        fun root(): UntrustedRelativePath = UntrustedRelativePath(emptyList())

        fun fromSegments(segments: List<String>): UntrustedRelativePath {
            if (segments.isEmpty()) return root()
            return parse(segments.joinToString("/"))
        }

        fun parse(value: String): UntrustedRelativePath {
            rejectControls(value)
            if (value.isBlank()) {
                throw SecurityBoundaryException("EMPTY_PATH", "Relative path is empty")
            }
            if (value.startsWith('/') || value.startsWith('\\')) {
                throw SecurityBoundaryException("ABSOLUTE_PATH", "Absolute and UNC paths are forbidden")
            }
            if (value.length >= 2 && value[0].isLetter() && value[1] == ':') {
                throw SecurityBoundaryException("DRIVE_PATH", "Drive-prefixed paths are forbidden")
            }
            if ('/' in value && '\\' in value) {
                throw SecurityBoundaryException("MIXED_SEPARATOR", "Mixed path separators are forbidden")
            }
            if (ENCODED_SEPARATOR.containsMatchIn(value)) {
                throw SecurityBoundaryException("ENCODED_SEPARATOR", "Encoded path separators are forbidden")
            }

            val decoded = decodePercentOnce(value)
            rejectControls(decoded)
            if (ENCODED_OCTET.containsMatchIn(decoded)) {
                throw SecurityBoundaryException(
                    "DOUBLE_ENCODING",
                    "Residual percent-encoded octets are forbidden",
                )
            }
            if (decoded.startsWith('/') || decoded.startsWith('\\')) {
                throw SecurityBoundaryException("ENCODED_ABSOLUTE_PATH", "Decoded path is absolute")
            }
            if (decoded.length >= 2 && decoded[0].isLetter() && decoded[1] == ':') {
                throw SecurityBoundaryException("ENCODED_DRIVE_PATH", "Decoded path has a drive prefix")
            }
            if ('/' in decoded && '\\' in decoded) {
                throw SecurityBoundaryException("MIXED_SEPARATOR", "Mixed path separators are forbidden")
            }
            if (decoded.encodeToByteArray().size > MAX_PATH_BYTES) {
                throw SecurityBoundaryException("PATH_TOO_LONG", "Relative path exceeds the byte limit")
            }

            val separator = if ('\\' in decoded) '\\' else '/'
            val segments = decoded.split(separator)
            if (segments.any { segment -> segment.isEmpty() }) {
                throw SecurityBoundaryException("EMPTY_SEGMENT", "Empty path segments are forbidden")
            }
            segments.forEach { segment ->
                if (segment == "." || segment == "..") {
                    throw SecurityBoundaryException("DOT_SEGMENT", "Dot path segments are forbidden")
                }
                if (segment.encodeToByteArray().size > MAX_SEGMENT_BYTES) {
                    throw SecurityBoundaryException("SEGMENT_TOO_LONG", "Path segment exceeds the byte limit")
                }
                rejectControls(segment)
            }
            return UntrustedRelativePath(segments)
        }

        private fun decodePercentOnce(value: String): String {
            val bytes = mutableListOf<Byte>()
            var index = 0
            while (index < value.length) {
                val char = value[index]
                if (char == '%') {
                    if (index + 2 >= value.length) {
                        throw SecurityBoundaryException("INVALID_ENCODING", "Incomplete percent encoding")
                    }
                    val high = value[index + 1].hexValue()
                    val low = value[index + 2].hexValue()
                    if (high < 0 || low < 0) {
                        throw SecurityBoundaryException("INVALID_ENCODING", "Invalid percent encoding")
                    }
                    bytes += ((high shl 4) or low).toByte()
                    index += 3
                } else {
                    char.toString().encodeToByteArray().forEach(bytes::add)
                    index++
                }
            }
            return bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
        }

        private fun Char.hexValue(): Int = when (this) {
            in '0'..'9' -> code - '0'.code
            in 'a'..'f' -> code - 'a'.code + 10
            in 'A'..'F' -> code - 'A'.code + 10
            else -> -1
        }

        private fun rejectControls(value: String) {
            if (value.any { char -> char.code in 0..31 || char.code == 127 }) {
                throw SecurityBoundaryException("CONTROL_CHARACTER", "Control characters are forbidden in paths")
            }
        }

        private val ENCODED_OCTET = Regex("%[0-9A-Fa-f]{2}")
        private val ENCODED_SEPARATOR = Regex("%(?:2[fF]|5[cC])")
    }
}
