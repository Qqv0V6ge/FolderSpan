package com.folderspan.sync.rules

import com.folderspan.pro.core.datastore.SessionManager
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal val ruleAccount = SessionManager.session.map { session ->
    if (session == null) "guest" else session.userUuid?.takeIf { it.isNotBlank() }?.let { "user/$it" }.orEmpty()
}.distinctUntilChanged()
