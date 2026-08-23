package com.folderspan.service.http.tls

import java.security.SecureRandom
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.test.Test
import kotlin.test.assertTrue

class TlsProtocolSupportJvmTest {
    @Test
    fun restrictToModernTlsKeepsOnlyTls12AndTls13() {
        val context = SSLContext.getInstance("TLS")
        context.init(null, null, SecureRandom())
        val socket = context.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        try {
            socket.restrictToModernTls()
            assertTrue(socket.enabledProtocols.isNotEmpty())
            assertTrue(socket.enabledProtocols.all { protocol -> protocol == "TLSv1.2" || protocol == "TLSv1.3" })
        } finally {
            socket.close()
        }
    }
}
