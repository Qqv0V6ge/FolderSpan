package com.folderspan.sync.rules

import com.folderspan.createSettings
import com.folderspan.ui.state.main.SyncState
import com.folderspan.ui.state.main.ProtectedRuleSource
import kotlinx.coroutines.flow.first

internal suspend fun ruleMappings(): Map<String, RuleLocation> =
    currentRuleScope().mappings.read()

internal suspend fun updateRuleMapping(key: String, location: RuleLocation?) =
    currentRuleScope().mappings.update(key, location)

private suspend fun currentRuleScope(): RuleScope {
    val account = ruleAccount.first()
    val environment = syncRuleEnvironment()
    return RuleScope(environment, account, createSettings()) { ruleAccount.first() }
}

internal suspend fun SyncState.previewRule(
    rule: SyncRule,
    choices: Map<String, RuleLocation>,
    subdirectories: Map<Int, String>,
) = currentRuleScope().preview(this, rule, choices, subdirectories)

internal suspend fun SyncState.importRule(
    rule: SyncRule,
    choices: Map<String, RuleLocation>,
    remember: Set<String>,
    enabled: Boolean,
    preview: RuleImportPreview,
    subdirectories: Map<Int, String>,
    confirmReverseTasks: Boolean = false,
    verifySource: (suspend () -> ProtectedRuleSource)? = null,
): Result<RuleImportReceipt> = currentRuleScope().save(
    this, rule, choices, remember, enabled, preview, confirmReverseTasks, subdirectories, verifySource,
)
