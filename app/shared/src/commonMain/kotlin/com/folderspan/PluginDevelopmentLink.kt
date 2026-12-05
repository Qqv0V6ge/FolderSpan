package com.folderspan

/** Platform entry points only enqueue a link; pairing still requires the development switch and approval. */
fun handlePluginDevelopmentLink(value: String?): Boolean = acceptPluginDevelopmentLink(value)
