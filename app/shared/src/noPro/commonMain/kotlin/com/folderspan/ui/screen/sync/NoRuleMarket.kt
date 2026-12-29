package com.folderspan.ui.screen.sync

import com.folderspan.sync.rules.SyncRule
import com.folderspan.ui.navigation.AppScreenRoute
import com.folderspan.ui.state.main.ProtectedRuleSource
import androidx.compose.runtime.Composable

internal val ruleMarketRoute: ((Boolean, SyncRule?) -> AppScreenRoute)? = null
internal val signedRuleReader: (suspend (ByteArray) -> SyncRule)? = null
internal val protectedRuleImport: (@Composable (ByteArray, () -> Unit) -> Unit)? = null
internal val protectedRuleExport: (@Composable (ProtectedRuleSource) -> Unit)? = null
internal val rulePurchasesMenu: (@Composable (() -> Unit) -> Unit)? = null
