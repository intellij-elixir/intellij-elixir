package org.elixir_lang.expander

import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiManager
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.stubs.StubIndex
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl
import org.elixir_lang.psi.stub.index.InjectorTarget

/**
 * The files whose expansion may put a module's `quote` into another module: each file with a call that names the module
 * ([InjectorTarget]) and, for such a call written in another module's `quote`, the files that inject that module, to
 * [DEPTH] rounds past the first.
 */
internal object QuoteInjectors {
    /** [module] is an index name, as `Module.indexName` gives it. */
    @RequiresReadLock
    fun files(project: Project, module: String): Set<ElixirFile> {
        // A dependency's quote is injected from the project, outside the dependency's own resolve scope.
        val scope = GlobalSearchScope.allScope(project)
        val psiManager = PsiManager.getInstance(project)
        val files = LinkedHashSet<ElixirFile>()
        val seen = HashSet<String>()
        var round = setOf(module)

        repeat(DEPTH) {
            val next = LinkedHashSet<String>()

            for (target in round.filter(seen::add)) {
                ProgressManager.checkCanceled()

                for (call in StubIndex.getElements(InjectorTarget.KEY, target, project, scope, Call::class.java)) {
                    ProgressManager.checkCanceled()
                    (call.containingFile as? ElixirFile)?.let(files::add)
                    // Reading the enclosing quote parses the file.
                    next += quotingModules(SyntacticCall.of(call))
                }
            }

            round = next
        }

        // The last round's modules are never looked up, so its files are read from the index alone.
        for (target in round.filter(seen::add)) {
            ProgressManager.checkCanceled()
            StubIndex.getInstance()
                .getContainingFilesIterator(InjectorTarget.KEY, target, project, scope)
                .forEach { file ->
                    ProgressManager.checkCanceled()
                    (psiManager.findFile(file) as? ElixirFile)?.let(files::add)
                }
        }

        return files
    }

    /**
     * The modules whose `quote` holds [call], whose injectors then inject [call] in turn: none outside a `quote`. A name
     * with no value keys nothing, as [InjectorTarget] holds none.
     */
    private fun quotingModules(call: SyntacticCall): Set<String> =
        call.enclosingQuote()?.let(CanonicallyNamedImpl::enclosingModuleNames).orEmpty()

    private const val DEPTH = 2
}
