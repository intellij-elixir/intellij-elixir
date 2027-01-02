package org.elixir_lang.psi

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangDouble
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangObject
import com.ericsson.otp.erlang.OtpErlangString
import com.ericsson.otp.erlang.OtpErlangTuple
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiNamedElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.isAncestor
import com.intellij.psi.util.parents
import com.intellij.usageView.UsageViewNodeTextLocation
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.concurrency.ThreadingAssertions
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Arity
import org.elixir_lang.Name
import org.elixir_lang.NameArity
import org.elixir_lang.NameArityInterval
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.beam.psi.isLeftOutByImport
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.importedArities
import org.elixir_lang.declaration.Reach
import org.elixir_lang.expander.interpreter.smallInt
import org.elixir_lang.expander.specialForm
import org.elixir_lang.language_level.ElixirLanguageFeature.DIGITS_IN_SIGIL_NAMES
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_ONLY_SIGILS
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_ONLY_SIGILS_READS_SIGIL_NAMES
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_VALIDATES_EXCEPT_FIRST
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.language_level.ElixirLanguageLevelResolver
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.call.name.Function.IMPORT
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.ENTRANCE
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.keywordElements
import org.elixir_lang.psi.impl.siblingExpressions
import org.elixir_lang.psi.scope.Recording
import org.elixir_lang.psi.scope.reachedThrough
import org.elixir_lang.structure_view.element.Delegation
import java.math.BigInteger

/**
 * An `import` call
 */
object Import {
    /**
     * The options of the `import` a definition was reached through. The walk admits a definition when any arity it
     * covers is admitted; a use of one arity checks that arity against this.
     */
    val FILTER = Key<Filter>("Import.FILTER")

    /** What a module exports, or what an `import` of it brings in: its functions and its macros. */
    data class Imports(val functions: Set<NameArity>, val macros: Set<NameArity>) {
        fun of(macro: Boolean): Set<NameArity> = if (macro) macros else functions
    }

    /** An option term as the compiler reads it once the options are expanded. */
    sealed class Term {
        data class Atom(val name: String) : Term()

        data class Integer(val value: BigInteger) : Term()

        /** @property bytes `null` where the content isn't known */
        class Binary(val bytes: ByteArray?) : Term()

        /** @property tail what follows a `|` in the last element, as in `[h | t]` */
        data class List(val elements: kotlin.collections.List<Term>, val tail: Term? = null) : Term()

        /** A two-element tuple, as each keyword pair is. */
        data class Pair(val first: Term, val second: Term) : Term()

        /** A tuple of any other size, whose elements are known: `{}`, `{a}`, `{a, b, c}`. */
        data class Tuple(val elements: kotlin.collections.List<Term>) : Term()

        /**
         * An expression as AST: a variable, a pinned variable, one `returns_boolean/1` holds of, a generator, or any
         * other node.
         */
        data class Node(val kind: Kind) : Term() {
            enum class Kind { VARIABLE, PIN, BOOLEAN, GENERATOR, OTHER }
        }

        /** A float. Readers type it as a float, so no value of another kind is one. */
        data object NonTuple : Term()

        /** A call that isn't expanded where the term is read, such as `unquote(x)`, `@attr` or a macro. */
        data object Unexpanded : Term()

        /** The value of this list's first `{key, _}` pair, as `lists:keyfind/3` finds it. */
        fun keyfind(key: String): Term? =
            (this as? List)?.elements?.firstNotNullOfOrNull { element ->
                (element as? Pair)?.takeIf { (it.first as? Atom)?.name == key }?.second
            }

        /** Whether this is, or holds, a list with a `|` tail, or a read that isn't expanded. */
        fun hasUnknownPart(): Boolean {
            ProgressManager.checkCanceled()

            return when (this) {
                Unexpanded -> true
                is List -> tail != null || elements.any(Term::hasUnknownPart)
                is Pair -> first.hasUnknownPart() || second.hasUnknownPart()
                else -> false
            }
        }

