package org.elixir_lang.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.components.service
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.ModificationTracker
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.ResolveState
import com.intellij.psi.scope.PsiScopeProcessor
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirFileType
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.declaration.ExpanderAnswersTracker
import org.elixir_lang.declaration.expanderPathOn
import org.elixir_lang.expander.ExpanderWarmUp
import org.elixir_lang.expander.HeldAnswer
import org.elixir_lang.expander.NameIndex
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.StubBased
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.ProcessDeclarationsImpl
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.childExpressions
import org.elixir_lang.psi.impl.moduleName
import java.util.Optional
import org.elixir_lang.Module as ModuleName

/**
 * What an answer that reads what [element]'s file is compiled in is kept until: the PSI changing or, in a template file,
 * its module becoming known, which changes no PSI. Asked for before the answer is read, as an answer that a warm-up
 * changed meanwhile is then not kept.
 */
@RequiresReadLock
internal fun contextTracker(element: PsiElement): Any {
    // A `~H` in a template is compiled where the template is.
    val file = InjectedLanguageManager.getInstance(element.project).getTopLevelFile(element)?.originalFile
    if ((file as? ElixirFile)?.isTemplate() != true) return PsiModificationTracker.MODIFICATION_COUNT

    return unmovedFrom(ProjectModules.getInstance(element.project).heldAnswers)
}

/**
 * What an answer that follows a `use`, or reads which module a name is, is kept until: [contextTracker], or the
 * expander finding more than an ask for it did, which changes no PSI. Asked for before the answer is read, as
 * [contextTracker] is.
 */
@RequiresReadLock
internal fun expanderAnswers(element: PsiElement): Array<Any> =
    arrayOf(contextTracker(element), unmovedFrom(element.project.service<ExpanderAnswersTracker>()))

/** [tracker] as it is now: what is kept on this is out of date once [tracker] moves, also before it is stamped. */
private fun unmovedFrom(tracker: ModificationTracker): ModificationTracker {
    val asked = tracker.modificationCount

    return ModificationTracker { if (tracker.modificationCount == asked) asked else OUT_OF_DATE }
}

/** The platform keeps no value that has a negative stamp. */
private const val OUT_OF_DATE = -1L

class ElixirFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, ElixirLanguage) {
    override fun getFileType(): FileType = ElixirFileType.INSTANCE

    override fun toString(): String = "Elixir File"

    override fun processDeclarations(processor: PsiScopeProcessor,
                                     state: ResolveState,
                                     lastParent: PsiElement?,
                                     place: PsiElement): Boolean =
            ProcessDeclarationsImpl.processDeclarations(this, processor, state, lastParent!!, place)

    // With no view module of its own, an injected Elixir root (e.g. inside a ~H sigil) uses the
    // platform's context - the injection host - so resolution reaches the surrounding module.
    override fun getContext(): PsiElement? = viewModular() ?: super.getContext()

    /**
     * The module this template's Elixir is compiled in: the one the expander names as its owner, where "Run the expander"
     * is on and the owner is held, else the one module of the file [walk] names.
     */
    @RequiresReadLock
    fun viewModular(): PsiElement? = walk()?.let { ownerModular() ?: it()?.modulars()?.singleOrNull() }

    /** Whether this is a template file's Elixir, which [viewModular] names the module of. */
    @RequiresReadLock
    fun isTemplate(): Boolean = walk() != null

    /** The file of the module this template's Elixir is compiled in, as [viewModular] finds it, else the file [walk] names. */
    @RequiresReadLock
    fun viewFile(): ElixirFile? = walk()?.let { ownerModular()?.containingFile as? ElixirFile ?: it() }

    /** The `defmodule` of the module the expander names as this template's owner, `null` where it names none or isn't held yet. */
    @RequiresReadLock
    private fun ownerModular(): PsiElement? {
        if (!expanderPathOn() || DumbService.isDumb(project)) return null
        val owner = heldOwner() ?: return null
        val module = owner.compiledIn ?: return null
        val file = module.file ?: return null
        val modulars = NameIndex.modulars(project, GlobalSearchScope.fileScope(project, file), ModuleName.indexName(module.atom))

        return modulars.singleOrNull() ?: modulars.singleOrNull { it.textRange == owner.definedAt }
    }

    /**
     * Where the expander says this template's owner is compiled. Resolution asks it of every element in the template, so
     * it is kept until [ProjectModules.heldAnswers] moves; it names the file, not its PSI, which it would keep.
     */
    @RequiresReadLock
    private fun heldOwner(): ProjectModules.TemplateOwner.Module? =
        HELD_OWNER.of(this) {
            Optional.ofNullable(ExpanderWarmUp.getInstance(project).ownerHeld(this) as? ProjectModules.TemplateOwner.Module)
        }?.orElse(null)

    /**
     * How this template's Elixir finds, by the conventions of where templates sit, the file whose module it is compiled in;
     * `null` where this isn't a template file's Elixir, which Elixir compiles in another file's module. An injected
     * fragment (e.g. the Elixir root inside a ~H sigil) is a light window file, compiled where its host is.
     */
    private fun walk(): (() -> ElixirFile?)? = convention()?.let { { fileAtFirst(conventionalPaths().orEmpty()) ?: fileThatUsesEEx() } }

    /**
     * Where those conventions put the file, likeliest first, whether or not there is one; `null` where this isn't a
     * template file's Elixir.
     */
    internal fun conventionalPaths(): List<String>? =
        convention()?.let { (template, paths) -> template.parent?.let { paths(template, it) }.orEmpty() }

