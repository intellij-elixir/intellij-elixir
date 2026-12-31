package org.elixir_lang.model.psi

import com.ericsson.otp.erlang.OtpErlangLong
import com.ericsson.otp.erlang.OtpErlangRangeException
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.NameArity
import org.elixir_lang.declaration.Capabilities
import org.elixir_lang.expander.specialForm
import org.elixir_lang.language_level.ElixirLanguageFeature.DIALYZER_ATTRIBUTE_CHECKED
import org.elixir_lang.language_level.ElixirLanguageLevel
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.psi.Alias
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirTuple
import org.elixir_lang.psi.Quotable
import org.elixir_lang.psi.QuotableKeywordPair
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.name.Function.DEFOVERRIDABLE
import org.elixir_lang.psi.call.name.Function.IMPORT
import org.elixir_lang.psi.call.name.Module.KERNEL
import org.elixir_lang.psi.impl.ElixirPsiImplUtil.moduleAttributeName
import org.elixir_lang.psi.impl.KeywordEntry
import org.elixir_lang.psi.impl.call.confirms
import org.elixir_lang.psi.impl.call.finalArguments
import org.elixir_lang.psi.impl.call.keywordArgumentEntries
import org.elixir_lang.psi.impl.elements
import org.elixir_lang.psi.impl.entryNamed
import org.elixir_lang.psi.impl.keywordAtom
import org.elixir_lang.psi.impl.keywordElements
import org.elixir_lang.psi.impl.keywordEntry
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses

/**
 * The shared `name: arity` keyword-pair construct: a [QuotableKeywordPair] whose key names a
 * function/macro and whose value is its arity. It recurs across several Elixir directives, each of
 * which is a distinct [Host]:
 *
 *  - `import Mod, only: [name: arity]` / `except: [name: arity]` ([Host.IMPORT_ONLY]/[Host.IMPORT_EXCEPT])
 *  - `@compile inline: [name: arity]` ([Host.COMPILE_INLINE])
 *  - `@dialyzer {:nowarn_function, name: arity}` ([Host.DIALYZER])
 *  - `defoverridable name: arity` ([Host.DEFOVERRIDABLE])
 *
 * This is the single place that *recognizes* and *extracts* the construct; resolution to a
 * `FunctionSymbol` (or, for `defoverridable`, a `Callback`) lives in
 * [org.elixir_lang.model.psi.function.FunctionArityKeywordPairReference], and reverse Find-Usages in
 * [ElixirSymbolUsageSearcher].
 *
 * Host detection is deliberately **syntactic** (`Call.functionName()` / module-attribute name) rather
 * than going through `Import.is`/`Overridable.is`, whose `Call.isCalling(KERNEL, ...)` resolution
 * requires `Kernel` to be resolvable - many test fixtures (and real edited buffers) don't include a
 * `kernel.ex`, yet the construct must still be recognized.
 */
object FunctionArityKeywordPair {
    enum class Host(private val takesMacros: Boolean) {
        IMPORT_ONLY(true),
        IMPORT_EXCEPT(true),
        COMPILE_INLINE(false),
        DIALYZER(false),
        DEFOVERRIDABLE(true);

        /** Whether an entry can name a definition of [capabilities]: no macro in `@compile inline:` or `@dialyzer`. */
        fun takes(capabilities: Capabilities): Boolean = takesMacros || !capabilities.compileTime

        /** Whether an entry can be [nameArity] at [level]: an `import` brings in no special form. */
        internal fun takes(nameArity: NameArity, level: ElixirLanguageLevel): Boolean =
            this != IMPORT_ONLY || !specialForm(nameArity.name, nameArity.arity, level)
    }

    /**
     * A single recognized `name: arity` keyword pair, together with the directive ([host]/[hostCall])
     * that governs it and the extracted [name]/[arity].
     */
    data class Occurrence(
        val pair: QuotableKeywordPair,
        val host: Host,
        val hostCall: Call,
        val name: String,
        val arity: Int
    ) {
        /** The keyword key's range, absolute in the file. */
        val keyRange: TextRange get() = pair.keywordKey.textRange
    }

    /** An entry as [pair] writes it: its [name], and its [arity] where that is an integer. */
    data class Written(val pair: QuotableKeywordPair, val name: String, val arity: Int?)

