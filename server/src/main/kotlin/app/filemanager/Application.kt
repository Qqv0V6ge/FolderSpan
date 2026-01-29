package app.filemanager

import app.filemanager.signaling.SignalingConfig
import app.filemanager.signaling.loadKeyStoreBundle
import app.filemanager.signaling.signalingModule
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty

fun main() {
    val config = SignalingConfig.load()
    val bundle = loadKeyStoreBundle(config.tls)
    embeddedServer(
        Netty,
        configure = {
            sslConnector(
                keyStore = bundle.keyStore,
                keyAlias = bundle.keyAlias,
                keyStorePassword = { bundle.keyStorePassword },
                privateKeyPassword = { bundle.privateKeyPassword }
            ) {
                host = config.host
                port = config.port
            }
        },
        module = { module(config) }
    ).start(wait = true)
}

internal fun Application.module(config: SignalingConfig) {
    signalingModule(config)
}

fun Application.module() {
    module(SignalingConfig.load())
}