    /** The template file this is the Elixir of, and its type's of [CONVENTIONS]; asked by every [getContext], so it makes no path. */
    private fun convention(): Pair<VirtualFile, (VirtualFile, VirtualFile) -> List<String>>? {
        val template = virtualFile?.takeUnless { it is com.intellij.injected.editor.VirtualFileWindow } ?: return null

        return CONVENTIONS.firstOrNull { it.first == template.fileType }?.let { (_, paths) -> template to paths }
    }

    private fun fileAtFirst(paths: List<String>): ElixirFile? =
        paths.firstNotNullOfOrNull { path -> virtualFile.fileSystem.findFileByPath(path)?.let(manager::findFile) as? ElixirFile }

    private fun fileThatUsesEEx(): ElixirFile? =
        containingFile.takeIf { virtualFile.fileType == org.elixir_lang.eex.file.Type.INSTANCE }?.parent?.let { findUsesEExFile(it.files) }

    private fun findUsesEExFile(files: Array<PsiFile>): ElixirFile? =
            files.filterIsInstance<ElixirFile>().find { elixirFile ->
                usesEExFile(elixirFile)
            }

    private fun usesEExFile(file: ElixirFile): Boolean =
        file.childExpressions().filterIsInstance<Call>().any { call ->
            if (Module.`is`(call)) {
                moduleUsesEExFile(call)
            } else {
                false
            }
        }

    private fun moduleUsesEExFile(module: Call): Boolean =
            CallDefinitionClause.modularChildCalls(module).filterIsInstance<Qualified>().any { call ->
                // `function_from_file(kind, name, file, args \\ [], options \\ [])`
                if (moduleName(call.qualifier())?.name == "EEx" && call.functionName() == "function_from_file" &&
                        call.resolvedFinalArity() in 3..5 && confirms(call, "EEx", "function_from_file")) {
                    eexFunctionFromFileUsesEExFile(call)
                } else {
                    false
                }
            }

    private fun eexFunctionFromFileUsesEExFile(call: Call): Boolean =
        call.finalArguments()?.let { arguments ->
            eexFunctionFromFileArgumentUsesEExFile(arguments[2])
        } ?: false

    private fun eexFunctionFromFileArgumentUsesEExFile(argument: PsiElement): Boolean =
       when (argument) {
           is Qualified -> {
               moduleName(argument.qualifier())?.name == "Path" &&
                       argument.functionName() == "expand" &&
                       argument.resolvedFinalArity() == 2 &&
                       confirms(argument, "Path", "expand", 2) &&
                       pathExpandUsesEExFile(argument)
           }
           else -> {
               false
           }
       }

    private fun pathExpandUsesEExFile(pathExpand: Call): Boolean =
        pathExpand.finalArguments()?.let { arguments ->
            arguments[0].text == "\"${virtualFile?.name}\"" && arguments[1].text == "__DIR__"
        } ?: false

    /**
     * @return modulars owned (declared) by this element.
     */
    @RequiresReadLock
    fun modulars(): Array<StubBased<*>> {
        val stubBaseds = PsiTreeUtil.getChildrenOfType(
                this,
                StubBased::class.java
        )
        val modularList: MutableList<StubBased<*>> = ArrayList()
        if (stubBaseds != null) {
            for (stubBased in stubBaseds) {
                ProgressManager.checkCanceled()
                if (Implementation.`is`(stubBased) || Module.`is`(stubBased) || Protocol.`is`(stubBased)) {
                    modularList.add(stubBased)
                }
            }
        }
        return modularList.toTypedArray()
    }

    companion object {
        private val HELD_OWNER = HeldAnswer<Optional<ProjectModules.TemplateOwner.Module>>("org.elixir_lang.psi.ElixirFile.heldOwner")

        /** For each type of template, the paths [conventionalPaths] gives a file of it in a directory. */
        private val CONVENTIONS: List<Pair<FileType, (VirtualFile, VirtualFile) -> List<String>>> = listOf(
            org.elixir_lang.eex.file.Type.INSTANCE to { _, directory -> listOfNotNull(viewPath(directory)) },
            org.elixir_lang.leex.file.Type.INSTANCE to { template, directory -> listOf(siblingPath(template, directory, ".html.leex")) },
            org.elixir_lang.heex.file.Type.INSTANCE to { template, directory ->
                listOfNotNull(siblingPath(template, directory, ".html.heex"), embedTemplatesPath(directory), viewPath(directory))
            },
        )

        // `foo_live.html.heex` -> `foo_live.ex` in the same directory (LiveView colocated convention).
        private fun siblingPath(template: VirtualFile, directory: VirtualFile, extension: String): String =
            "${directory.path}/${template.name.removeSuffix(extension)}.ex"

        // Phoenix 1.7+ `embed_templates` convention: `controllers/page_html/index.html.heex` ->
        // `controllers/page_html.ex` (the template's parent directory name, in the grandparent directory).
        private fun embedTemplatesPath(directory: VirtualFile): String? = directory.parent?.let { "${it.path}/${directory.name}.ex" }

        // Phoenix 1.6 convention: `templates/a/b/` -> `views/a/b_view.ex`.
        private fun viewPath(directory: VirtualFile): String? {
            val templates = generateSequence(directory) { it.parent }.firstOrNull { it.name == "templates" } ?: return null
            val folders = VfsUtilCore.getRelativePath(directory, templates).orEmpty().ifEmpty { return null }

            return templates.parent?.let { "${it.path}/views/${folders}_view.ex" }
        }

        /** The file types of the files that are [isTemplate]. */
        internal val TEMPLATE_TYPES: List<FileType> = CONVENTIONS.map { it.first }
    }
}
