package com.folderspan.service.network

import io.ktor.client.HttpClientConfig

/**
 * Storage credentials must never be replayed to a server-selected redirect destination.
 * Callers can inspect redirect responses and decide whether an explicitly configured endpoint is needed.
 */
internal fun HttpClientConfig<*>.applyRemoteStorageHttpSecurity() {
    followRedirects = false
}
