package org.elixir_lang.documentation

import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.beam.chunk.beam_documentation.docs.documented.Doc
import org.elixir_lang.beam.chunk.beam_documentation.docs.documented.MarkdownByLanguage
import org.elixir_lang.beam.term.inspect
import org.elixir_lang.code_insight.definition
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.SameFunction
import org.elixir_lang.declaration.StructField
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.model.psi.callback.Callback
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.ElixirAtomKeyword
import org.elixir_lang.psi.ElixirBlockList
import org.elixir_lang.psi.ElixirDoBlock
import org.elixir_lang.psi.ElixirStab
import org.elixir_lang.psi.ModuleAttribute.isTypeName
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.QuotableKeywordList
import org.elixir_lang.psi.arityKnowledge
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.impl.headAtomValue
import org.elixir_lang.psi.impl.identifierName
import org.elixir_lang.psi.impl.prevSiblingSequence
import org.elixir_lang.structure_view.element.CallDefinitionHead
import org.elixir_lang.structure_view.element.CallDefinitionSpecification

/**
 * What hides a function or macro from its module's docs, where Quick Documentation can say: [because] is the reason the
 * line it shows gives, as HTML, `null` where nothing but the doc Elixir recorded says it.
 */
enum class Hiding(val because: String?) {
    DOC_FALSE("<code>@doc false</code>"),
    IMPL("a callback implementation (<code>@impl</code>) with no <code>@doc</code>"),
    UNDERSCORE("its name starts with an underscore and it has no <code>@doc</code>"),
    UNSTATED(null)
}

/** What the documentation of one declaration holds; [module] is `null` where the module is not known, as in a `quote`. */
sealed class FetchedDocs(open val module: String?) {
    /** A callback's [heads], one for each clause it is declared in, and its [doc], `null` where it has none. */
    data class CallbackDocumentation(override val module: String?, val heads: List<String>, val doc: String?) :
        FetchedDocs(module) {
        val heading: Heading get() = Heading(titles = emptyList(), specs = emptyList(), heads)
    }

