package org.elixir_lang.model.psi.config

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.expanderPathOn
import org.elixir_lang.expander.Env
import org.elixir_lang.expander.EnvAtom
import org.elixir_lang.expander.EnvIndex
import org.elixir_lang.expander.ExpanderWarmUp
import org.elixir_lang.expander.HeldAnswer
import org.elixir_lang.expander.ImportMatch
import org.elixir_lang.expander.LexicalAliases
import org.elixir_lang.expander.ModuleNames
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.ReceiverIndex
import org.elixir_lang.expander.SdkInputs
import org.elixir_lang.expander.TemplateRun
import org.elixir_lang.expander.findImportByNameArity
import org.elixir_lang.expander.isRooted
import org.elixir_lang.expander.mayImportSince
import org.elixir_lang.injection.sigilInjection
import org.elixir_lang.lowering.Lowering
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.call.Call

/**
 * What an element of a setting or a read names at `at`, which [place] gives. Each answer is `null`
 * while the expander's path is closed, in dumb mode, where the file's SDK gives no inputs, where the expander may not run
 * on this thread and the file's expansion isn't held, and where what is named at `at` isn't known ([env]).
 */
internal object KeyAtom {
    private val TEMPLATE_EXPANSION = HeldAnswer<Expansion>("org.elixir_lang.model.psi.config.KeyAtom.templateExpansion")

    /** The atom [key], an alias or `__MODULE__` key, names; `null` also where [at] is. */
    @RequiresReadLock
    fun of(key: PsiElement, at: PsiElement? = place(key)): String? {
        if (at == null) return null
        val expanded = expanded(at) ?: return null
        val env = env(key, at, expanded) ?: return null

        return expanded.lowering(key)?.let { lowering -> EnvAtom.of(key, env, lowering, expanded.inputs, expanded.holder, expanded.file) }
    }

    /**
     * The module [qualifier], a remote call's, names: [Named.Unknown] where it names no module, as for a
     * variable whose value isn't known; `null` where what is named there isn't known.
     */
    @RequiresReadLock
    fun receiver(qualifier: PsiElement, at: PsiElement): Named? {
        val expanded = expanded(at) ?: return null
        val indexed = expanded.indexed
        val written = indexed.takeIf { qualifier.containingFile == expanded.file }
        val env = env(qualifier, at, expanded)
        val recorded = written?.receivers?.at(qualifier) ?: ReceiverIndex.Receiver.Unreached
        if (env == null && recorded == ReceiverIndex.Receiver.Unreached) return null
        val lowering = expanded.lowering(qualifier) ?: return null

        return EnvAtom.receiver(qualifier, written, env, lowering, expanded.inputs, expanded.holder, expanded.file)
            ?.let(Named::Module)
            ?: Named.Unknown
    }

    /** What [receiver] names. */
    sealed interface Named {
        data class Module(val name: String) : Named

        data object Unknown : Named
    }

    /**
     * What the imports in [call]'s env give for an unqualified call of [name] and [arity]; `null` also where a form after
     * the expansion ended may import.
     */
    @RequiresReadLock
    fun importOf(call: Call, name: String, arity: Int, at: PsiElement): ImportMatch? =
        expanded(at)?.let { expanded ->
            val level = expanded.inputs.level

            placed(call, at, expanded)?.takeIf { it.isKnown() && it.from?.let { from -> mayImportSince(from, at, ModuleNames(level)) } != true }?.let { placed ->
                expanded.lowering(call)?.let { lowering ->
                    findImportByNameArity(lowering.lower(call).meta, name, arity, emptyList(), placed.env, level)
                }
            }
        }

    /**
     * The env that names [element], whose [place] is [at]. Past where the expansion ended it is the env there with the
     * aliases written since ([LexicalAliases.foldedOnto]). `null` where what [element] names there isn't known, and in a
     * template's file where the env [TemplateRun] reads [element] in isn't.
     */
    @RequiresReadLock
    private fun env(element: PsiElement, at: PsiElement, expanded: Expanded): Env? {
        val placed = placed(element, at, expanded) ?: return null
        val from = placed.from

        return when {
            placed.uncertain == null || expanded.lowering(element)?.let { isRooted(it.lower(element)) } == true -> placed.env
            from == null -> null
            else -> LexicalAliases.foldedOnto(placed.env, from, placed.at, element, at, expanded.inputs.level)
        }
    }