        /** Whether this option's key can't be told: it, or a pair's key, is unexpanded. */
        fun hasUnknownKey(): Boolean = this == Unexpanded || (this is Pair && first == Unexpanded)
    }

    /**
     * The `elixir_expand:validate_opts/5` error for [options] of a directive taking [allowed]: `unsupported_option`
     * for a pair whose key isn't allowed, or `options_are_not_keyword` when [options] isn't a list.
     */
    fun optionsError(options: Term, allowed: Collection<String>): String? =
        when (options) {
            is Term.List ->
                "unsupported_option".takeIf {
                    options.elements.any { element ->
                        element is Term.Pair && (element.first as? Term.Atom)?.name !in allowed
                    }
                }
            Term.Unexpanded -> null
            else -> "options_are_not_keyword"
        }

    /**
     * What an `import`'s options bring in, as the compiler of a language level reads them: the first `only:` and the
     * first `except:`, an `only:` list or its `:functions`, `:macros` or `:sigils`, and no name starting with `_`
     * unless an `only:` list names it.
     */
    sealed class Filter {
        abstract fun admits(name: Name, arity: Arity, macro: Boolean): Boolean

        protected abstract fun namedArities(name: Name): Collection<Arity>

        fun admits(name: Name, arityInterval: ArityInterval, macro: Boolean): Boolean =
            arities(name, arityInterval).any { admits(name, it, macro) }

        /** The arities of [arityInterval] this filter can tell apart. */
        fun arities(name: Name, arityInterval: ArityInterval): IntRange {
            // Every arity above those the options name and the sigil arity is admitted alike, so the first stands for all.
            val maximum = arityInterval.maximum
                ?: ((namedArities(name) + arityInterval.minimum + SIGIL_ARITY).max() + 1)

            return arityInterval.minimum..maximum
        }

        fun imports(exports: Imports): Imports =
            Imports(
                exports.functions.filterTo(mutableSetOf()) { admits(it.name, it.arity, false) },
                exports.macros.filterTo(mutableSetOf()) { admits(it.name, it.arity, true) },
            )

        /** An unsupported option, an `only:` list with `except:`, or a value `only:` or `except:` does not take. */
        class Invalid(val error: Error) : Filter() {
            /** @property atom the error's reason, as `elixir_import` raises it */
            enum class Error(val kind: String, val atom: String) {
                UNSUPPORTED_OPTION("unsupported_option", "unsupported_option"),
                ONLY_AND_EXCEPT_GIVEN("only_and_except_given", "only_and_except_given"),
                INVALID_ONLY("invalid_option only", "invalid_option"),
                INVALID_EXCEPT("invalid_option except", "invalid_option"),
            }

            override fun admits(name: Name, arity: Arity, macro: Boolean): Boolean = false

            override fun namedArities(name: Name): Collection<Arity> = emptyList()
        }

        /** An `only:` list: exactly what it names, `_` names included. */
        private class Only(private val nameArities: Set<NameArity>) : Filter() {
            override fun admits(name: Name, arity: Arity, macro: Boolean): Boolean =
                NameArity(name, arity) in nameArities

            override fun namedArities(name: Name): Collection<Arity> =
                nameArities.filter { it.name == name }.map { it.arity }
        }

