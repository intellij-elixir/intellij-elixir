package org.elixir_lang.expander

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.descendantsOfType
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArity
import org.elixir_lang.code_insight.completion.inOriginalFile
import org.elixir_lang.declaration.Uncertain
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.Lowering
import org.elixir_lang.lowering.textStamp
import org.elixir_lang.model.psi.config.KeyAtom
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.Sigil
import org.elixir_lang.psi.Unquote
import org.elixir_lang.psi.__MODULE__
import org.elixir_lang.psi.__module__.enclosingInFile
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.qualification.Qualified
import org.elixir_lang.psi.impl.call.CallImpl
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.isModuleAttributeNameElement
import org.elixir_lang.psi.isUnquoteSplicingArgument
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * The run of [file], which compiles a template, with [inputs]. Elixir compiles a template sigil where it is, and a
 * template's file where a call compiles it, so the template's Elixir is read in the env there, [placed].
 *
 * @param compiledAt where the sigil is, or each call that compiles the template's file
 * @param holdsTemplate whether the expansion of each of [compiledAt] is known to hold the template's own Elixir
 * @param template the template's file, `null` for a sigil
 */
internal class TemplateRun private constructor(
    val file: ElixirFile,
    val inputs: ProjectModules.Inputs,
    val indexed: ProjectModules.Indexed,
    private val placed: EnvIndex.Placed,
    result: Lazy<ExpansionResult?>,
    private val compiledAt: List<TextRange>,
    private val holdsTemplate: Boolean,
    private val template: VirtualFile?,
) {
    /** The result of the module that compiles the template, `null` outside a module. */
    val result: ExpansionResult? by result

    /** Where [file] first compiles the template. */
    val range: TextRange get() = compiledAt.first()

    /** How an element of a template is read. */
    sealed interface Reading {
        /** In [placed]'s env, in [run], in which a macro compiled the template. */
        class In(val run: TemplateRun, val placed: EnvIndex.Placed) : Reading

        /** What compiles the template isn't held yet. */
        data object NotHeld : Reading

        /** Nothing is known to have compiled the template: no run is read, or no macro compiled it in that run. */
        data object NotCompiled : Reading

        /** The template's own Elixir may change what the element names, in a way that isn't read. */
        data object ChangedByTemplate : Reading
    }

    /** Whether the template's file has an edit that isn't saved, which the run didn't read. */
    private val isEdited: Boolean get() = template != null && FileDocumentManager.getInstance().isFileModified(template)

    /** Whether the run saw an alias or an import change. */
    private val sawAChange: Boolean get() = !holdsTemplate || compiledAt.any(indexed.envs::renames)

    /** Whether every name in the template is read in [placed]: the run read it all as it is now, and nothing in it changed one. */
    private val keepsNames: Boolean get() = !isEdited && !sawAChange && compiledAt.all(indexed.envs::finished)

    /** Whether [module] may be required somewhere in the template, as [EnvIndex.mayRequire] has it. */
    fun mayRequire(module: String): Boolean =
        isEdited || !holdsTemplate || compiledAt.any { indexed.envs.mayRequire(it, module) }

    /** What a call in the template does to the env it is called in. */
    private enum class Effect {
        /** None, or what [aliasStore] says. */
        NONE,

        /** It is a macro's, whose expansion leaves another env. */
        CHANGES,

        /** The expander can't expand it. */
        OPAQUE,

        /**
         * It is a macro's of the template's own module, which only that module's run expands, or this thread can't expand
         * it.
         */
        UNKNOWN,
    }

    /**
     * What a template's own Elixir does to the names after it: where it first may change an alias, as [aliasStore] says,
     * or bring in a function or macro, and the env each macro [run]'s env brings in leaves.
     */
    private class OwnElixir(template: PsiFile, private val run: TemplateRun?, private val level: ElixirLanguageLevel) {
        private val holder = ProjectModules.getInstance(template.project)

        private val lowering by lazy { Lowering.held(template as ElixirFile, level) }

        /** What [expanded] gave for each element, and the env it was expanded in. */
        private val expansions = ConcurrentHashMap<PsiElement, Pair<Env, Env?>>()

        private val names = ModuleNames(level) { name ->
            if (run == null) {
                LexicalAliases.named(name, level)?.let { LexicalAliases.Named(it.module, known = true) }
            } else {
                envAt(run, name)?.let { LexicalAliases.named(name, it, level) }
            }
        }

        /** The calls that leave another env, up to [unknown]. */
        private val changing = ArrayList<Call>()

        /** Where the first call the expander can't expand starts. */
        private var opaque: Int? = null

        /** Where the first call that may leave another env, which isn't known, starts. */
        val unknown: Int? = run?.let {
            template.startOfFirst { call ->
                when (envAt(run, call)?.let { effect(run, call, it) }) {
                    Effect.NONE -> false
                    Effect.CHANGES -> false.also { changing += call }
                    Effect.OPAQUE -> false.also { opaque = opaque ?: call.textRange.startOffset }
                    Effect.UNKNOWN, null -> true
                }
            }
        }

        // Read here and not where first asked, which may be on a thread that can't expand what [names] needs.
        private val aliasesChange: Int? = template.startOfFirst { it.isUnknown() || aliasStore(it, names) != AliasStore.NONE }
        private val namesBroughtIn: Int? = template.startOfFirst { it.isUnknown() || mayBringNamesIn(it) }

        /** What [call] does to [env], the one it is called in. */
        @RequiresReadLock
        private fun effect(run: TemplateRun, call: Call, env: Env): Effect {
            val name = call.functionName()?.takeUnless { call.isModuleAttributeNameElement() } ?: return Effect.NONE
            val called = NameArity(name, Unquote.arity(call).singleOrNull() ?: return Effect.OPAQUE)
            val module = if (call is Qualified) {
                names.named(call.qualifier())?.module?.takeIf { callRequires(it, env, requiredMeta = false) }
            } else {
                when (val match = findImportByNameArity(LIST_META, called.name, called.arity, emptyList(), env, level)) {
                    is ImportMatch.Macro -> match.receiver
                    ImportMatch.None -> env.module
                    else -> null
                }
            }

            return when {
                module == null || module in Env.defaultRequires(level) -> Effect.NONE
                module == env.module ->
                    if (run.result?.table?.get(called)?.kind?.macro == true) Effect.UNKNOWN else Effect.NONE
                !ExpanderThreads.mayExpand() -> Effect.UNKNOWN.also { ExpanderWarmUp.getInstance(run.file.project).declined() }
                isMacro(module, called.name, called.arity, required = true, { holder.exports(run.file, it, run.inputs) }, level) == false ->
                    Effect.NONE
                // Expanded as written, it would be a call with the splice as one argument.
                call.primaryArguments().orEmpty().any { it?.isUnquoteSplicingArgument() == true } -> Effect.OPAQUE
                else -> when (expanded(run, if (CallImpl.isPipedInto(call)) call.parent else call, env)) {
                    null -> Effect.OPAQUE
                    env -> Effect.NONE
                    else -> Effect.CHANGES
                }
            }
        }

        /**
         * The env [written] leaves once expanded in [env]; `null` where its expansion goes no further, or it wasn't
         * expanded yet and this thread can't.
         */
        @RequiresReadLock
        private fun expanded(run: TemplateRun, written: PsiElement, env: Env): Env? {
            expansions[written]?.let { (from, to) -> if (from === env) return to }
            if (!ExpanderThreads.mayExpand()) return null.also { ExpanderWarmUp.getInstance(run.file.project).declined() }
            val lowered = lowering.lower(written)
            val expansion = holder.expand(lowered, env, run.inputs, run.file, clauses = { holder.clauses(run.file, it, run.inputs) })

            return (expansion as? Expansion.Expanded)?.env.also { expansions[written] = env to it }
        }

        /**
         * [envAt] [element], uncertain past a call the expander can't expand where the run saw a change. Where it saw none,
         * nothing says that call makes one: `render_slot(@x)` can't be expanded outside the template's own expansion.
         */
        @RequiresReadLock
        fun placedAt(element: PsiElement): EnvIndex.Placed? =
            run?.let { envAt(it, element) }?.let { env ->
                EnvIndex.Placed(env, Uncertain.OPAQUE.takeIf { run.sawAChange && opaque.isBefore(element.textRange.startOffset) })
            }

        /**
         * The env at [element] as the statements before it in scope that hold a call of [changing] leave it; `null`
         * where one's isn't known.
         */
        @RequiresReadLock
        private fun envAt(run: TemplateRun, element: PsiElement): Env? {
            val before = changing.filter { it.textRange.startOffset < element.textRange.startOffset }
            if (before.isEmpty()) return run.placed.env

            return earlierInScope(element)
                .filter { statement -> before.any { statement.textRange.contains(it.textRange) } }
                .toList()
                .asReversed()
                .fold(run.placed.env as Env?) { env, statement -> env?.let { expanded(run, statement, it) } }
        }

        /**
         * Whether it may change what [written], or, where that is `null`, an unqualified name, names at [offset], other than
         * as [placedAt] has it.
         */
        @RequiresReadLock
        fun changedBefore(written: PsiElement?, offset: Int): Boolean =
            when (val root = written?.let(::innermost)) {
                is QualifiableAlias -> changesAliasesBefore(offset)
                is Call -> !__MODULE__.`is`(root) && namesBroughtIn.isBefore(offset)
                null -> namesBroughtIn.isBefore(offset)
                else -> false
            }

        /** Whether it may change what an alias names at [offset], other than as [placedAt] has it. */
        @RequiresReadLock
        fun changesAliasesBefore(offset: Int): Boolean = aliasesChange.isBefore(offset)

        /** The innermost qualifier of [written], or itself where it has none. */
        private tailrec fun innermost(written: PsiElement): PsiElement =
            if (written is Qualified) innermost(written.qualifier().stripAccessExpressionAndParentheses()) else written

        /**
         * Whether [call] reaches `import` or `use`, or may reach a macro that expands to one: one [aliasStore] doesn't know,
         * or any of a module named through an alias the template may have changed.
         */
        private fun mayBringNamesIn(call: Call): Boolean {
            if (importsNames(call, names)) return true
            // Up to there [aliasStore] knows each call, and what each alias names.
            val known = aliasesChange ?: return false
            val start = call.textRange.startOffset

            return start >= known &&
                (aliasStore(call, names) == AliasStore.MAY_STORE || start > known && innermost(call) is QualifiableAlias)
        }

        // The calls come in pre-order, so none after the first starts before it.
        private fun PsiFile.startOfFirst(changes: (Call) -> Boolean): Int? =
            descendantsOfType<Call>().firstOrNull(changes)?.textRange?.startOffset

        private fun Call.isUnknown(): Boolean = textRange.startOffset == unknown

        private fun Int?.isBefore(offset: Int): Boolean = this != null && this < offset
    }

    companion object {
        /**
         * The run of the file [sigil] is in, the file completion copied where that is a copy; `null` while the expander's
         * path is closed, in dumb mode, where that file's SDK gives no inputs, and where the run isn't held and the
         * expander may not run on this thread, whose warm-up this then queues.
         */
        @RequiresReadLock
        fun of(sigil: Sigil): TemplateRun? {
            val written = sigil.inOriginalFile()

            return KeyAtom.expanded(written)?.let { of(written, it) }
        }

        /** The run of the file [written], a sigil in no copy of its file, is in, whose expansion [expanded] is. */
        private fun of(written: PsiElement, expanded: KeyAtom.Expanded): TemplateRun? {
            // Where the sigil is in a template's file, that file's own code isn't what the run's offsets are of.
            if (expanded.template != null) return null
            val placed = expanded.indexed.envs.placed(written.textRange)
            val result = lazy { expanded.indexed.resultAt(written.textRange, placed.env) }

            return TemplateRun(
                expanded.file,
                expanded.inputs,
                expanded.indexed,
                placed,
                result,
                listOf(written.textRange),
                holdsTemplate = true,
                template = null,
            )
        }

        /**
         * The run that compiled the template's file [template], where [module] is the one it was compiled in and
         * [compiling] is the expansion of that module's file; `null` where nothing in it compiles [template], or where two
         * calls do in envs of other aliases or imports.
         */
        fun of(template: VirtualFile, module: ProjectModules.CompiledIn, compiling: KeyAtom.Expanded): TemplateRun? {
            val indexed = compiling.indexed
            val readers = indexed.compilersOf(template).filter { it.module == module }
            val env = readers.firstOrNull()?.env?.takeIf { first -> readers.all { it.env.namesAs(first) } } ?: return null
            // A template's calls are its function's, which code that reads the file in the module's body is outside of.
            val compiled = env.copy(function = env.function ?: IN_TEMPLATE)

            return TemplateRun(
                compiling.file,
                compiling.inputs,
                indexed,
                EnvIndex.Placed(compiled, null),
                lazy { indexed.resultFor(template, module) },
                readers.map { it.call }.distinct(),
                holdsTemplate = readers.all { it.parser == FileReader.Parser.MACRO },
                template = template,
            )
        }

        /** The function a template compiled in its module's body is read in: nothing asks which it is. */
        private val IN_TEMPLATE = NameArity("template", 1)

        /**
         * How [element], in the template [sigil] holds, or in a template's file where that is `null`, is read: the one
         * place that is decided. [name] is what is read there: an alias, a call, or `null` for every name in scope, or,
         * [inTag], for the alias of a component's tag, which no element writes.
         */
        @RequiresReadLock
        fun reading(element: PsiElement, sigil: Sigil?, name: PsiElement? = element, inTag: Boolean = false): Reading {
            val written = name?.stripAccessExpressionAndParentheses()
            if (written !is ElixirAtom && isElsewhere(element)) return Reading.ChangedByTemplate
            val host = sigil?.inOriginalFile()
            val expansion = KeyAtom.expansionAt(host ?: element)
            if (expansion == KeyAtom.NotHeld) return Reading.NotHeld
            val expanded = expansion as? KeyAtom.Expanded ?: return Reading.NotCompiled
            val run = if (host == null) {
                expanded.template
            } else {
                of(host, expanded)?.takeIf { it.indexed.envs.expandedAsMacro(it.range) }
            } ?: return Reading.NotCompiled
            if (run.keepsNames || isNamedAlone(written)) return Reading.In(run, run.placed)
            val own = ownElixir(element.containingFile, run)
            val offset = element.textRange.startOffset

            return if (if (inTag) own.changesAliasesBefore(offset) else own.changedBefore(written, offset)) {
                Reading.ChangedByTemplate
            } else {
                own.placedAt(element)?.let { Reading.In(run, it) } ?: Reading.ChangedByTemplate
            }
        }

        /**
         * Whether the template's own Elixir may change what [element] names, by its text alone, where [reading] gives
         * [Reading.NotCompiled] or [Reading.NotHeld]. Neither says so, as this reads every call in the template.
         */
        @RequiresReadLock
        fun mayRename(element: PsiElement): Boolean {
            val written = element.stripAccessExpressionAndParentheses()

            return !isNamedAlone(written) &&
                ownElixir(element.containingFile, run = null).changedBefore(written, element.textRange.startOffset)
        }

        /** Whether [written] is an atom or `__MODULE__`, neither of which is named through an alias or an import. */
        private fun isNamedAlone(written: PsiElement?): Boolean =
            written is ElixirAtom || written is Call && __MODULE__.`is`(written)

        /** Whether [element] is in a `quote` or a module the template writes, whose code isn't run with the template's. */
        private fun isElsewhere(element: PsiElement): Boolean = enclosingInFile(element, SyntacticCall::of) != null

        /**
         * [template]'s [OwnElixir] in [run], or with no run its module names each as the module [LexicalAliases.named] gives,
         * known or not. The last one read is kept on [template], but not where it may know less than on another thread.
         */
        private fun ownElixir(template: PsiFile, run: TemplateRun?): OwnElixir {
            val kept = CachedValuesManager.getCachedValue(template) {
                CachedValueProvider.Result.create(
                    AtomicReference<Pair<EnvIndex?, OwnElixir>?>(),
                    ProjectModules.getInstance(template.project).heldAnswers,
                    textStamp(template),
                )
            }
            val envs = run?.indexed?.envs
            kept.get()?.takeIf { (keptEnvs, _) -> keptEnvs === envs }?.let { (_, own) -> return own }

            return OwnElixir(template, run, run?.inputs?.level ?: ElixirLanguageLevelResolver.languageLevelFor(template))
                .also { if (it.unknown == null || ExpanderThreads.mayExpand()) kept.set(envs to it) }
        }
    }
}