    @RequiresReadLock
    private fun placed(element: PsiElement, at: PsiElement, expanded: Expanded): EnvIndex.Placed? {
        val sigil = (at as? Sigil)?.takeIf { element.containingFile != it.containingFile }
        val reading = if (sigil != null || expanded.template != null) TemplateRun.reading(element, sigil) else null
        val placed = (reading as? TemplateRun.Reading.In)?.placed

        return if (expanded.template != null) placed else placed ?: expanded.indexed.envs.placed(at.textRange)
    }

    /** Whether the env is the one of the place, or the forms written since can be folded onto it. */
    private fun EnvIndex.Placed.isKnown(): Boolean = uncertain == null || from != null

    /**
     * Where the env that names [element] is: [element] itself, or, in a template [sigil] holds, [sigil]; `null` where the
     * template's own Elixir may change what it names.
     */
    @RequiresReadLock
    fun place(element: PsiElement, sigil: Sigil? = injectedSigil(element)): PsiElement? =
        if (sigil == null) {
            element
        } else {
            when (val reading = TemplateRun.reading(element, sigil)) {
                TemplateRun.Reading.ChangedByTemplate -> null
                is TemplateRun.Reading.In -> sigil.takeIf { reading.placed.isKnown() }
                TemplateRun.Reading.NotCompiled, TemplateRun.Reading.NotHeld -> sigil.takeUnless { TemplateRun.mayRename(element) }
            }
        }

    /**
     * What this object's answers for [file]'s elements depend on beyond [file]'s own text: its expansion's env index,
     * the same object while what the expansion read is unchanged, [Unexpanded] for a file nothing expands, or [Closed]
     * while the expander's path is closed; `null` in dumb mode, where its SDK gives no inputs, and where the expander may
     * not run on this thread and the expansion isn't held, which may yet change.
     */
    @RequiresReadLock
    fun basis(file: PsiFile): Any? =
        when (val expansion = expansion(file)) {
            is Expanded -> expansion.indexed.envs
            NotHeld -> null
            else -> expansion
        }

    /** Whether [of] asks for [file]'s expansion, held or not. */
    @RequiresReadLock
    fun expands(file: PsiFile): Boolean =
        file is ElixirFile && (asked(file.project) { file } as? Asked.Answered)?.answer is SdkInputs.Answer.Ready

    /** The template sigil [element]'s injected template is in. */
    @RequiresReadLock
    fun injectedSigil(element: PsiElement): Sigil? =
        (InjectedLanguageManager.getInstance(element.project).getInjectionHost(element) as? Sigil)?.takeIf { sigilInjection(it) != null }

    /**
     * How a file's elements are named: through its [Expanded] expansion, or, for a file nothing expands ([Unexpanded]) and
     * while the expander's path is closed ([Closed]), from its text alone.
     */
    sealed interface Expansion

    private data object Unexpanded : Expansion

    private data object Closed : Expansion

    /** Not known yet: in dumb mode, or where it isn't held and the expander may not run on this thread. */
    data object NotHeld : Expansion

    /** @property template for a template's file, how [file]'s run compiled it */
    class Expanded(
        val file: ElixirFile,
        val indexed: ProjectModules.Indexed,
        val inputs: ProjectModules.Inputs,
        val holder: ProjectModules,
        val template: TemplateRun? = null,
    ) : Expansion {
        /** The lowering of [element]'s file: [file]'s own, or a template's. */
        @RequiresReadLock
        fun lowering(element: PsiElement): Lowering? =
            when (val elementFile = element.containingFile) {
                file -> indexed.lowering
                is ElixirFile -> Lowering.held(elementFile, indexed.lowering.languageLevel)
                else -> null
            }
    }

    /** The expansion of [at]'s file, where [expansion] gives one. */
    @RequiresReadLock
    fun expanded(at: PsiElement): Expanded? = expansionAt(at) as? Expanded

    /** [expansion] of [at]'s file. */
    @RequiresReadLock
    fun expansionAt(at: PsiElement): Expansion? = at.containingFile?.let(::expansion)

