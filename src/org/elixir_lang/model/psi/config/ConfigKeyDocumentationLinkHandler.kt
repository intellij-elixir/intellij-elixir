package org.elixir_lang.model.psi.config

import com.intellij.platform.backend.documentation.DocumentationLinkHandler
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.LinkResolveResult
import com.intellij.util.concurrency.annotations.RequiresReadLock

/** Follows a line's link in a config key's documentation. */
internal class ConfigKeyDocumentationLinkHandler : DocumentationLinkHandler {
    @RequiresReadLock
    override fun resolveLink(target: DocumentationTarget, url: String): LinkResolveResult? =
        (target as? ConfigKeyDocumentationTarget)
            ?.let { ConfigKeyDocumentationLineTarget.of(it.project, url) }
            ?.let(LinkResolveResult::resolvedTarget)
}
