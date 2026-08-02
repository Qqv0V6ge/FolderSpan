package com.folderspan.service.network

import com.folderspan.security.SecurityBoundaryException
import org.apache.commons.net.ftp.parser.UnixFTPEntryParser
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FtpDirectoryListingAdmissionTest {
    @Test
    fun parserAcceptsExactEntryLimitWithoutMaterializingTheWholeListing() {
        val files = parseBoundedFtpListing(
            reader = listingReader("alpha.txt", "beta.txt"),
            parser = UnixFTPEntryParser(),
            maxEntries = 2,
        )

        assertEquals(listOf("alpha.txt", "beta.txt"), files.map { it.name })
    }

    @Test
    fun parserRejectsTheFirstEntryOverTheLimit() {
        val error = assertFailsWith<SecurityBoundaryException> {
            parseBoundedFtpListing(
                reader = listingReader("alpha.txt", "beta.txt", "gamma.txt"),
                parser = UnixFTPEntryParser(),
                maxEntries = 2,
            )
        }

        assertEquals("REMOTE_DIRECTORY_ENTRIES", error.code)
    }

    @Test
    fun listingStreamAcceptsExactByteLimitAndRejectsOneOver() {
        val exact = BoundedFtpListingInputStream(
            input = ByteArrayInputStream("abc".encodeToByteArray()),
            maxBytes = 3,
        )
        assertEquals("abc", exact.readBytes().decodeToString())

        val error = assertFailsWith<SecurityBoundaryException> {
            BoundedFtpListingInputStream(
                input = ByteArrayInputStream("abcd".encodeToByteArray()),
                maxBytes = 3,
            ).readBytes()
        }
        assertEquals("RESPONSE_BYTES", error.code)
    }

    private fun listingReader(vararg names: String): BufferedReader {
        val listing = names.joinToString(separator = "\n", postfix = "\n") { name ->
            "-rw-r--r-- 1 owner group 1 Jan 01 2026 $name"
        }
        return BufferedReader(StringReader(listing))
    }
}
