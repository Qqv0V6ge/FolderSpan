package com.folderspan.sync.rules

import com.folderspan.ui.state.main.SyncEndpointType
import com.russhwolf.settings.MapSettings
import kotlin.test.*

class SyncRuleVariablesTest {
    private val local = RuleLocation(SyncEndpointType.Local, "", "/位置")
    private val key = "rule".ruleDigest()
    private val variables = listOf(SyncRuleVariable("work", "workspace", defaultPath = "\$projects",
        overrides = mapOf("windows" to "\$documents/Projects")))

    @Test
    fun importEditsAreRelativeToEachRootAndSupportClearingAndSharedTargets() {
        val rule = SyncRule("Photos", source = "\$photos", targets = listOf("\$backup/a", "\$backup/b"))
        val paths = RuleImportPaths(rule, mapOf(0 to "Camera", 1 to "\$deviceName/照片", 2 to ""))
        assertTrue(paths.valid)
        assertEquals(listOf("\$photos/Camera", "\$backup/\$deviceName/照片", "\$backup"), paths.expressions)
        assertEquals("a", paths.originalSuffix(1))
        assertEquals(setOf(1, 2), RuleImportPaths(rule, mapOf(2 to "a")).duplicates)
        assertTrue(RuleImportPaths(rule, mapOf(2 to "\$sourceName/\$targetDeviceName")).valid)
        assertFailsWith<IllegalArgumentException> { RuleImportPaths(rule, mapOf(3 to "bad")) }
        for (suffix in listOf("../escape", "..", "C:/data", "//server", "a\\b", "/a", "a//b", "a/", " ",
            "a\nb", "%2e%2e", "nul", "\$backup", "\$unknown", "token=value", "é".repeat(128))) {
            assertEquals(setOf(1), RuleImportPaths(rule, mapOf(1 to suffix)).invalid, suffix)
        }
        for (suffix in listOf("\$sourceName", "\$targetDeviceName")) {
            assertFalse(RuleImportPaths(rule, mapOf(0 to suffix)).valid)
        }
    }

    @Test
    fun vocabularyAndNamesArePortable() {
        val all = SyncRuleVariables.positions + SyncRuleVariables.fragments
        assertEquals(34, all.size)
        assertEquals(("home documents downloads photos pictures videos music audio recordings screenshots projects archives shared temporary " +
            "local external remote network cloud backup sync workspace receive export " +
            "deviceName deviceType os osVersion arch ruleName taskName sourceName sourceDeviceName targetDeviceName").split(" ").toSet(), all)
        assertEquals("文档_照片_手机", SyncRuleVariables.fragment("文档/照片\\手机"))
        for (bad in listOf("", "..", "CON", "nul.txt", "a".repeat(256))) {
            assertFailsWith<IllegalArgumentException> { SyncRuleVariables.fragment(bad) }
        }
        for (name in all + listOf("HOME", "A/B", "", "1", "a.b")) {
            assertFailsWith<IllegalArgumentException> { SyncRuleVariables.validate(listOf(SyncRuleVariable(name)), emptyList()) }
        }
    }

    @Test
    fun dependenciesAndTraversalAreCheckedBeforeResolving() {
        fun invalid(vararg vars: SyncRuleVariable) {
            assertFailsWith<IllegalArgumentException> { SyncRuleVariables.validate(vars.toList(), emptyList()) }
        }
        invalid(SyncRuleVariable("a"), SyncRuleVariable("A"))
        invalid(SyncRuleVariable("a", defaultPath = "\$a"))
        invalid(SyncRuleVariable("a", defaultPath = "\$b"), SyncRuleVariable("b", overrides = mapOf("ios" to "\$a")))
        invalid(SyncRuleVariable("a", purpose = "unknown"))
        invalid(SyncRuleVariable("a", overrides = mapOf("other" to "\$home")))
        for (path in listOf("/etc", "C:/", "\$unknown", "\$deviceName", "\$home//x", "\$home/.",
            "\$home/../x", "\$home/A\\B", "\$home/%2e%2e", "\$home/\$photos", "\$home/a\$os",
            "\$home/CON.txt", "\$home/\$(date)", "\$home/\$DATE", "\$home/file:ads", "\$home/a/")) {
            assertFailsWith<IllegalArgumentException>(path) { SyncRuleVariables.validate(variables, listOf(path)) }
        }
        SyncRuleVariables.validate(variables, listOf("\$work/\$os/\$deviceName/\$sourceName"))
    }

    @Test
    fun respectsPrecedenceAndFreezesSegments() {
        val paths = mapOf("documents" to "D:\\文档", "projects" to "/projects", "workspace" to "/system")
        fun resolve(os: String, saved: Map<String, RuleLocation>, choices: Map<String, RuleLocation> = emptyMap()) =
            RuleResolver(variables, os, choices, saved, paths, key).resolve("\$work/\$deviceName")!!
                .expand(if (os == "windows") "\\" else "/", mapOf("deviceName" to "A/B")).path
        val saved = mapOf("workspace" to local)
        assertEquals("D:\\文档\\Projects\\A_B", resolve("windows", emptyMap()))
        assertEquals("/projects/A_B", resolve("linux", emptyMap()))
        assertEquals("/位置/A_B", resolve("linux", saved))
        assertEquals("/once/A_B", resolve("linux", saved, mapOf("work" to local.copy(path = "/once"))))
        assertEquals("/system", RuleResolver(emptyList(), "linux", emptyMap(), emptyMap(), paths, key)
            .resolve("\$workspace")?.root?.path)
    }

    @Test
    fun rememberOnlyOnConfirmationAndIsolateAccountsPurposesAndHosts() {
        val settings = MapSettings()
        val store = RuleMappings(settings, "account1", "desktop")
        val resolver = RuleResolver(variables, "linux", emptyMap(), store.read(), emptyMap(), key)
        repeat(2) { assertNull(resolver.resolve("\$backup")) }
        assertEquals(setOf("backup"), resolver.missing)
        assertTrue(store.read().isEmpty())
        val nas = RuleLocation(SyncEndpointType.Network, "nas", "/photos", networkEntryId = 5, connectionBinding = "disk")
        store.update("backup", nas)
        assertTrue(RuleMappings(settings, "account2", "desktop").read().isEmpty())
        assertTrue(RuleMappings(settings, "guest", "desktop").read().isEmpty())
        assertTrue(RuleMappings(settings, "account1", "phone").read().isEmpty())
        val reused = RuleResolver(variables, "linux", emptyMap(), store.read(), mapOf("backup" to "/wrong"), key)
        repeat(2) { assertEquals(nas, reused.resolve("\$backup")?.root) }
        assertNull(reused.resolve("\$work"))
        assertEquals(setOf("projects"), reused.missing)
        store.update("backup", null)
        assertTrue(store.read().isEmpty())
        val privateVars = listOf(SyncRuleVariable("album"))
        val personal = RuleResolver(privateVars, "ios", emptyMap(), emptyMap(), emptyMap(), key)
        store.update(personal.key("album"), local)
        assertTrue(settings.keys.all { it.length <= 80 })
        assertEquals(local, store.read()[personal.key("album")])
        assertNull(RuleResolver(privateVars, "ios", emptyMap(), store.read(), emptyMap(), "other".ruleDigest()).resolve("\$album"))
        assertFailsWith<IllegalArgumentException> { store.update("network", nas.copy(connectionBinding = "")) }
        RuleMappings.clearAccount(settings, "account1")
        assertTrue(store.read().isEmpty())
    }
}