    /**
     * One list of `name: arity` entries, that [hostCall], a directive of [host], reads.
     *
     * @property elements what is written in it, whether or not each is an entry yet
     * @property nested whether `@dialyzer` holds it only as Dialyzer reads it, which Elixir's own check refuses
     */
    class Entries internal constructor(
        private val host: Host,
        private val hostCall: Call,
        private val elements: List<PsiElement>,
        private val nested: Boolean = false,
    ) {
        /** The elements that name the modules whose definitions the entries name; `null` for [hostCall]'s own module. */
        @get:RequiresReadLock
        val modules: List<PsiElement>?
            get() = when (host) {
                Host.IMPORT_ONLY, Host.IMPORT_EXCEPT -> Alias.moduleNamesIn(hostCall).orEmpty()
                Host.COMPILE_INLINE, Host.DIALYZER, Host.DEFOVERRIDABLE -> null
            }

        /** Whether an entry of it can name a definition of [capabilities]. */
        fun takes(capabilities: Capabilities): Boolean = host.takes(capabilities)

        /** Whether an entry of it can be [nameArity] at [level]. */
        internal fun takes(nameArity: NameArity, level: ElixirLanguageLevel): Boolean = host.takes(nameArity, level)

        /** Whether Elixir refuses the list at [level] for the lists it is nested in, whatever it holds. */
        internal fun refused(level: ElixirLanguageLevel): Boolean = nested && DIALYZER_ATTRIBUTE_CHECKED.isSufficient(level)

        /** Whether a module attribute can hold it, or an entry of it: `import` takes only a literal list. */
        internal val takesAttributes: Boolean
            get() = when (host) {
                Host.IMPORT_ONLY, Host.IMPORT_EXCEPT -> false
                Host.COMPILE_INLINE, Host.DIALYZER, Host.DEFOVERRIDABLE -> true
            }

        /** The entries written in it, those whose value is no arity too. */
        @RequiresReadLock
        internal fun written(): List<Written> = elements.mapNotNull { (it as? QuotableKeywordPair)?.let(::written) }

        /** The entries written in it. */
        @RequiresReadLock
        internal fun occurrences(): List<Occurrence> = written().mapNotNull(::occurrence)

        /** What the elements but [element] name, each written `name: arity` or `{:name, arity}`. */
        @RequiresReadLock
        internal fun namedBeside(element: PsiElement): Set<NameArity> =
            elements.filter { it != element }.mapNotNull { it.keywordEntry() }.mapNotNullTo(HashSet()) { entry ->
                (entry.value as? Quotable)?.let(::arityFromValue)?.let { NameArity(entry.name, it) }
            }

        /** [pair], one of its elements, as an entry; `null` where its key isn't literal or its value isn't an arity. */
        @RequiresReadLock
        internal fun occurrence(pair: QuotableKeywordPair): Occurrence? = written(pair)?.let(::occurrence)

        private fun written(pair: QuotableKeywordPair): Written? =
            pair.keywordAtom()?.let { Written(pair, it, arityFromValue(pair.keywordValue)) }

        private fun occurrence(written: Written): Occurrence? =
            written.arity?.let { Occurrence(written.pair, host, hostCall, written.name, it) }

        internal fun holds(element: PsiElement): Boolean = element in elements
    }

    /**
     * Classify [pair] as a function-arity keyword pair, or `null` if it is not one (value is not an
     * integer arity, or it is not inside a recognized directive).
     */
    @RequiresReadLock
    fun classify(pair: QuotableKeywordPair): Occurrence? = entriesHolding(pair)?.occurrence(pair)

    /**
     * The list [element] is directly in, as an entry or where one can stand: not inside a value, another call or a
     * tuple's first element. `null` where it is in none.
     */
    @RequiresReadLock
    fun entriesHolding(element: PsiElement): Entries? =
        generateSequence(element.parent) { it.parent }
            .takeWhile { it !is PsiFile }
            .filterIsInstance<Call>()
            .firstNotNullOfOrNull(::entriesOf)
            ?.firstOrNull { it.holds(element) }

    /**
     * The function-arity keyword-pair [Occurrence] the [leaf] participates in **through its key**, or
     * `null`. A leaf inside the *value* (e.g. the arity literal, or a call in a `do: expr` value) is
     * not a key occurrence.
     */
    @RequiresReadLock
    fun at(leaf: PsiElement): Occurrence? {
        val pair = generateSequence(leaf) { it.parent }
            .takeWhile { it !is PsiFile }
            .filterIsInstance<QuotableKeywordPair>()
            .firstOrNull()
            ?: return null
        if (!PsiTreeUtil.isAncestor(pair.keywordKey, leaf, false)) return null
        return classify(pair)
    }

    /**
     * All function-arity keyword-pair occurrences governed by [hostCall] (i.e. whose nearest recognized
     * host is [hostCall]). Cheap for non-host calls: returns immediately unless [hostCall] is itself a
     * potential host.
     */
    @RequiresReadLock
    fun occurrencesIn(hostCall: Call): List<Occurrence> = entriesOf(hostCall).orEmpty().flatMap(Entries::occurrences)