        /**
         * No options, `except:` alone, or a selector with or without `except:`. With `except:`, a kind [prior] brings
         * in keeps what it brought in less `except:`, and the selector's own rule is not applied to it.
         */
        internal class Selecting(
            private val selector: Selector?,
            private val except: Set<NameArity>?,
            private val prior: Imports?,
            private val languageLevel: ElixirLanguageLevel,
        ) : Filter() {
            override fun admits(name: Name, arity: Arity, macro: Boolean): Boolean {
                if (selector?.selects(macro) == false) return false

                val nameArity = NameArity(name, arity)
                val priorOfKind = prior?.of(macro)?.takeIf { except != null && it.isNotEmpty() }
                val selected = priorOfKind?.let { nameArity in it }
                    ?: (!name.startsWith("_") && (selector != Selector.SIGILS || isSigil(name, arity, languageLevel)))

                return selected && nameArity !in except.orEmpty()
            }

            override fun namedArities(name: Name): Collection<Arity> =
                listOfNotNull(except, prior?.functions, prior?.macros)
                    .flatten()
                    .filter { it.name == name }
                    .map { it.arity }

            companion object {
                /** Whether a definition of [name] and [arity] is a sigil's, as [Selector.SIGILS] takes one at [languageLevel]. */
                fun isSigil(name: Name, arity: Arity, languageLevel: ElixirLanguageLevel): Boolean {
                    if (!name.startsWith(SIGIL_PREFIX)) return false

                    val letters = name.removePrefix(SIGIL_PREFIX)

                    return if (IMPORT_ONLY_SIGILS_READS_SIGIL_NAMES.isSufficient(languageLevel)) {
                        val digits = DIGITS_IN_SIGIL_NAMES.isSufficient(languageLevel)

                        arity == SIGIL_ARITY &&
                            ((letters.length == 1 && letters[0] in 'a'..'z') ||
                                (letters.isNotEmpty() && letters[0] in 'A'..'Z' &&
                                    letters.drop(1).all { it in 'A'..'Z' || (digits && it in '0'..'9') }))
                    } else {
                        letters.length == 1 && (letters[0] in 'a'..'z' || letters[0] in 'A'..'Z')
                    }
                }
            }
        }

        /** What [filter] admits at [languageLevel] but the special forms, which an `import` can't bring in. */
        internal class WithoutSpecialForms(
            private val filter: Filter,
            private val languageLevel: ElixirLanguageLevel,
        ) : Filter() {
            override fun admits(name: Name, arity: Arity, macro: Boolean): Boolean =
                filter.admits(name, arity, macro) && !specialForm(name, arity, languageLevel)

            override fun namedArities(name: Name): Collection<Arity> = filter.namedArities(name)
        }

        /** A selector `only:` names in place of a list. */
        enum class Selector {
            FUNCTIONS,
            MACROS,
            SIGILS;

            fun selects(macro: Boolean): Boolean =
                when (this) {
                    FUNCTIONS -> !macro
                    MACROS -> macro
                    SIGILS -> true
                }
        }

        /**
         * What [of] reads from an `import`'s options.
         *
         * @property selector the `only:` selector, or `null` when `only:` is a list or not given
         * @property only the `only:` list as written, duplicates included, or `null` when it isn't a valid one
         * @property except the `except:` list as written, duplicates included, or `null` when it isn't a valid one
         * @property decided whether no unknown part of the options could change [filter]: none is read before the
         *   check that gives it
         */
        class Options(
            val filter: Filter,
            val selector: Selector?,
            val only: List<NameArity>?,
            val except: List<NameArity>?,
            val decided: Boolean,
        )

