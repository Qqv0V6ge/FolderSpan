package app.filemanager.data.main.network

import app.filemanager.data.main.Network

data class NetworkEntry(
    val id: Long,
    val network: Network,
    val isPersisted: Boolean,
)