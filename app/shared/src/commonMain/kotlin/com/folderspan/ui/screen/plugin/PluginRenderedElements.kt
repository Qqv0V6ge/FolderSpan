@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package com.folderspan.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.requireLayoutNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import com.folderspan.plugin.PluginDevelopmentEnvironment
import com.folderspan.plugin.PluginRenderedElement
import com.folderspan.plugin.PluginUiNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MaxRenderedElements = 2000
private val PublishedWidgetKey = SemanticsPropertyKey<String>("FolderSpanPublishedWidget") { parent, _ -> parent }

internal data class PluginPageInspection(val environment: PluginDevelopmentEnvironment, val pluginId: String, val pageId: String)

internal fun Modifier.inspectPublishedWidget(key: String): Modifier =
    if (key.isEmpty()) this else semantics { this[PublishedWidgetKey] = key }

@Composable
internal fun renderedElementsModifier(inspection: PluginPageInspection?, frame: State<PluginUiNode>): Modifier {
    if (inspection == null) return Modifier
    val capture = remember { RenderedElementCapture() }
    DisposableEffect(inspection, frame) {
        val attachment = inspection.environment.attachRenderedElements(inspection.pluginId, inspection.pageId) { requested ->
            withContext(Dispatchers.Main.immediate) {
                if (frame.value === requested) capture.read() else emptyMap()
            }
        }
        onDispose { attachment.close() }
    }
    return capture.modifier()
}

internal class RenderedElementCapture {
    private var root: RootNode? = null

    fun modifier(): Modifier = RootElement(this)

    fun read(): Map<String, List<PluginRenderedElement>> =
        root?.takeIf { it.isAttached }?.read().orEmpty()

    private data class RootElement(val capture: RenderedElementCapture) : ModifierNodeElement<RootNode>() {
        override fun create() = RootNode(capture)
        override fun update(node: RootNode) { node.updateCapture(capture) }
        override fun InspectorInfo.inspectableProperties() { name = "pluginRenderedElements" }
    }

    private class RootNode(private var capture: RenderedElementCapture) : Modifier.Node(), SemanticsModifierNode {
        override fun SemanticsPropertyReceiver.applySemantics() {}
        override fun onAttach() { capture.root = this }
        override fun onDetach() { if (capture.root === this) capture.root = null }

        fun updateCapture(next: RenderedElementCapture) {
            if (capture === next) return
            if (capture.root === this) capture.root = null
            capture = next
            if (isAttached) capture.root = this
        }

        // Compose exposes the unmerged semantics tree, while locating its subtree for a modifier
        // requires the same LayoutNode that owns that modifier.
        fun read(): Map<String, List<PluginRenderedElement>> {
            val elements = mutableMapOf<String, MutableList<PluginRenderedElement>>()
            var remaining = MaxRenderedElements
            fun visit(node: SemanticsNode, owner: String?, parentId: Int?, depth: Int) {
                if (remaining == 0 || depth > 32 || node.boundsInRoot.isEmpty) return
                val config = node.config
                if (SemanticsProperties.HideFromAccessibility in config || SemanticsProperties.Password in config ||
                    config.getOrNull(SemanticsProperties.IsSensitiveData) == true ||
                    config.getOrNull(SemanticsProperties.IsEditable) == true || SemanticsActions.SetText in config) return
                val published = config.getOrNull(PublishedWidgetKey)
                val currentOwner = published ?: owner
                var parent = parentId.takeIf { published == null }
                if (published == null && currentOwner != null) {
                    val text = config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text?.take(256)
                    val description = config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()?.take(256)
                    val role = config.getOrNull(SemanticsProperties.Role)?.toString()
                    val type = role ?: when {
                        SemanticsActions.OnClick in config -> "Button"
                        text != null -> "Text"
                        description != null -> "Image"
                        else -> null
                    }
                    if (type != null) {
                        val properties = buildJsonObject {
                            text?.let { put("text", it) }
                            description?.let { put("contentDescription", it) }
                            if (SemanticsProperties.Disabled in config) put("enabled", false)
                            config.getOrNull(SemanticsProperties.Selected)?.let { put("selected", it) }
                        }
                        elements.getOrPut(currentOwner) { mutableListOf() }
                            .add(PluginRenderedElement(node.id, parent, type, properties))
                        parent = node.id
                        remaining--
                    }
                }
                if (!config.isClearingSemantics)
                    node.children.forEach { visit(it, currentOwner, parent, depth + 1) }
            }
            val anchor = SemanticsNode(requireLayoutNode(), mergingEnabled = false)
            anchor.children.forEach { visit(it, null, null, 0) }
            return elements
        }
    }
}
