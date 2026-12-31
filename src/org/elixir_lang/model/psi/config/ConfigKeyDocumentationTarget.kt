package org.elixir_lang.model.psi.config

import com.intellij.model.Pointer
import com.intellij.openapi.project.Project
import com.intellij.platform.backend.documentation.DocumentationResult
import com.intellij.platform.backend.documentation.DocumentationTarget
import com.intellij.platform.backend.presentation.TargetPresentation
import com.intellij.util.concurrency.annotations.RequiresReadLock

/** The documentation of [key]. A data class, as the platform collects its targets in a set. */
@Suppress("UnstableApiUsage")
internal data class ConfigKeyDocumentationTarget(val project: Project, private val key: ConfigKeySymbol) :
    DocumentationTarget {
    override fun createPointer(): Pointer<ConfigKeyDocumentationTarget> = Pointer.hardPointer(this)

    override fun computePresentation(): TargetPresentation = key.presentation()

    @RequiresReadLock
    override fun computeDocumentation(): DocumentationResult =
        DocumentationResult.documentation(ConfigKeyDocumentation.html(project, key))
}
