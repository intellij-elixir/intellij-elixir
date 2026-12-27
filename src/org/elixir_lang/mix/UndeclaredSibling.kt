package org.elixir_lang.mix

import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.declaration.QualifiedModule
import org.elixir_lang.local_quick_fix.AddUmbrellaDependency
import org.elixir_lang.mix.Project.MIX_EXS
import org.elixir_lang.mix.project.found.Umbrellas
import org.elixir_lang.model.psi.config.ConfigFiles
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.scope.module.indexedIn
import org.elixir_lang.reference.resolver.effectiveVirtualFile

/**
 * An umbrella app, by its `mix.exs` [app], which defines a module that the app of the `mix.exs` [asker] names without
 * declaring it.
 */
class UndeclaredSibling private constructor(private val app: VirtualFile, private val asker: ElixirFile) {
    /** Why the module isn't available. Mix requires an umbrella app's name to be its folder's. */
    val reason: String get() = "'${app.parent.name}' isn't a dependency of '${asker.virtualFile.parent.name}'"

    /** The fix that declares it, `null` where there is none. */
    @RequiresReadLock
    @RequiresBackgroundThread(generateAssertion = false)
    fun fix(): AddUmbrellaDependency? = AddUmbrellaDependency.to(asker, app)

    companion object {
        /**
         * The one app that defines the module [absent] at [alias], beside [alias]'s own in its innermost umbrella. `null`
         * where no app or several do, where Mix's files don't say what the asking app reaches or declares, and for a
         * dependency's file, a `mix.exs` or a config file, whose code Mix runs without the app's `deps`.
         */
        @RequiresReadLock
        @RequiresBackgroundThread(generateAssertion = false)
        fun of(alias: QualifiableAlias, absent: QualifiedModule.Absent): UndeclaredSibling? {
            val module = absent.module ?: return null
            val project = alias.project
            val file = effectiveVirtualFile(alias)?.takeIf { it.name != MIX_EXS } ?: return null
            val mixExs = MixExs.compiling(file, project) { null }
                ?.takeIf(ProjectRootManager.getInstance(project).fileIndex::isInContent) ?: return null
            val app = definingApp(module, mixExs.parent, project) ?: return null
            // Slower to answer, so asked only where an app defines the module.
            if (ConfigFiles.scope(project).contains(file) || MixExs.dependencyOf(project, file) != null) return null
            val reached = CompiledFiles.reached(mixExs, project).folders ?: return null
            val asker = PsiManager.getInstance(project).findFile(mixExs) as? ElixirFile ?: return null
            val declared = DepGatherer.declared(asker) as? ProjectKeywords.Reading.Written ?: return null

            return if (app.parent in reached || app.parent.name in declared.value) null else UndeclaredSibling(app, asker)
        }

        /**
         * The `mix.exs` of the one app beside [asker] in its innermost umbrella that compiles a file defining [module], an
         * atom's name; `null` too where another may compile one.
         */
        @RequiresReadLock
        private fun definingApp(module: String, asker: VirtualFile, project: Project): VirtualFile? {
            val umbrella = Umbrellas.umbrellasWalked(project, asker).firstOrNull() ?: return null
            val apps = Umbrellas.knownAppFolders(project, umbrella) ?: return null
            val files = indexedIn(Module.indexName(module), project, GlobalSearchScope.projectScope(project)).toList()

            val compiled = { mixExs: VirtualFile ->
                files.any { CompiledFiles.of(it, mixExs, project) == CompiledFiles.Compilation.COMPILED }
            }

            return (apps - asker).mapNotNull { it.findChild(MIX_EXS) }.singleOrNull { mixExs ->
                compiled(mixExs) || files.any { CompiledFiles.mayCompileUnder(setOf(mixExs.parent), it, project) }
            }?.takeIf(compiled)
        }
    }
}
