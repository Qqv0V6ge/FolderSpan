package com.folderspan.data.main.network

data class NetworkEntry(
    val id: Long,
    val network: Network,
    val isPersisted: Boolean,
    val requiresUserReview: Boolean = false,
)
