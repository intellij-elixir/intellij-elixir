package org.elixir_lang.model.psi.config

import com.intellij.model.Symbol
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.documentation.SymbolDocumentationTargetProvider
import com.intellij.util.concurrency.annotations.RequiresReadLock

/** Quick Documentation on a config key, at a read of it and at a setting of it. */
@Suppress("UnstableApiUsage")
internal class ConfigKeyDocumentationTargetProvider : SymbolDocumentationTargetProvider {
    @RequiresReadLock
    override fun documentationTarget(project: Project, symbol: Symbol): DocumentationTarget? {
        if (DumbService.isDumb(project)) return null
        val key = symbol as? ConfigKeySymbol ?: (symbol as? ConfigKeySymbol.FromSetting)?.searchTarget ?: return null

        return ConfigKeyDocumentationTarget(project, key)
    }
}