    data class FunctionOrMacroDocumentation(
        override val module: String?,
        val deprecated: OtpErlangObject?,
        val doc: Doc?,
        val specs: List<String>,
        val heads: List<String>,
        val titles: List<String> = emptyList(),
        /** What hides the function, where [doc] is hidden. */
        val hiding: Hiding? = null,
        /** The callbacks the function implements, each `Behaviour.name/arity` as Elixir writes it. */
        val callbacks: List<String> = emptyList()
    ) : FetchedDocs(module) {
        val heading: Heading get() = Heading(titles, specs, heads)

        /**
         * These docs, written by a definition that replaced [earlier]'s of the same function: Elixir keeps the earlier's
         * doc where this writes none, and its metadata beneath this one's (`Module.compile_doc/6`).
         */
        fun replacing(earlier: FunctionOrMacroDocumentation?): FunctionOrMacroDocumentation =
            earlier?.let { copy(deprecated = deprecated ?: it.deprecated, doc = doc ?: it.doc) } ?: this

        fun merge(other: FunctionOrMacroDocumentation): FunctionOrMacroDocumentation {
            assert(module == other.module)

            val deprecated = mergeDeprecated(this.deprecated, other.deprecated)
            val doc = Doc.merge(this.doc, other.doc)
            val specs = this.specs + other.specs
            val heads = headsOf(listOf(this, other))

            return FunctionOrMacroDocumentation(
                module,
                deprecated,
                doc,
                specs,
                heads
            )
        }

        companion object {
            private val logger = Logger.getInstance(FunctionOrMacroDocumentation::class.java)

            /** The heads of declarations of one function, in order, each once: a bodiless head and a clause may be written alike. */
            fun headsOf(documentation: List<FunctionOrMacroDocumentation>): List<String> =
                documentation.flatMap { it.heads }.distinct()

            private fun mergeDeprecated(first: OtpErlangObject?, second: OtpErlangObject?): OtpErlangObject? =
                if (first != null) {
                    if (second != null) {
                        logger.error(
                            "Don't know how to merge deprecated metadata (${inspect(first)}) and ${
                                inspect(
                                    second
                                )
                            })"
                        )

                        null
                    } else {
                        first
                    }
                } else {
                    second
                }
        }
    }

    /** Every function of one name in a module, ascending by arity: an [Entry] each, as default arguments cover several arities of one. */
    data class Arities(override val module: String?, val entries: List<Entry>) : FetchedDocs(module) {
        /** One function's documentation, from the module's [otherCopy]th other copy where the module has several. */
        data class Entry(val arities: ArityInterval, val documentation: FunctionOrMacroDocumentation, val otherCopy: Int = 0) {
            /** Names this entry in a link to it. */
            val id: String get() = "arity-${arities.definition().first}" + if (otherCopy == 0) "" else "-copy-$otherCopy"
        }

        /** Whether there are several entries, so each is linked to its own anchor. */
        val linked: Boolean get() = entries.size > 1

        /** The entry for the function used at [arity], if there is one. */
        fun entryAt(arity: Int): Entry? = entries.firstOrNull { arity in it.arities }

        companion object {
            /**
             * Whether a function is listed: every one from [inside] its module, else those [exported] and not [hidden], and
             * always the one [used]. One [generated], as `defexception`'s functions are, is listed only where it is used.
             */
            fun listed(inside: Boolean, exported: Boolean, hidden: Boolean, used: Boolean, generated: Boolean = false): Boolean =
                used || (!generated && (inside || (exported && !hidden)))
        }
    }

    /**
     * What heads the documentation of a function: Elixir's signature for each arity it covers ([titles]), then each
     * `@spec`, then the head of each declaration as written. Where no signature is known, the heads stand in for it.
     */
    class Heading(val titles: List<String>, val specs: List<String>, val heads: List<String>) {
        /** What names the function: its signatures, else its heads. */
        private val names: List<String> get() = titles.ifEmpty { heads }

        /** Appends the heading to a definition block, each name linked to the anchor [link] when one is given. */
        fun appendTo(html: StringBuilder, link: String?) {
            for (name in names.map(StringUtil::escapeXmlEntities)) {
                if (link != null) html.append("<a href=\"#").append(link).append("\">").append(name).append("</a>") else html.append(name)
                html.append("\n")
            }

            for (spec in specs) html.append("  @spec ").append(StringUtil.escapeXmlEntities(spec)).append("\n")

            if (titles.isNotEmpty()) {
                for (head in heads) html.append("  ").append(StringUtil.escapeXmlEntities(head)).append("\n")
            }
        }

        /** Appends the anchor [id] to a content block, with the names it is linked from. */
        fun appendAnchorTo(html: StringBuilder, id: String) {
            html.append("<a id=\"").append(id).append("\"></a><b>")
                .append(names.joinToString("<br>", transform = StringUtil::escapeXmlEntities))
                .append("</b>")
        }
    }

    /**
     * @property moduledoc the `@moduledoc`; `null` where the module has none to show
     * @property fields the fields of the struct the module defines
     */
    data class ModuleDocumentation(
        override val module: String?,
        val moduledoc: String?,
        val fields: List<StructField> = emptyList()
    ) : FetchedDocs(module)

    data class TypeDocumentation(override val module: String?, val head: String, val typedoc: String) :
        FetchedDocs(module)
}

private const val DEPRECATED = "deprecated"
private const val DOC = "doc"
private const val IMPL = "impl"
private const val SPEC = "spec"

/** The attributes that a callback doesn't take, so those above one are the next definition's. */
private val DEFINITION_ATTRIBUTE_NAMES: Set<String> = setOf(DEPRECATED, IMPL, SPEC)

/** Whether an `@doc` that is not metadata is written above [call]: `false` hides the function, which says something. */
@RequiresReadLock
internal fun writesDoc(call: Call): Boolean = DeclarationAttributes.of(call).writesDoc

/**
 * The `@doc`, `@deprecated`, `@impl` and `@spec` written above a declaration, read once: [doc] is the `@doc` that
 * stands, and [hidesDoc] whether it is `false`, which hides the function from documentation.
 */