    /**
     * [file]'s expansion; `null` where its SDK gives no inputs, and [NotHeld] in dumb mode and where the expander may not
     * run on this thread and the expansion isn't held, whose warm-up this then queues.
     */
    @RequiresReadLock
    private fun expansion(file: PsiFile): Expansion? =
        when (val asked = asked(file.project) { file }) {
            Asked.Closed -> Closed
            Asked.Dumb, Asked.NoFile -> NotHeld
            is Asked.Answered -> when (val answer = asked.answer) {
                is SdkInputs.Answer.Ready -> (file as? ElixirFile)?.let {
                    val indexed = ExpanderWarmUp.getInstance(file.project).indexed(it, answer.inputs) ?: return NotHeld

                    Expanded(it, indexed, answer.inputs, ProjectModules.getInstance(file.project))
                } ?: NotHeld
                SdkInputs.Answer.Template -> templateExpansion(file.originalFile)
                else -> null
            }
        }

    /**
     * The expansion of the file that compiles the template's file [template], [Unexpanded] where [TemplateRun] reads it in
     * none, and [NotHeld] where it isn't held yet. Resolution asks it of every element in the template, so any other answer
     * is kept until [ProjectModules.heldAnswers] moves.
     */
    @RequiresReadLock
    private fun templateExpansion(template: PsiFile): Expansion =
        TEMPLATE_EXPANSION.of(template) { compilingExpansion(template).takeUnless { it == NotHeld } } ?: NotHeld

    @RequiresReadLock
    private fun compilingExpansion(template: PsiFile): Expansion {
        val module = when (val owner = ExpanderWarmUp.getInstance(template.project).ownerHeld(template)) {
            null -> return NotHeld
            ProjectModules.TemplateOwner.None -> return Unexpanded
            is ProjectModules.TemplateOwner.Module -> owner.compiledIn ?: return Unexpanded
        }
        val file = module.file?.let(template.manager::findFile) ?: return Unexpanded
        val compiling = expanded(file) ?: return NotHeld
        val run = TemplateRun.of(template.virtualFile, module, compiling) ?: return Unexpanded

        return Expanded(compiling.file, compiling.indexed, compiling.inputs, compiling.holder, run)
    }

    /** What asking for a file's inputs gave: [Closed], [Dumb] and [NoFile] before the SDK is asked. */
    private sealed interface Asked {
        data object Closed : Asked

        data object Dumb : Asked

        data object NoFile : Asked

        data class Answered(val answer: SdkInputs.Answer) : Asked
    }

    /**
     * The one place the expander's path, dumb mode and the SDK's inputs are asked for the file [file] gives. The file is
     * made only once the path is open and the index is ready, so a closed path creates no PSI.
     */
    @RequiresReadLock
    private fun asked(project: Project, file: () -> PsiFile?): Asked {
        if (!expanderPathOn()) return Asked.Closed
        if (DumbService.isDumb(project)) return Asked.Dumb

        val psi = file() ?: return Asked.NoFile

        return Asked.Answered(SdkInputs.getInstance(project).inputsFor(psi))
    }

    /** What the expander reads [mixExs]'s config with, or `null` where it has none to give ([asked]). */
    @RequiresReadLock
    fun inputs(project: Project, mixExs: VirtualFile): ProjectModules.Inputs? {
        val asked = asked(project) { PsiManager.getInstance(project).findFile(mixExs) }

        return ((asked as? Asked.Answered)?.answer as? SdkInputs.Answer.Ready)?.inputs
    }

    /**
     * The config files the `:dev`, `:test` and `:prod` reads of the content [mixExs] files import, each distinct set of
     * inputs asked once; none while the expander's path is closed, in dumb mode and where no file's SDK gives inputs, and
     * none, with nothing evaluated, unless [needed]: a build may read a file the config folder doesn't hold. [needed] is
     * asked only once the path is open, so a closed one reads nothing. Where the expander may not run on this thread,
     * none unless every table is held, and the warm-up holds them.
     */
    @RequiresReadLock
    fun reachedConfigFiles(
        project: Project,
        mixExs: Collection<VirtualFile>,
        needed: () -> Boolean,
    ): kotlin.collections.Set<VirtualFile> {
        val inputs = mixExs.mapNotNullTo(LinkedHashSet()) { inputs(project, it) }
        if (inputs.isEmpty() || !needed()) return emptySet()

        val each = inputs.mapNotNull(ExpanderWarmUp.getInstance(project)::reachedConfigFiles)

        return if (each.size < inputs.size) emptySet() else each.flatMapTo(HashSet()) { it }
    }
}