        companion object {
            private const val SIGIL_ARITY = 2

            /**
             * The filter an `import`'s [options], expanded, make at [languageLevel], checked as that level's
             * `elixir_import` checks them. [prior] is what an earlier `import` of the same module in scope brings in,
             * which `except:` subtracts from, or `null` when there is none.
             */
            fun of(options: Term.List, languageLevel: ElixirLanguageLevel, prior: Imports?): Options {
                // An unknown option could be `only:` or `except:`, unless a known one is unsupported.
                val unknownOption = options.elements.any(Term::hasUnknownKey)

                if (optionsError(options, OPTIONS) != null) {
                    val known = Term.List(options.elements.filterNot(Term::hasUnknownKey))

                    return invalid(
                        Invalid.Error.UNSUPPORTED_OPTION,
                        !unknownOption || optionsError(known, OPTIONS) != null,
                    )
                }

                val only = options.keyfind("only")
                val except = options.keyfind("except")
                val exceptList = (except as? Term.List)?.let(::nameArities)
                val exceptInvalid = except != null && except != Term.Unexpanded && exceptList == null
                val exceptFirst = IMPORT_VALIDATES_EXCEPT_FIRST.isSufficient(languageLevel)
                val onlyUnknown = only?.hasUnknownPart() == true
                val exceptUnknown = except?.hasUnknownPart() == true
                // From 1.17 `except:` is read before `only:` is checked.
                val onlyDecided = !unknownOption && !(exceptFirst && exceptUnknown)

                if (exceptInvalid && exceptFirst) return invalid(Invalid.Error.INVALID_EXCEPT, !unknownOption)

                val selector = when (only) {
                    null, Term.Unexpanded, is Term.List -> null
                    else -> when ((only as? Term.Atom)?.name) {
                        "functions" -> Selector.FUNCTIONS
                        "macros" -> Selector.MACROS
                        "sigils" -> Selector.SIGILS.takeIf { IMPORT_ONLY_SIGILS.isSufficient(languageLevel) }
                        else -> null
                    } ?: return invalid(Invalid.Error.INVALID_ONLY, onlyDecided)
                }

                if (only is Term.List) {
                    val onlyList = nameArities(only) ?: return invalid(Invalid.Error.INVALID_ONLY, onlyDecided)
                    val filter = if (except == null) {
                        Only(onlyList.toSet())
                    } else {
                        Invalid(Invalid.Error.ONLY_AND_EXCEPT_GIVEN)
                    }

                    return Options(filter, null, onlyList, null, onlyDecided && !onlyUnknown)
                }

                return when {
                    exceptInvalid -> invalid(Invalid.Error.INVALID_EXCEPT, !unknownOption && !onlyUnknown)
                    only == Term.Unexpanded -> Options(Only(emptySet()), null, null, exceptList, false)
                    else -> {
                        val filter = Selecting(selector, exceptList?.toSet(), prior, languageLevel)

                        Options(filter, selector, null, exceptList, !unknownOption && !exceptUnknown)
                    }
                }
            }

            private fun invalid(error: Invalid.Error, decided: Boolean) =
                Options(Invalid(error), null, null, null, decided)

            /**
             * `ensure_keyword_list/1`: the `name: arity` pairs of [list], or `null` when it holds anything else. An
             * element that is or holds [Term.Unexpanded] is skipped, as is an arity no [Arity] can hold.
             */
            private fun nameArities(list: Term.List): List<NameArity>? =
                list.takeIf { it.tail == null }?.elements?.mapNotNull { element ->
                    val name = ((element as? Term.Pair)?.first as? Term.Atom)?.name
                    val arity = ((element as? Term.Pair)?.second as? Term.Integer)?.value

                    when {
                        element == Term.Unexpanded -> null
                        element is Term.Pair && Term.Unexpanded in listOf(element.first, element.second) -> null
                        name == null || arity == null -> return null
                        else -> smallInt(arity)?.let { NameArity(name, it) }
                    }
                }

            private const val SIGIL_PREFIX = "sigil_"

            /**
             * The filter [importCall]'s options make at [languageLevel]. [prior] is what an earlier `import` of the
             * same module in scope brings in, which `except:` subtracts from, or `null` when there is none. A call
             * as a value, such as `unquote(x)`, `@attr` or a macro, is not followed.
             */
            @RequiresReadLock
            fun of(importCall: Call, languageLevel: ElixirLanguageLevel, prior: Imports?): Filter {
                ThreadingAssertions.assertReadAccess()

                val options = importCall.finalArguments()
                    ?.takeIf { it.size == 2 }
                    ?.last()
                    ?.keywordElements()
                    .orEmpty()
                    // Not `keywordOptions()`: an option whose key isn't a literal atom still reaches `optionsError`
                    .filterIsInstance<Quotable>()
                    .filter { it is QuotableKeywordPair || it is ElixirTuple }
                    .map { term(ElementLowering.quote(it)) }

                return of(Term.List(options), languageLevel, prior).filter
            }

            /**
             * [quoted] as an option term, where a call, which quotes to `{name, meta, arguments}`, isn't expanded, nor
             * is broken code, which quotes to `{:__cursor__, meta, []}`.
             */
            private fun term(quoted: OtpErlangObject): Term =
                when (quoted) {
                    is OtpErlangAtom -> Term.Atom(quoted.atomValue())
                    is OtpErlangLong -> Term.Integer(quoted.bigIntegerValue())
                    is OtpErlangBinary -> Term.Binary(quoted.binaryValue())
                    // A charlist.
                    is OtpErlangString ->
                        Term.List(
                            quoted.stringValue().codePoints().toArray().map { Term.Integer(BigInteger.valueOf(it.toLong())) }
                        )
                    is OtpErlangList ->
                        if (quoted.lastTail == null) Term.List(quoted.elements().map(::term)) else NODE
                    is OtpErlangTuple ->
                        when (quoted.arity()) {
                            2 -> Term.Pair(term(quoted.elementAt(0)), term(quoted.elementAt(1)))
                            3 ->
                                when {
                                    quoted.elementAt(2) is OtpErlangAtom -> Term.Node(Term.Node.Kind.VARIABLE)
                                    quoted.elementAt(0) in LITERALS -> NODE
                                    else -> Term.Unexpanded
                                }
                            else -> NODE
                        }
                    is OtpErlangDouble -> Term.NonTuple
                    else -> NODE
                }

            private val NODE = Term.Node(Term.Node.Kind.OTHER)

            /** The keys `import` takes. */
            internal val OPTIONS = listOf("only", "except", "warn")

            /** A tuple or map written out, which quotes like a call but is a value no option takes. */
            private val LITERALS = listOf(OtpErlangAtom("{}"), OtpErlangAtom("%{}"))
        }
    }

