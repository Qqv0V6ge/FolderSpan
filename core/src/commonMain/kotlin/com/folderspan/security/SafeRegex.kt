package com.folderspan.security

private const val DEFAULT_USER_REGEX_MAX_CHARS = 1_024
private const val MAX_USER_REGEX_QUANTIFIERS = 8

/**
 * Rejects regex features that are not safe to run with Kotlin's backtracking engine on
 * attacker-influenced text. This deliberately supports a conservative subset.
 */
fun requireSafeUserRegexPattern(
    pattern: String,
    maxChars: Int = DEFAULT_USER_REGEX_MAX_CHARS,
): String {
    require(maxChars > 0 && pattern.length <= maxChars) { "正则表达式过长" }
    require("(?" !in pattern) { "不支持回溯型分组或断言" }

    data class GroupRisk(var hasQuantifier: Boolean = false, var hasAlternation: Boolean = false)

    val groups = mutableListOf<GroupRisk>()
    var escaped = false
    var inCharacterClass = false
    var previousWasQuantifier = false
    var closedGroupRisk: GroupRisk? = null
    var quantifierCount = 0

    pattern.forEach { char ->
        if (escaped) {
            require(!char.isDigit()) { "不支持正则反向引用" }
            escaped = false
            previousWasQuantifier = false
            closedGroupRisk = null
            return@forEach
        }
        if (char == '\\') {
            escaped = true
            return@forEach
        }
        if (char == '[' && !inCharacterClass) {
            inCharacterClass = true
            previousWasQuantifier = false
            closedGroupRisk = null
            return@forEach
        }
        if (char == ']' && inCharacterClass) {
            inCharacterClass = false
            return@forEach
        }
        if (inCharacterClass) return@forEach

        when (char) {
            '(' -> {
                groups += GroupRisk()
                previousWasQuantifier = false
                closedGroupRisk = null
            }
            ')' -> {
                require(groups.isNotEmpty()) { "正则分组不匹配" }
                closedGroupRisk = groups.removeAt(groups.lastIndex)
                previousWasQuantifier = false
            }
            '|' -> {
                groups.lastOrNull()?.hasAlternation = true
                previousWasQuantifier = false
                closedGroupRisk = null
            }
            '*', '+', '?', '{' -> {
                require(!previousWasQuantifier) { "不支持连续正则量词" }
                val groupRisk = closedGroupRisk
                require(groupRisk == null || (!groupRisk.hasQuantifier && !groupRisk.hasAlternation)) {
                    "不支持可能产生灾难性回溯的分组量词"
                }
                quantifierCount += 1
                require(quantifierCount <= MAX_USER_REGEX_QUANTIFIERS) { "正则量词过多" }
                groups.lastOrNull()?.hasQuantifier = true
                previousWasQuantifier = true
                closedGroupRisk = null
            }
            else -> {
                previousWasQuantifier = false
                closedGroupRisk = null
            }
        }
    }
    require(!escaped && !inCharacterClass && groups.isEmpty()) { "正则表达式结构不完整" }
    return pattern
}

fun compileSafeUserRegex(
    pattern: String,
    options: Set<RegexOption> = emptySet(),
    maxChars: Int = DEFAULT_USER_REGEX_MAX_CHARS,
): Regex = Regex(requireSafeUserRegexPattern(pattern, maxChars), options)