internal class DeclarationAttributes private constructor(
    private val attributeListByName: Map<String, List<AtUnqualifiedNoParenthesesCall<*>>>,
    private val doc: AtUnqualifiedNoParenthesesCall<*>?,
    val hidesDoc: Boolean
) {
    /** Whether an `@doc` that is not metadata is written: `false` hides the function, which says something. */
    val writesDoc: Boolean get() = doc != null

    /** The text of the `@doc` that stands, `null` where none is written or it can't be read. */
    val docText: String?
        @RequiresReadLock
        get() = doc?.moduleAttributeValue()?.documentationMarkdownText()

    /** Whether the `@doc` written, if any, can be read: one whose value is another attribute can't, which is not no doc. */
    val docReadable: Boolean
        @RequiresReadLock
        get() = doc == null || hidesDoc || docText != null

    /**
     * Whether the `@impl` that stands, the last one written, marks the function a callback, and so hides it where no doc
     * is written: `true` or a module, an alias or an atom as Erlang's `:gen_server` is, does, and `false` says it is none
     * (`Module.preprocess_attribute/2`); `null` where none is written, or its value can't be read.
     */
    val implemented: Boolean?
        @RequiresReadLock
        get() = attributeListByName[IMPL]?.firstOrNull()?.moduleAttributeValue()?.let(::marksCallback)

    /**
     * The docs these write for the declaration, shown with [head], in [module]: of its `@spec`s, those that specify
     * [function], the declarations that give it its arities, and all of them where it has none.
     */
    @RequiresReadLock
    fun documentation(module: String?, head: String?, function: List<Declaration>): FetchedDocs.FunctionOrMacroDocumentation {
        val deprecated = attributeListByName[DEPRECATED]?.firstOrNull()?.moduleAttributeValue()?.documentationMarkdownText()
            ?.let { OtpErlangBinary(it.toByteArray()) }
        val markdown = docText?.let { MarkdownByLanguage.english(it) }
        val specs = attributeListByName[SPEC]?.filter { function.isEmpty() || specifies(it, function) }.moduleAttributeValueTextList()

        return FetchedDocs.FunctionOrMacroDocumentation(module, deprecated, markdown, specs, listOfNotNull(head))
    }

    companion object {
        /**
         * The attributes written above a declaration [call]. Its [standing] `@doc` is the doc, and `@doc nil` writes no
         * doc, so the function keeps any it replaced (`Module.compile_doc/6`).
         */
        @RequiresReadLock
        fun of(call: Call): DeclarationAttributes {
            val attributeListByName = callDefinitionAttributeListByName(call)
            val doc = attributeListByName[DOC]
                ?.let(::standing)
                ?.takeUnless { it.moduleAttributeValue()?.let(AtomName::of) == "nil" }

            return DeclarationAttributes(attributeListByName, doc, doc?.moduleAttributeValue()?.let(AtomName::of) == "false")
        }
    }
}

/**
 * Whether [spec], a `@spec`, specifies the function that [function] declares, which it names with one of its arities
 * (`Kernel.Typespec`); `true` where the name it gives isn't an atom that can be read, as `unquote(name)` isn't.
 */
@RequiresReadLock
private fun specifies(spec: AtUnqualifiedNoParenthesesCall<*>, function: List<Declaration>): Boolean {
    val (name, arities) = CallDefinitionSpecification.specification(spec)
        ?.let(CallDefinitionSpecification::specificationType)
        ?.takeIf { headAtomValue(it) != null }
        ?.let { CallDefinitionHead.nameArityInterval(it, ResolveState.initial()) }
        ?: return true

    return function.any { it.sameFunction(name, arities.arityKnowledge()) != SameFunction.NO }
}

/** Whether [impl], the value of an `@impl`, is `true` or a module, an alias or an atom, not `false`; `null` for any other value. */
@RequiresReadLock
private fun marksCallback(impl: PsiElement): Boolean? =
    when (impl) {
        is QualifiableAlias -> true
        is ElixirAtom, is ElixirAtomKeyword -> AtomName.of(impl)?.takeIf { it != "nil" }?.let { it != "false" }
        else -> null
    }

/**
 * The one of [docs], `@doc`s or `@typedoc`s written above one declaration, nearest first, that stands: the nearest, but a
 * keyword list only sets metadata beside the doc and replaces nothing.
 */