    @JvmStatic
    fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

    /**
     * Whether `call` is an `import Module` or `import Module, opts` call
     */
    @JvmStatic
    fun `is`(call: SyntacticCall): Boolean = call.isCalling(KERNEL, IMPORT) && call.resolvedFinalArity() in 1..2

    @JvmStatic
    @RequiresReadLock
    fun treeWalkUp(
        importCall: Call,
        resolveState: ResolveState,
        keepProcessing: (PsiElement, ResolveState) -> Boolean
    ): Boolean {
        ThreadingAssertions.assertReadAccess()

        var accumulatedKeepProcessing = true

        if (walks(importCall, resolveState)) {
            val blockImports = blockImports(importCall)
            val modulars = blockImports.first { it.call == importCall }.modulars

            if (modulars.isNotEmpty()) {
                val importCallResolveState = Recording
                    .enter(
                        resolveState, "IMPORT", importCall, stops = false, absorbs = true,
                        gate = { walks(importCall, it) }, reach = ::reached
                    )
                    .putVisitedElement(importCall)
                    .let(::reached)
                val languageLevel = ElixirLanguageLevelResolver.languageLevelFor(importCall)

                for (modular in modulars) {
                    ProgressManager.checkCanceled()
                    val filter = filter(importCall, listOf(modular), languageLevel)
                    val filtered = { state: ResolveState -> state.put(FILTER, filter) }
                    // One imported module stops at a `false` and answers `true` (`takeWhile { it }.lastOrNull() ?: true`).
                    val childResolveState = Recording
                        .enter(
                            importCallResolveState.putVisitedElement(modular), "IMPORTED", modular, stops = true,
                            absorbs = true, childGate = if (modular is Call) ::walksChild else null, reach = filtered
                        )
                        .let(filtered)

                    accumulatedKeepProcessing =
                        treeWalkUpImportedModular(modular, filter, languageLevel, childResolveState, keepProcessing)

                    if (!accumulatedKeepProcessing) {
                        break
                    }
                }
            }
        }

        return accumulatedKeepProcessing
    }

