package com.folderspan.pro.domain.model

data class PluginCardUi(
    val priceMinor: Long = 0,
    val currency: String = "CNY",
    val isFree: Boolean = false,
    val title: String,
    val category: String,
    val summary: String,
    val rating: String,
    val ratingCount: String,
    val downloads: String,
    val version: String,
    val pluginId: String,
    val authorId: String,
    val status: String,
    val logo: String = "",
)
