package app.filemanager.data.main.network

data class NetworkEntry(
    val id: Long,
    val network: Network,
    val isPersisted: Boolean,
)