@RequiresReadLock
internal fun standing(docs: Iterable<AtUnqualifiedNoParenthesesCall<*>>): AtUnqualifiedNoParenthesesCall<*>? =
    docs.firstOrNull { it.moduleAttributeValue() !is QuotableKeywordList }

/**
 * Whether [element] declares a function, macro or callback, each of which takes the `@doc` written above it. A later
 * clause of a callback declares nothing new, and takes none (`Kernel.Typespec`).
 */
@RequiresReadLock
internal fun takesDoc(element: PsiElement): Boolean =
    element is Call && when (sourceFor(Feature.DOCUMENTATION).declaredForm(element)) {
        null -> false
        Form.CALLBACK -> !isLaterClause(element)
        else -> true
    }

/** Whether [element] declares a function or macro. */
@RequiresReadLock
private fun isDefinition(element: PsiElement): Boolean =
    element is Call && SourceFileDocsHelper.functionForm(element) != null

/** Whether [element] declares a type, which takes the `@typedoc` written above it (`Kernel.Typespec`). */
@RequiresReadLock
internal fun takesTypedoc(element: PsiElement): Boolean =
    element is AtUnqualifiedNoParenthesesCall<*> && isTypeName(element.atIdentifier.identifierName())

private fun callDefinitionAttributeListByName(callDefinitionCall: Call): Map<String, List<AtUnqualifiedNoParenthesesCall<*>>> =
    attributesAbove(callDefinitionCall, setOf(DOC), ::takesDoc) +
        attributesAbove(callDefinitionCall, DEFINITION_ATTRIBUTE_NAMES, ::isDefinition)

/** The attributes called one of [names] above [call], nearest first, back to the first declaration that [takes] them. */
@RequiresReadLock
internal fun attributesAbove(
    call: Call,
    names: Set<String>,
    takes: (PsiElement) -> Boolean
): Map<String, List<AtUnqualifiedNoParenthesesCall<*>>> =
    call
        .prevSiblingSequence()
        .drop(1)
        .takeWhile { !takes(it) }
        .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
        .filter { it.atIdentifier.identifierName() in names }
        .groupBy { it.atIdentifier.identifierName() }

private fun isLaterClause(callback: Call): Boolean =
    callback is AtUnqualifiedNoParenthesesCall<*> && callbackClauses(callback).first() != callback

/**
 * The `@callback`s of [attribute]'s module that declare the callback it declares, in order: one of the same kind, name
 * and arity is another clause of it, unless it is [in another branch][inDifferentBranches]. [attribute] alone where what it declares, or its module, is not known.
 */
@RequiresReadLock
internal fun callbackClauses(attribute: AtUnqualifiedNoParenthesesCall<*>): List<AtUnqualifiedNoParenthesesCall<*>> {
    val declared = Callback.fromModuleAttribute(attribute).ifEmpty { return listOf(attribute) }

    return enclosingModularMacroCall(attribute)
        ?.let(CallDefinitionClause::modularChildCalls)
        .orEmpty()
        .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
        .filter { Callback.fromModuleAttribute(it) == declared && !inDifferentBranches(it, attribute) }
        .ifEmpty { listOf(attribute) }
}

/** Whether [first] and [second] are in different blocks or clauses of one call, as an `if`'s `do` and `else` or a `case`'s clauses. */
@RequiresReadLock
private fun inDifferentBranches(first: PsiElement, second: PsiElement): Boolean =
    when (PsiTreeUtil.findCommonParent(first, second)) {
        is ElixirDoBlock, is ElixirBlockList, is ElixirStab, is QuotableKeywordList -> true
        else -> false
    }

private fun List<AtUnqualifiedNoParenthesesCall<*>>?.moduleAttributeValueTextList(): List<String> =
    this?.mapNotNull { it.moduleAttributeValueText() }.orEmpty()

private fun AtUnqualifiedNoParenthesesCall<*>.moduleAttributeValueText(): String? = this.moduleAttributeValue()?.text

@RequiresReadLock
fun AtUnqualifiedNoParenthesesCall<*>.moduleAttributeValue(): PsiElement? = argument