    /**
     * Don't descend back into `import` when the entrance is the alias to the `import` like `MyAlias` in `import MyAlias`,
     * nor when a later `import` of the same module has replaced or narrowed it by the entrance.
     */
    private fun walks(importCall: Call, resolveState: ResolveState): Boolean {
        val entrance = resolveState.get(ENTRANCE)

        return !importCall.isAncestor(entrance) && !isReimportedBefore(importCall, entrance)
    }

    /**
     * Decided by where the entrance sits in [importCall]'s block, never by what the walk has reached, as every `import`
     * in a module body is walked whatever the entrance. An entrance outside the block, such as in a block a macro's
     * `quote` unquotes, comes after none. So does a callable table's seed, so the table records the `import` and its
     * replay decides.
     */
    private fun isReimportedBefore(importCall: Call, entrance: PsiElement?): Boolean {
        val block = importCall.parent
        val anchor = entrance?.parents(withSelf = true)?.firstOrNull { it.parent == block } ?: return false
        val anchorStart = anchor.textRange.startOffset

        if (anchorStart <= importCall.textRange.startOffset) return false

        val blockImports = blockImports(importCall)
        val index = blockImports.indexOfFirst { it.call == importCall }
        val modulars = blockImports[index].modulars

        return blockImports.drop(index + 1).any { later ->
            later.call.textRange.endOffset <= anchorStart && later.modulars.any { it in modulars }
        }
    }

    /**
     * The filter [importCall] applies at [languageLevel] to the module of its that [reached] enters first, which admits no
     * special form, built on what the `import`s of that module before it bring in, or with no prior when [reached] enters
     * none.
     */
    @RequiresReadLock
    fun filter(importCall: Call, reached: List<PsiElement>, languageLevel: ElixirLanguageLevel): Filter {
        val blockImports = blockImports(importCall)
        val modulars = blockImports.first { it.call == importCall }.modulars
        val modular = reached.firstNotNullOfOrNull { element -> modulars.firstOrNull { it.isAncestor(element) } }

        val prior = modular?.let { prior(blockImports, importCall, it, languageLevel) }

        // Not in `prior`: an `import` of special forms alone still leaves `except:` something to subtract from.
        return Filter.WithoutSpecialForms(Filter.of(importCall, languageLevel, prior), languageLevel)
    }

    /** An `import` in a block, with the modules it imports. */
    private class BlockImport(val call: Call, val modulars: Set<PsiNamedElement>)

    /**
     * The `import`s in [importCall]'s block, in source order. They are resolved together because a compiled module's
     * PSI can differ between two resolutions.
     */
    private fun blockImports(importCall: Call): List<BlockImport> {
        val block = importCall.parent

        return CachedValuesManager.getCachedValue(block) {
            val until = expanderAnswers(block)
            val blockImports = block.firstChild
                ?.siblingExpressions()
                .orEmpty()
                .filterIsInstance<Call>()
                .filter { `is`(it) }
                .map { BlockImport(it, Alias.modularsNamedBy(it)) }
                .toList()

            CachedValueProvider.Result.create(blockImports, until)
        }
    }

    /**
     * What the `import`s of [modular] before [importCall] in [blockImports] bring in, each built from what the one
     * before left, or `null` when there is none. An `import` in an enclosing block is not looked for, though Elixir
     * chains it.
     */
    private fun prior(
        blockImports: List<BlockImport>,
        importCall: Call,
        modular: PsiNamedElement,
        languageLevel: ElixirLanguageLevel
    ): Imports? {
        val earlier = blockImports.takeWhile { it.call != importCall }.filter { modular in it.modulars }

        if (earlier.isEmpty()) return null

        val exports = exports(modular, languageLevel)

        return earlier.fold(null as Imports?) { prior, blockImport ->
            Filter.of(blockImport.call, languageLevel, prior).imports(exports)
        }
    }

