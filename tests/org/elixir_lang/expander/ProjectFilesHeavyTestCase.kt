package org.elixir_lang.expander

import com.intellij.openapi.vfs.VirtualFile

/** A project's files, each test's expansion by a [ProjectModules] of its own, so none reads another's clauses. */
abstract class ProjectFilesHeavyTestCase : ConfigHeavyTestCase() {
    /** [path] of [root] expanded, once the files [before] it have been. */
    internal fun expanded(root: VirtualFile, path: String, vararg before: String): FileExpansion {
        val holder = ProjectModules(project)
        before.forEach { expansion(holder, psi(root, it)) }

        return expansion(holder, psi(root, path))
    }

    /** What [result]'s attribute [name] holds once its body ends, or how the module ended where it holds none. */
    internal fun got(result: ExpansionResult, name: String): String =
        result.attributes.final[name]?.let(::rendered)
            ?: (result.ended as? ExpansionResult.Ended.Raised)?.let { "raises ${it.error.kind}" }
            ?: ending(result)
}