    /** The entries of the lists [hostCall] reads, as [occurrencesIn] gives them, and those whose value is no arity. */
    @RequiresReadLock
    fun writtenIn(hostCall: Call): List<Written> = entriesOf(hostCall).orEmpty().flatMap(Entries::written)

    private fun isImport(call: Call): Boolean = call.functionName() == IMPORT

    private fun isDefoverridable(call: Call): Boolean =
        call.functionName() == DEFOVERRIDABLE && confirms(call, KERNEL, DEFOVERRIDABLE, 1)

    private fun attributeName(call: Call): String? =
        (call as? AtUnqualifiedNoParenthesesCall<*>)?.let { moduleAttributeName(it) }

    /** The lists [hostCall] reads; `null` where it is none of the directives that read one. */
    private fun entriesOf(hostCall: Call): List<Entries>? =
        when {
            isDefoverridable(hostCall) ->
                listOfNotNull(argument(hostCall)?.let { Entries(Host.DEFOVERRIDABLE, hostCall, it.keywordElements() ?: listOf(it)) })

            // `import` reads the first `only:` and the first `except:`.
            isImport(hostCall) -> {
                val options = hostCall.keywordArgumentEntries()

                listOfNotNull(
                    options.entryNamed("only")?.let { entriesIn(it, Host.IMPORT_ONLY, hostCall) },
                    options.entryNamed("except")?.let { entriesIn(it, Host.IMPORT_EXCEPT, hostCall) },
                )
            }

            attributeName(hostCall) == "@compile" ->
                options(hostCall).filter { it.name == "inline" }.map { entriesIn(it, Host.COMPILE_INLINE, hostCall) }

            attributeName(hostCall) == "@dialyzer" -> dialyzerEntries(hostCall)

            else -> null
        }

    private fun entriesIn(option: KeywordEntry, host: Host, hostCall: Call): Entries =
        Entries(host, hostCall, elementsOf(option.value, option.element))

    /**
     * The elements of the list an [option]'s [value] gives: its own, or, in a tuple, `{:inline, foo: 1}`, the value itself,
     * as Elixir reads a pair written there as a list.
     */
    private fun elementsOf(value: PsiElement, option: PsiElement): List<PsiElement> =
        value.keywordElements() ?: listOf(value).takeIf { option is ElixirTuple }.orEmpty()

    /** The options an attribute's [hostCall] writes: `{:name, value}` alone, or each entry of a list, however nested. */
    private fun options(hostCall: Call): List<KeywordEntry> =
        argument(hostCall)?.flattened().orEmpty().mapNotNull(PsiElement::keywordEntry)

    /**
     * The list each option of a `@dialyzer` [hostCall] gives, an option being named by a warning or a list of them. Dialyzer
     * reads a list in any of its lists as part of it.
     */
    private fun dialyzerEntries(hostCall: Call): List<Entries> {
        val argument = argument(hostCall) ?: return emptyList()
        val direct = argument.keywordElements() ?: listOf(argument)

        return argument.flattened().mapNotNull { option ->
            val named = option.keywordEntry()
            val value = named?.value ?: valueOfNames(option) ?: return@mapNotNull null
            val written = elementsOf(value, option)
            val elements = written.flatMap { it.flattened() }

            Entries(Host.DIALYZER, hostCall, elements, nested = named == null || option !in direct || elements != written)
        }
    }

    /** What `{[:name, ...], value}` gives each of its names; `null` where [option] isn't one. */
    private fun valueOfNames(option: PsiElement): PsiElement? =
        (option as? ElixirTuple)?.elements()?.takeIf { it.size == 2 && it.first().keywordElements() != null }?.last()

    /** What this list holds, each list in it read as part of it; this element alone where it is no list. */
    private fun PsiElement.flattened(): List<PsiElement> = keywordElements()?.flatMap { it.flattened() } ?: listOf(this)

    /** The one argument of [hostCall]; `null` where it has none or more. */
    private fun argument(hostCall: Call): PsiElement? =
        hostCall.finalArguments()?.singleOrNull()?.stripAccessExpressionAndParentheses()

    /** The arity named by [keywordValue], or `null` if the value is not an integer literal. */
    private fun arityFromValue(keywordValue: Quotable): Int? =
        (ElementLowering.quote(keywordValue) as? OtpErlangLong)?.let {
            try {
                it.intValue()
            } catch (_: OtpErlangRangeException) {
                null
            }
        }
}