    private fun reached(resolveState: ResolveState): ResolveState = resolveState.reachedThrough(Reach.IMPORT)

    private fun walksChild(resolveState: ResolveState, child: PsiElement): Boolean = !resolveState.hasBeenVisited(child)

    private fun treeWalkUpImportedModular(
        importedModular: PsiElement,
        filter: Filter,
        languageLevel: ElixirLanguageLevel,
        resolveState: ResolveState,
        keepProcessing: (PsiElement, ResolveState) -> Boolean
    ): Boolean =
        when (importedModular) {
            is Call -> treeWalkUpImportedModular(importedModular, filter, resolveState, keepProcessing)
            is BeamModule -> treeWalkUpImportedModular(importedModular, filter, languageLevel, resolveState, keepProcessing)
            else -> true
        }

    private fun treeWalkUpImportedModular(
        importedModular: Call,
        filter: Filter,
        resolveState: ResolveState,
        keepProcessing: (PsiElement, ResolveState) -> Boolean
    ): Boolean =
        CallDefinitionClause.modularChildCalls(importedModular)
            .asSequence()
            .filter { walksChild(resolveState, it) }
            .map {
                ProgressManager.checkCanceled()
                treeWalkUpImportedModularChildExpression(filter, it, resolveState, keepProcessing)
            }
            .takeWhile { it }
            .lastOrNull()
            ?: true

    private fun treeWalkUpImportedModular(
        importedModular: BeamModule,
        filter: Filter,
        languageLevel: ElixirLanguageLevel,
        resolveState: ResolveState,
        keepProcessing: (PsiElement, ResolveState) -> Boolean
    ): Boolean =
        importedModular
            .callDefinitions()
            .map {
                ProgressManager.checkCanceled()
                treeWalkUpImportedModularChildExpression(filter, it, languageLevel, resolveState, keepProcessing)
            }
            .takeWhile { it }
            .lastOrNull()
            ?: true

    private fun treeWalkUpImportedModularChildExpression(
        filter: Filter,
        importedCall: Call,
        resolveState: ResolveState,
        keepProcessing: (Call, ResolveState) -> Boolean
    ): Boolean =
        export(importedCall, resolveState)
            ?.takeIf { it.isAdmittedBy(filter) }
            ?.let { keepProcessing(importedCall, resolveState) }
            ?: true

    private fun treeWalkUpImportedModularChildExpression(
        filter: Filter,
        importedCall: BeamCallDefinition,
        languageLevel: ElixirLanguageLevel,
        resolveState: ResolveState,
        keepProcessing: (PsiElement, ResolveState) -> Boolean
    ): Boolean =
        export(importedCall, languageLevel)
            ?.takeIf { it.isAdmittedBy(filter) }
            ?.let { keepProcessing(importedCall, resolveState) }
            ?: true

    /**
     * The arities of [definition] that the `import` the walk reached it through brings in, as
     * [org.elixir_lang.declaration.Visible.importedArities] gives them.
     */
    @RequiresReadLock
    fun importedArities(definition: Call, state: ResolveState): Set<Arity>? {
        ThreadingAssertions.assertReadAccess()

        val filter = state.get(FILTER) ?: return null

        return export(definition, state)?.importedArities(filter)
    }

    /** A definition an `import` of its module can bring in: a public one, with a delegation as a function. */
    private class Export(val nameArityInterval: NameArityInterval, val macro: Boolean) {
        fun isAdmittedBy(filter: Filter): Boolean =
            filter.admits(nameArityInterval.name, nameArityInterval.arityInterval, macro)

        fun importedArities(filter: Filter): Set<Arity>? =
            importedArities(nameArityInterval.arityInterval.arityKnowledge()) {
                filter.admits(nameArityInterval.name, it, macro)
            }
    }

