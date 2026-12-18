package com.folderspan.di

import com.folderspan.pluginModules

fun appModule() = listOf(commonModule, commonScreenModule, commonDatabaseModule) + pluginModules() + platformModule