    private fun export(child: Call, resolveState: ResolveState): Export? =
        when {
            CallDefinitionClause.`is`(child) ->
                importedCapabilities(child)?.let { capabilities ->
                    CallDefinitionClause.nameArityInterval(child, resolveState)?.let { Export(it, capabilities.compileTime) }
                }
            Delegation.`is`(child) ->
                Delegation.declaration(child, resolveState)?.let { declaration ->
                    importedCapabilities(declaration)?.let { capabilities ->
                        declaration.nameArityInterval()?.let { Export(it, capabilities.compileTime) }
                    }
                }
            else -> null
        }

    private fun export(definition: BeamCallDefinition, languageLevel: ElixirLanguageLevel): Export? =
        importedCapabilities(definition, languageLevel)?.let { Export(definition.nameArityInterval, it.compileTime) }

    /** [clause]'s capabilities when an `import` of its module brings it in, else `null`. */
    @RequiresReadLock
    internal fun importedCapabilities(clause: Call): Capabilities? =
        CallDefinitionClause.capabilities(clause)?.takeIf { it.public }

    /** [declaration]'s capabilities when an `import` of its module brings it in, else `null`. */
    private fun importedCapabilities(declaration: Declaration): Capabilities? =
        declaration.capabilities.takeIf { it.public }

    /** [definition]'s capabilities when an `import` of its module in a file at [languageLevel] brings it in, else `null`. */
    @RequiresReadLock
    internal fun importedCapabilities(definition: BeamCallDefinition, languageLevel: ElixirLanguageLevel): Capabilities? =
        definition.capabilities.takeIf { it.public && !definition.isLeftOutByImport(languageLevel) }

    /** Whether an `import` of [child]'s module brings [child] in: a public definition clause, or a delegation. */
    @RequiresReadLock
    internal fun imports(child: Call): Boolean = export(child, ResolveState.initial()) != null

    /** Whether an `import` of [definition]'s module in a file at [languageLevel] brings it in. */
    @RequiresReadLock
    internal fun imports(definition: BeamCallDefinition, languageLevel: ElixirLanguageLevel): Boolean =
        export(definition, languageLevel) != null

    /** The definitions of [modular] that an `import` of it in a file at [languageLevel] brings in, unmapped. */
    @RequiresReadLock
    internal fun importedDefinitions(modular: PsiElement, languageLevel: ElixirLanguageLevel): List<PsiElement> =
        when (modular) {
            is Call -> CallDefinitionClause.modularChildCalls(modular).filter { imports(it) }
            is BeamModule -> modular.callDefinitions().filter { imports(it, languageLevel) }
            else -> emptyList()
        }

    private fun exports(modular: PsiNamedElement, languageLevel: ElixirLanguageLevel): List<Export> =
        when (modular) {
            is Call -> CallDefinitionClause.modularChildCalls(modular).mapNotNull { export(it, ResolveState.initial()) }
            is BeamModule -> modular.callDefinitions().mapNotNull { export(it, languageLevel) }
            else -> emptyList()
        }

    /** What this filter brings in of [exports], at each arity of each that it can tell apart. */
    private fun Filter.imports(exports: List<Export>): Imports {
        fun nameArities(macro: Boolean): Set<NameArity> =
            exports.filter { it.macro == macro }.flatMapTo(mutableSetOf()) { export ->
                val (name, arityInterval) = export.nameArityInterval

                arities(name, arityInterval).map { NameArity(name, it) }
            }

        return imports(Imports(nameArities(macro = false), nameArities(macro = true)))
    }

    fun elementDescription(call: Call, location: ElementDescriptionLocation): String? =
        when {
            location === UsageViewTypeLocation.INSTANCE -> "import"
            location === UsageViewNodeTextLocation.INSTANCE -> call.text
            else -> null
        }
}
