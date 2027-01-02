package org.elixir_lang.documentation

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.NameArity
import org.elixir_lang.beam.chunk.beam_documentation.docs.documented.Hidden
import org.elixir_lang.beam.chunk.beam_documentation.docs.documented.MarkdownByLanguage
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.code.InspectAtom
import org.elixir_lang.code_insight.RecordedSignature
import org.elixir_lang.declaration.ClauseOrder
import org.elixir_lang.declaration.ComponentAttributes
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.Declared
import org.elixir_lang.declaration.Feature
import org.elixir_lang.declaration.Form
import org.elixir_lang.declaration.Found
import org.elixir_lang.declaration.Reach
import org.elixir_lang.declaration.RecordedDoc
import org.elixir_lang.declaration.Resolved
import org.elixir_lang.declaration.Use
import org.elixir_lang.declaration.clauseOrder
import org.elixir_lang.declaration.declaringModuleName
import org.elixir_lang.declaration.definition
import org.elixir_lang.declaration.identity
import org.elixir_lang.declaration.indexName as beamIndexName
import org.elixir_lang.declaration.placingCall
import org.elixir_lang.declaration.sourceFor
import org.elixir_lang.lowering.AtomName
import org.elixir_lang.model.psi.callback.Callback
import org.elixir_lang.model.psi.callback.CallbackImplementation
import org.elixir_lang.model.psi.function.FunctionSymbol
import org.elixir_lang.model.psi.function.UseSymbols
import org.elixir_lang.psi.ArityInterval
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.CallDefinitionClause.enclosingModularMacroCall
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.Use as PsiUse
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.impl.identifierName
import org.elixir_lang.psi.operation.Operation
import org.elixir_lang.psi.scope.call_definition_clause.Declarations
import org.elixir_lang.psi.scope.call_definition_clause.DeclaringForm
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.structure_view.element.CallDefinitionHead

object SourceFileDocsHelper {
    /**
     * The documentation of [element]; [remote] is whether the use is outside the module that defines it, as it is where
     * none is known, and [used] the find of [element] a use made, where one did, which picks the function where
     * [element] declares several and the module that declares it.
     */
    fun fetchDocs(element: PsiElement, remote: Boolean, used: Found? = null): FetchedDocs? =
        when (element) {
            is AtUnqualifiedNoParenthesesCall<*> -> fetchDocs(element)
            is Call -> fetchDocs(element, remote, used)
            else -> documentedCallDefinitionClause(element)?.let { fetchDocs(it, remote, used) }
        }

    /** The `def`/`defp` clause [element] names, when [element] is that clause's own name identifier. */
    private fun documentedCallDefinitionClause(element: PsiElement): Call? =
        CallDefinitionClause.namedAt(element)?.takeIf { CallDefinitionClause.nameIdentifier(it) == element }

    private fun fetchDocs(moduleAttribute: AtUnqualifiedNoParenthesesCall<*>): FetchedDocs? =
        when (moduleAttribute.atIdentifier.identifierName()) {
            "type", "typep", "opaque" -> fetchTypeDocs(moduleAttribute)
            "callback", "macrocallback" -> fetchCallbackDocs(moduleAttribute)
            else -> null
        }

    private fun fetchTypeDocs(moduleAttribute: AtUnqualifiedNoParenthesesCall<*>): FetchedDocs.TypeDocumentation? {
        val typeDoc = attributesAbove(moduleAttribute, setOf("typedoc"), ::takesTypedoc)["typedoc"]
            ?.let(::standing)
            ?.moduleAttributeValue()
            ?.documentationMarkdownText()

        return if (!typeDoc.isNullOrEmpty()) {
            enclosingModularMacroCall(moduleAttribute)?.let { modular ->
                val module = moduleName(modular)

                FetchedDocs.TypeDocumentation(module, moduleAttribute.text, typeDoc)
            }
        } else {
            null
        }
    }

    /**
     * The documentation of the callback [moduleAttribute] is a clause of: the head of each clause, and the `@doc` Elixir
     * attaches to it at the first (`Kernel.Typespec`). `null` where that is `@doc false`.
     */
    @RequiresReadLock
    private fun fetchCallbackDocs(moduleAttribute: AtUnqualifiedNoParenthesesCall<*>): FetchedDocs.CallbackDocumentation? {
        val clauses = callbackClauses(moduleAttribute)
        val attributes = DeclarationAttributes.of(clauses.first())
        if (attributes.hidesDoc) return null

        return FetchedDocs.CallbackDocumentation(
            enclosingModularMacroCall(moduleAttribute)?.let(::moduleName),
            clauses.map { it.text },
            attributes.docText?.takeIf(String::isNotEmpty)
        )
    }

    private fun fetchDocs(call: Call, remote: Boolean, used: Found?): FetchedDocs? = when {
        Stub.isModular(call) -> {
            // As in Elixir, the last `@moduledoc` replaces any before it, while a list is metadata that Elixir merges
            // into the doc. Any other value this cannot render, such as `File.read!(...)`, is passed over too, so the
            // doc before it is shown where Elixir would show the file.
            val moduleDoc = CallDefinitionClause.modularChildCalls(call)
                .asReversed()
                .asSequence()
                .filterIsInstance<AtUnqualifiedNoParenthesesCall<*>>()
                .filter { it.atIdentifier.identifierName() == "moduledoc" }
                .mapNotNull { it.moduleAttributeValue() }
                .firstOrNull { AtomName.of(it) in NO_MODULE_DOC || it.documentationMarkdownText() != null }
                ?.documentationMarkdownText()

            if (!moduleDoc.isNullOrEmpty()) {
                FetchedDocs.ModuleDocumentation(moduleName(call), moduleDoc)
            } else {
                null
            }
        }
        else -> ComponentAttributes.declaredBy(call, Feature.DOCUMENTATION)?.let { ComponentDocs.of(it, enclosingModularMacroCall(call)?.let(::moduleName)) } ?: run {
            // The form the use found the function declared with: a source that knows the macro's module gives it where
            // resolving the call can't, as for the SDK's `EEx` read from its `.beam`.
            val form = (used?.candidate?.declaration?.declared as? Declared.Source)?.form ?: functionForm(call)
            val documented = used ?: form?.takeIf { declaredFunction(call, it) == null }?.let { placedFrom(call) }

            when (form) {
                Form.CLAUSE, Form.DELEGATION, Form.EXCEPTION -> declaredDocs(call, form, remote, documented)
                Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED -> declaredDocs(call, form, remote, documented) ?: ownDocs(call, form, documented)
                Form.CALLBACK, null -> null
            }
        }
    }

    /**
     * The head a macro's output places from [declaring], a call whose shape names a function that its form, read from
     * what it defines, does not: a user's macro shaped like `EEx.function_from_string` that quotes a `def`.
     */
    @RequiresReadLock
    private fun placedFrom(declaring: Call): Found? {
        val name = DeclaringForm.shapedForm(declaring)?.let { declaredFunction(declaring, it) }?.declaration?.name ?: return null
        val modular = enclosingModularMacroCall(declaring) ?: return null

        return defined(modular, null, name, 0).firstOrNull { it.head.placed && it.head.placedBy == declaring }
    }

    /** The form the documentation's source declares [call] with, where it declares a function: a `def*` clause, a `defdelegate`, a `defexception`, an EEx function or an embed. */
    @RequiresReadLock
    internal fun functionForm(call: Call): Form? =
        sourceFor(Feature.DOCUMENTATION).declaredForm(call)
            ?.takeIf { form ->
                when (form) {
                    Form.CLAUSE, Form.DELEGATION, Form.EXCEPTION, Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED -> true
                    Form.CALLBACK -> false
                }
            }

    /** What [declaring] declares with [form] as one function, spelled as its head names it: the one read of it. */
    @RequiresReadLock
    internal fun declaredFunction(declaring: Call, form: Form): Declarations.Spelled? =
        Declarations.of(form, declaring, ResolveState.initial()).singleOrNull()

    /**
     * [head], which [declaring] writes with [form], as its docs show it: after its keyword and with [name]. An EEx
     * function or an embed writes no head to show, so Elixir's signature heads its docs alone.
     */
    @RequiresReadLock
    private fun shownHead(declaring: Call, form: Form, head: PsiElement, name: String): String? =
        when (form) {
            Form.CLAUSE, Form.DELEGATION -> keyworded(declaring, spelled(head, name))
            Form.EEX_FUNCTION_FROM, Form.GENERATOR_EMBED, Form.CALLBACK, Form.EXCEPTION -> null
        }

    /** [written], the head [declaring] writes, as its docs show it: after [declaring]'s keyword. */
    @RequiresReadLock
    internal fun keyworded(declaring: Call, written: String): String? = declaring.functionName()?.let { "$it $written" }

    /**
     * The docs of every function [declaring] shares a name with in its module that the use can reach, ascending by
     * arity: those [FetchedDocs.Arities.listed] lists, from outside the module where [remote]. The declarations that
     * can be one function, as a bodiless head's defaults and the clauses after it can, are one. Each is titled as
     * Elixir records it in the module that declares it, since a `use` injects into the module that calls `use`.
     */
    @RequiresReadLock
    private fun declaredDocs(declaring: Call, form: Form, remote: Boolean, used: Found?): FetchedDocs? {
        val listing = listedFunctions(declaring, form, remote, used) ?: return null
        val functions = listing.functions
        // The module a find is defined in, as its title names it: a `use`'s `quote` defines into the module that calls `use`.
        val module = functions.asSequence().flatten().firstNotNullOfOrNull { it.documentation.module }
            ?: enclosingModularMacroCall(declaring)?.let(::moduleName)

        val entries = functions.map { function ->
            val documentation = listing.documentation(function)
            val arities = function.arities
            // A form that writes no head, with no signature known, is named by its name and the arities it may have.
            val titles = listing.titles(function).ifEmpty {
                if (documentation.heads.isEmpty()) arities.map { templateHead(function.first().declaration.name, it) } else emptyList()
            }

            FetchedDocs.Arities.Entry(
                function.first().identity?.arity ?: arities.minOf(ArityInterval::minimum),
                arities,
                documentation.copy(titles = titles),
                declaredBy = function.mapTo(HashSet()) { it.call }
            )
        }

        return entries.takeIf(List<*>::isNotEmpty)?.let { FetchedDocs.Arities(module, it, listing.own) }
    }

    /** The functions [declaredDocs] lists for [declaring], ascending by arity, each the declarations that are one function, which a delegation's block shows. */
    @RequiresReadLock
    internal fun listedGroups(declaring: Call, remote: Boolean, used: Found?): Listing =
        functionForm(declaring)?.let { listedFunctions(declaring, it, remote, used) } ?: Listing(emptyList(), Replaced.NONE, own = null)

    /** The functions a listing shows, each the declarations that are one function, and the place among them of the one it is made for. */
    internal class Listing(val functions: List<List<Written>>, private val replaced: Replaced, val own: Int?) {
        /**
         * The signature Elixir records for [function], the declarations of one function, in the module that declares it,
         * from every clause of it where the module defines it, those an override replaced among them.
         */
        @RequiresReadLock
        fun titles(function: List<Written>): List<String> =
            listOfNotNull(
                function.first().identity
                    ?.let { RecordedSignature.ofOverridden(function.map(Written::found), it.arity, replaced.found) }
                    ?.text
            )

        /**
         * [function]'s docs as Elixir keeps them: those its declarations write, over the definitions it replaced, and
         * hidden where [Kept.hides] says so, with the callbacks it implements, the docs of the first of them that isn't
         * `@doc false` standing in where it may, unless [targetHasDocs]: what the function delegates to has docs to show.
         */
        @RequiresReadLock
        fun documentation(function: List<Written>, targetHasDocs: () -> Boolean = { false }): FetchedDocs.FunctionOrMacroDocumentation {
            val kept = replaced.of(function)
            val standing = function.standingDocs
            val written = function
                .map { if (it in standing) it.documentation else it.documentation.copy(doc = null) }
                .reduce(FetchedDocs.FunctionOrMacroDocumentation::merge)
            val callbacks = implementedCallbacks(function).groupBy { it }.map { (callback, declared) ->
                ImplementedCallback(callback.moduleName, NameArity(callback.name, callback.arity), declared.mapNotNull(::attribute))
            }

            return implementing(
                kept.then(function, written).documentation,
                callbacks,
                refused = function.own.any { it.implemented == false },
                kept.hides(function),
                targetHasDocs
            )
        }

        /**
         * [function]'s [documentation], where a delegation [links][Written.linksTargets] what it delegates to: that the
         * function is hidden isn't said, unless its module also writes another declaration of it.
         */
        @RequiresReadLock
        fun linkedDocs(function: List<Written>, targetHasDocs: () -> Boolean): FetchedDocs.FunctionOrMacroDocumentation =
            documentation(function, targetHasDocs).let { docs ->
                if (docs.doc is Hidden && function.own.all(Written::linksTargets)) docs.copy(doc = null, hiding = null) else docs
            }
    }

    /**
     * The callbacks [function], the declarations of one function, implements, each at every `@callback` that declares it.
     * Of its own clauses, one is asked for all with the same defaults.
     */
    @RequiresReadLock
    private fun implementedCallbacks(function: List<Written>): List<Callback> =
        function.own
            // A placed head's call isn't its clause: it may be the macro that defines it, with a callback of its own.
            .filterNot { it.found.head.placed }
            .distinctBy { FunctionSymbol.defaultsClauses(it.call) }
            .groupBy(Written::placing)
            .flatMap { (placing, written) ->
                CallbackImplementation.implementedCallbacks(
                    written.first().declaration.name,
                    function.arities,
                    written.map(Written::call),
                    within = placing
                )
            }

    /** The `@callback` that declares [callback]. */
    @RequiresReadLock
    private fun attribute(callback: Callback): AtUnqualifiedNoParenthesesCall<*>? =
        PsiTreeUtil.getParentOfType(callback.file.findElementAt(callback.range.startOffset), AtUnqualifiedNoParenthesesCall::class.java)

    /**
     * Of [attributes], each declaring the same callback, the one whose docs are shown for it, with those docs: the first
     * with a doc, else the first that isn't `@doc false`, as two may be in branches of which only one runs. `null` where
     * all are `@doc false`.
     */
    @RequiresReadLock
    internal fun documentedCallback(
        attributes: List<AtUnqualifiedNoParenthesesCall<*>>
    ): Pair<AtUnqualifiedNoParenthesesCall<*>, FetchedDocs.CallbackDocumentation>? {
        val documented = attributes.mapNotNull { attribute -> fetchCallbackDocs(attribute)?.let { attribute to it } }

        return documented.firstOrNull { (_, docs) -> docs.doc != null } ?: documented.firstOrNull()
    }

    /** The callback [nameArity] of [behaviour], an index name, that a function implements, which each of [attributes] declares. */
    internal class ImplementedCallback @RequiresReadLock constructor(
        behaviour: String,
        val nameArity: NameArity,
        attributes: List<AtUnqualifiedNoParenthesesCall<*>>
    ) {
        val behaviour: String = Module.inspect(behaviour)

        /** The docs to show for it, `null` where it is `@doc false` or no source declares it. */
        val docs: FetchedDocs.CallbackDocumentation? = documentedCallback(attributes)?.second

        /** Whether [docs] says what docs it has: a callback that no source declares may have some. */
        val docsKnown: Boolean = attributes.isNotEmpty()
    }

    /**
     * [documentation], of a function that implements [callbacks], with each of them named, unless an `@impl false`
     * [refused] them all. The first [docs][ImplementedCallback.docs] of theirs stand in where [hides] lets them,
     * unless [targetHasDocs]; where none do, the function is hidden if [hides] says so, unless one whose docs aren't
     * known might have stood in.
     */
    internal fun implementing(
        documentation: FetchedDocs.FunctionOrMacroDocumentation,
        callbacks: List<ImplementedCallback>,
        refused: Boolean,
        hides: Kept.Hides,
        targetHasDocs: () -> Boolean = { false }
    ): FetchedDocs.FunctionOrMacroDocumentation {
        val implemented = if (refused) emptyList() else callbacks
        val standIn = if (hides.standsIn) {
            implemented.firstNotNullOfOrNull { callback ->
                callback.docs?.let { FetchedDocs.FunctionOrMacroDocumentation.StandIn(shownName(documentation.module, callback.nameArity), callback.behaviour, it) }
            }?.takeUnless { targetHasDocs() }
        } else null
        val named = documentation.copy(
            callbacks = implemented.map { FetchedDocs.FunctionOrMacroDocumentation.Implemented(shownName(it.behaviour, it.nameArity), opens = it.docs != null) },
            standIn = standIn
        )

        val hiding = hides.hiding.takeUnless { hides.standsIn && implemented.any { !it.docsKnown } }

        return if (hiding != null && standIn == null) named.copy(doc = Hidden, hiding = hiding) else named
    }

    /** [nameArity] of [module], as Elixir writes both. */
    private fun shownName(module: String?, nameArity: NameArity): String = InspectAtom.functionName(module, nameArity.name, nameArity.arity)

    /**
     * What Elixir keeps of the definitions each function replaced, by the function's identity; [none] for one that
     * replaced none. [found] are the replaced definitions, as the source reported them.
     */
    internal class Replaced(private val kept: Map<NameArity?, Kept>, private val none: Kept = Kept.NONE, val found: List<Found> = emptyList()) {
        fun of(function: List<Written>): Kept = kept[function.first().identity] ?: none

        companion object {
            /** Nothing replaced. */
            val NONE = Replaced(emptyMap())

            /** What was replaced is not known, as of a module whose `use` the source can't answer. */
            val UNKNOWN = Replaced(emptyMap(), Kept.UNKNOWN)
        }
    }

    /**
     * What Elixir's docs row holds of the definitions a function replaced, taken in definition order: each one's doc,
     * `@doc false` included, where it writes one, else the earlier's, and its metadata over the earlier's
     * (`Module.compile_doc`). [hiding] is what hides the function so far, [unknown] whether what was replaced is not
     * known, and [unread] whether a definition's doc is not, so that a doc it may write is not read as none.
     */
    internal class Kept(
        val documentation: FetchedDocs.FunctionOrMacroDocumentation,
        private val hiding: Hiding?,
        private val unknown: Boolean = false,
        private val unread: Boolean = false
    ) {
        /** What hides a function, `null` where nothing does, and whether its callback's docs may stand in for its own. */
        class Hides(val hiding: Hiding?, val standsIn: Boolean)

        /** These once [function], whose declarations' docs merge to [documentation], is defined over them. */
        fun then(function: List<Written>, documentation: FetchedDocs.FunctionOrMacroDocumentation): Kept =
            Kept(
                documentation.replacing(this.documentation).let { merged -> if (function.any { it.hiding != null }) merged.copy(doc = documentation.doc) else merged },
                hides(function).hiding,
                unknown,
                unread(function)
            )

        /**
         * What hides [function], replacing these: an `@doc false` that [stands][standingDocs], or no doc of its own
         * where it or these are hidden; else, with no doc written or kept, a truthy `@impl`, or a name
         * with a leading underscore (`Module.compile_doc`); else, with a kept doc unread, what the expansion recorded
         * of [function], whose own docs are known. Nothing where it is not hidden, or a doc it may write is unknown,
         * and for a private function, which Elixir's docs don't hold.
         *
         * A callback's docs may stand in where no doc is written, kept or unread, unless its own `@doc false` hides it. A
         * kept doc that is unread is none where the expansion recorded what Elixir keeps for [function] as hidden.
         */
        fun hides(function: List<Written>): Hides {
            if (!function.exported) return Hides(hiding = null, standsIn = false)
            val own = function.own.mapNotNull { it.hiding }.let { reasons -> reasons.firstOrNull { !it.wantsDoc } ?: reasons.firstOrNull() }
            val writesNone = function.all { it.documentation.doc == null }
            val recorded = if (unread) function.firstNotNullOfOrNull { it.found.recordedHiding } else null
            val hasNone = writesNone && documentation.doc == null && (!unread || recorded != null) && function.all { it.docKnown }

            return Hides(
                function.standingDocs.firstOrNull(Written::writesFalse)?.hiding ?: if (writesNone) {
                    own ?: hiding ?: implicitly(function) ?: recorded.takeIf { hasNone }
                } else {
                    null
                },
                standsIn = own?.wantsDoc != false && hasNone
            )
        }

        private fun unread(function: List<Written>): Boolean = unread || function.any { !it.docKnown }

        /** What hides [function], which writes no doc, where no `@doc false` does. */
        private fun implicitly(function: List<Written>): Hiding? =
            if (unknown || unread(function) || documentation.doc != null) null
            else Hiding.ofUndocumented(function.first().declaration.name, function.any { it.implemented == true })

        companion object {
            /** What Elixir keeps where nothing was replaced. */
            val NONE = Kept(undocumented(null), hiding = null)

            /** What Elixir keeps where the definitions replaced are not known, as those of a `use` the source can't answer. */
            val UNKNOWN = Kept(undocumented(null), hiding = null, unknown = true)
        }
    }

    /**
     * What Elixir keeps of the definitions of [name] replaced ([org.elixir_lang.declaration.CandidateSource.replaced])
     * in the copy of its module that [own] is in, by the identity of the function that replaced them. Where the source
     * can't say what was replaced, a module that `use`s another may have had a doc written for it by the `use`.
     */
    @RequiresReadLock
    private fun kept(own: Found, name: String): Replaced {
        val modular = Documented.modular(own) ?: return Replaced.NONE
        val replaced = sourceFor(Feature.DOCUMENTATION).replaced(modular, own.declaringModuleName(), name)
            ?: return if (usesAnother(modular)) Replaced.UNKNOWN else Replaced.NONE

        return Replaced(
            replaced
                .mapNotNull { written(it, name) }
                .groupBy(Written::identity)
                .filterKeys { it != null }
                .mapValues { (_, written) -> written.fold(Kept.NONE) { kept, next -> kept.then(listOf(next), next.documentation) } },
            found = replaced
        )
    }

    /** The arities a function takes: those of its declarations together. */
    private val List<Written>.arities: List<ArityInterval> get() = flatMap(Written::arities).distinct()

    /** Whether one of a function's declarations is public, as its module's docs hold only those. */
    private val List<Written>.exported: Boolean get() = any { Reach.OWN.exports(it.declaration.capabilities) }

    /**
     * Whether another call placed it, as a `use` or another macro's does what it injects, so other modules may hold
     * copies of it.
     */
    private val Found.mayHaveCopies: Boolean get() = head.placedBy.let { it != null && it != element }

    /** The declarations of a function that its module writes itself, else, where it has none, all of them. */
    private val List<Written>.own: List<Written>
        @RequiresReadLock
        get() = filter { it.placing == it.call }.ifEmpty { this }

    /**
     * The declarations of a function whose `@doc`, a text or `false`, Elixir may keep: each replaces an earlier one's
     * (`Module.compile_doc`), but where only one of the two runs.
     */
    private val List<Written>.standingDocs: List<Written>
        @RequiresReadLock
        get() = filter { it.documentation.doc != null || it.writesFalse }.let { writers ->
            writers.filterIndexed { index, earlier -> writers.drop(index + 1).all { later -> inDifferentBranches(earlier, later) } }
        }

    /**
     * Whether only one of [first] and [second] is defined, by the calls that place them, or their own where one call
     * places both.
     */
    @RequiresReadLock
    private fun inDifferentBranches(first: Written, second: Written): Boolean =
        if (first.placing == second.placing) inDifferentBranches(first.call, second.call) else inDifferentBranches(first.placing, second.placing)

    /** Whether [modular] calls `use` itself: not a module nested in it, nor a `quote` in it. */
    @RequiresReadLock
    private fun usesAnother(modular: PsiElement): Boolean =
        modular is Call && CallDefinitionClause.modularChildCalls(modular).any { PsiUse.`is`(it) }

    /**
     * The functions of the name [used], else the one function [declaring] declares with [declaringForm], that its use
     * can reach, ascending by arity, each the declarations that are one function, as [declaredDocs] describes: those
     * the documentation source finds the module defines in the copy that declares it, so a clause a `use` injects is
     * among them and a `def` the module body never runs is not.
     */
    @RequiresReadLock
    private fun listedFunctions(declaring: Call, declaringForm: Form, remote: Boolean, used: Found?): Listing? {
        val listed = used?.candidate?.declaration ?: declaredFunction(declaring, declaringForm)?.declaration ?: return null
        val minimum = listed.arity.arityInterval()?.minimum ?: return null
        val modular = enclosingModularMacroCall(declaring) ?: return null
        // The source need walk no further than the first arity a use could call, unless the code is incomplete.
        val defined = defined(used?.let(Documented::modular) ?: modular, used?.declaringModuleName(), listed.name, minimum)
        val (own, candidates) = finds(declaring, declaringForm, listed, used, defined) ?: return null
        val written = Documented.inCopyOf(own, candidates).mapNotNull { found ->
            ProgressManager.checkCanceled()

            written(found, listed.name)
        }
        val usedDefinition = written.firstOrNull { it.found == own }?.definition ?: own.definition()
        // One function per definition, as Elixir keys them. A `def` replaces what `defexception` defines
        // rather than joining it, so that, like a declaration of no known identity, is one function alone. They are
        // ascending by the full arity that keys each, and each's clauses are in the order the module defines them.
        val functions = written.sortedBy(Written::order)
            .groupBy { one -> if (one.generated) one else one.definition }
            .values
            .sortedWith(compareBy({ function -> function.first().identity?.arity ?: Int.MAX_VALUE }, { function -> function.arities.minOf(ArityInterval::minimum) }))
        val kept = kept(own, listed.name)
        val shown = functions.filter { function ->
            FetchedDocs.Arities.listed(
                inside = !remote,
                exported = function.exported,
                hidden = kept.of(function).hides(function).hiding != null,
                // Where a `def` of its arity replaced what `defexception` defines, the use found the `def`.
                used = function.any {
                    if (it.generated || it.identity == null || usedDefinition.identity == null) {
                        it.call == declaring
                    } else {
                        it.definition == usedDefinition
                    }
                },
                generated = function.any(Written::generated)
            )
        }

        return Listing(shown, kept, shown.indexOfFirst { function -> function.any { it.found == own } }.takeIf { it >= 0 })
    }

    /**
     * [declaring]'s find as [listed], [used] where a use made it, with the finds of every arity of its name in the module
     * that declares it among them: those [defined] holds, what the documentation source finds the module defines, else,
     * for a head in no module the source knows, as a `quote` is, what its own head names. `null` where neither finds
     * [declaring].
     */
    @RequiresReadLock
    private fun finds(declaring: Call, form: Form, listed: Declaration, used: Found?, defined: List<Found>): Pair<Found, List<Found>>? {
        // The use's find of a clause [defined] holds may differ from it in how it was reached, as an import's or one past
        // a stop does, and is that clause; past a stop the module may define nothing the source knows.
        if (used != null) return used to if (defined.any { it.element == used.element && it.head == used.head }) defined else defined + used

        return own(declaring, listed, defined)?.let { ownAmong(it, defined) }
            ?: atHead(declaring, form, listed)?.let { atHead -> own(declaring, listed, atHead)?.let { ownAmong(it, atHead) } }
    }

    /**
     * [own] with the finds it is among, [atHead]: where [own] is another call's and those span several copies, as a
     * head in a `quote` that modules inject with different definitions beside it, no copy's other definitions are the
     * head's, so [own] is alone, in no module.
     */
    @RequiresReadLock
    private fun ownAmong(own: Found, atHead: List<Found>): Pair<Found, List<Found>> {
        if (!own.mayHaveCopies || Documented.inCopyOf(own, atHead).size == atHead.size) return own to atHead
        val alone = own.copy(head = own.head.copy(module = null))

        return alone to listOf(alone)
    }

    /** [declaring]'s find as [listed] among [candidates]. */
    private fun own(declaring: Call, listed: Declaration, candidates: List<Found>): Found? =
        candidates.firstOrNull { it.element == declaring && it.candidate.declaration == listed }
            ?: candidates.firstOrNull { it.element == declaring }

    /**
     * What the documentation source finds the module holds at [declaring]'s own head, the use it is of [listed]'s name:
     * past a stop the name index finds every module's definitions of that name there too.
     */
    @RequiresReadLock
    private fun atHead(declaring: Call, form: Form, listed: Declaration): List<Found>? {
        val (_, use) = UseSymbols.headUse(DeclaringForm.head(declaring, form, listed.name, listed.arity)?.let(CallDefinitionHead::strip))
            ?: return null

        return Resolved.candidates(
            use,
            incompleteCode = true,
            feature = Feature.DOCUMENTATION,
            among = { it.candidate.reach.held },
            source = sourceFor(Feature.DOCUMENTATION),
        )
    }

    /**
     * What the documentation source finds [modular], as [module], its index name where that is known, defines of
     * [name], at every arity, as a link to it at [arity] written in it would name them: what the module holds, or the
     * name index finds, and not what it imports.
     */
    @RequiresReadLock
    private fun defined(modular: PsiElement, module: String?, name: String, arity: Int): List<Found> =
        Resolved.candidates(Use.link(modular, modular, name, arity, module), incompleteCode = true, feature = Feature.DOCUMENTATION, among = Resolved::inModule)

    /**
     * [found] as one declaration [Written] of the function named [name], documented in the module that declares it;
     * `null` where it is none.
     */
    @RequiresReadLock
    private fun written(found: Found, name: String): Written? {
        val call = found.element as? Call ?: return null
        val declaration = found.candidate.declaration.takeIf { it.name == name } ?: return null
        val form = (declaration.declared as? Declared.Source)?.form?.takeUnless { it == Form.CALLBACK } ?: return null
        val called = declaration.arity.arityInterval() ?: return null
        // A form that takes any number of arguments is documented under the arity its head writes.
        val own = if (called.maximum != null) called else found.identity()?.let { ArityInterval(it.arity, it.arity) } ?: called
        val module = found.declaringModuleName()?.let(Module::inspect)
        // What `defexception` defines is `@impl` with no doc, which Elixir hides.
        if (form == Form.EXCEPTION) return Written(found, form, listOf(own), undocumented(module), Hiding.IMPL)

        // A placed head's call writes no head naming it, and may be the macro's clause or the call that injected it, whose
        // docs are not its own: what its expansion recorded is.
        val head = found.head.written ?: return recorded(found, form, listOf(own), undocumented(module))

        val attributes = DeclarationAttributes.of(call)
        val defaults = defaultsDeclarations(call)
        val arities = defaults.mapNotNull { it.arity.arityInterval() } + own
        val documentation = attributes.documentation(module, shownHead(call, form, head, name), defaults + declaration)
        val docFalse = Hiding.DOC_FALSE.takeIf { attributes.hidesDoc }

        if (found.recordedDoc is RecordedDoc.Text || (found.recordedDoc != null && found.head.placedBy != call)) {
            // An `@doc false` recorded for the function may be another clause's, which doesn't make it this one's.
            val impl = Hiding.IMPL.takeIf { attributes.implemented == true && !DeclarationAttributes.of(placingCall(found.head.placedBy, call)).hidesDoc }

            return recorded(found, form, arities, documentation, docFalse ?: impl, attributes.implemented)
        }

        val doc = if (attributes.hidesDoc) null else ComponentDocs.withLists(attributes.docText, call)

        return Written(found, form, arities, documentation.copy(doc = doc?.let(MarkdownByLanguage::english)), docFalse, attributes.implemented, docKnown = attributes.docReadable)
    }

    /** The declarations of the clauses that declare the defaults of [call]'s function: with its own, they give the function's arities. */
    @RequiresReadLock
    private fun defaultsDeclarations(call: Call): List<Declaration> =
        FunctionSymbol.defaultsClauses(call).mapNotNull { DefinitionDeclaration.of(it, ResolveState.initial()) }

    /**
     * [found], whose docs are [documentation] but for its doc, which is the one its expansion recorded, if any; where
     * that is hidden, [reason] is what hides it, `null` where only the record says.
     */
    private fun recorded(
        found: Found,
        form: Form,
        arities: List<ArityInterval>,
        documentation: FetchedDocs.FunctionOrMacroDocumentation,
        reason: Hiding? = null,
        implemented: Boolean? = null
    ): Written =
        when (val recorded = found.recordedDoc) {
            is RecordedDoc.Text ->
                Written(found, form, arities, documentation.copy(doc = MarkdownByLanguage.english(recorded.markdown)), hiding = null, implemented)
            RecordedDoc.Hidden, RecordedDoc.HiddenByImpl ->
                Written(found, form, arities, documentation.copy(doc = null), reason ?: found.recordedHiding, implemented)
            is RecordedDoc.HiddenByName ->
                Written(found, form, arities, documentation.copy(doc = null), reason ?: found.recordedHiding, implemented ?: false.takeIf { recorded.implFalse })
            null -> Written(found, form, arities, documentation, hiding = null, implemented, docKnown = false)
        }

    /** What hides the function, as far as the doc its expansion recorded says. */
    private val Found.recordedHiding: Hiding?
        get() = when (recordedDoc) {
            RecordedDoc.Hidden -> Hiding.UNSTATED
            RecordedDoc.HiddenByImpl -> Hiding.IMPL
            is RecordedDoc.HiddenByName -> Hiding.UNDERSCORE
            is RecordedDoc.Text, null -> null
        }

    /** No docs, no head and no spec, in [module]. */
    private fun undocumented(module: String?): FetchedDocs.FunctionOrMacroDocumentation =
        FetchedDocs.FunctionOrMacroDocumentation(module, null, null, emptyList(), emptyList())

    /**
     * One `def`, `defmacro`, other clause, `defdelegate` or `defexception` function of a name, the [head] it writes, and
     * the [arities] of its function it knows; a placed head writes none.
     */
    internal class Written(
        val found: Found,
        val form: Form,
        val arities: List<ArityInterval>,
        val documentation: FetchedDocs.FunctionOrMacroDocumentation,
        /** What hides it: `@doc false`, `defexception` defining it, or its expansion having recorded its doc hidden. */
        val hiding: Hiding?,
        /** Whether the `@impl` written above it marks it a callback, as [DeclarationAttributes.implemented] says. */
        val implemented: Boolean? = null,
        /**
         * Whether its doc is known: it is not for a placed head its expansion recorded none for, as a compiled `quote`'s,
         * nor where the `@doc` written above it can't be read.
         */
        val docKnown: Boolean = true,
    ) {
        val call: Call get() = found.element as Call

        val head: PsiElement? get() = found.head.written

        val declaration: Declaration get() = found.candidate.declaration

        /** Whether it is a `defdelegate` with no doc of its own, which links what it delegates to. */
        @get:RequiresReadLock
        val linksTargets: Boolean get() = form == Form.DELEGATION && !writesDoc(found)

        /** The call that places it in its module, its own where the module writes it. */
        @get:RequiresReadLock
        val placing: Call by lazy(LazyThreadSafetyMode.NONE) { placingCall(found.head.placedBy, call) }

        val writesFalse: Boolean
            get() = hiding?.wantsDoc == false

        /** Whether `defexception` defines it, not a declaration written in the module. */
        val generated: Boolean get() = form == Form.EXCEPTION

        /** Where the module defines it, else, where no call places it, its place in its file: read once, as a sort compares it. */
        @get:RequiresReadLock
        val order: ClauseOrder by lazy(LazyThreadSafetyMode.NONE) { found.clauseOrder() ?: ClauseOrder.at(head ?: found.element) }

        /** The definition it is one of, as Elixir keys it: read once, as it may read a `.beam`. */
        val definition: Found.Definition by lazy(LazyThreadSafetyMode.NONE) { found.definition() }

        /** The function it is one definition of, as Elixir keys it. */
        val identity: NameArity? get() = definition.identity
    }

    /** [name] with the [arities] it may have, as `name/arity`, or [name] alone where they are not known. */
    private fun templateHead(name: String, arities: ArityInterval?): String {
        val arity = when {
            arities == null -> ""
            arities.maximum == arities.minimum -> "/${arities.minimum}"
            arities.maximum == null -> "/${arities.minimum}.."
            else -> "/${arities.minimum}..${arities.maximum}"
        }

        return name + arity
    }

    /** The `@doc` written on the EEx function or embed [call] declares with [form], shown with its head, or `null` when it has none. */
    @RequiresReadLock
    private fun ownDocs(call: Call, form: Form, used: Found?): FetchedDocs? {
        val written = declaredFunction(call, form)
        // A name the call computes is not written, but the use found the function it names.
        val declaration = if (written == null) used?.candidate?.declaration else written.declaration
        val name = written?.text ?: declaration?.name ?: return null

        return enclosingModularMacroCall(call)?.let { modular ->
            DeclarationAttributes.of(call).documentation(moduleName(modular), templateHead(name, declaration?.arity?.arityInterval()), listOfNotNull(declaration)).takeIf { it.doc != null }
        }
    }

    /**
     * [head] written with [name], the name Elixir gives the function: a name written as a quoted atom, or with a
     * combining mark, reads as that atom. A head already written with it, or an operator's, is its own text.
     */
    @RequiresReadLock
    internal fun spelled(head: PsiElement, name: String): String {
        val stripped = CallDefinitionHead.strip(head) as? Call ?: return head.text
        val parameters = CallDefinitionHead.parameters(stripped)

        if (parameters == null || stripped is Operation || CallDefinitionHead.nameIdentifier(head)?.text == name) return head.text

        val guard = head.text.takeIf { it.startsWith(stripped.text) }?.removePrefix(stripped.text).orEmpty()

        return "$name(${parameters.joinToString(", ") { it.text }})$guard"
    }

    /** The module [modular] is, as Elixir writes it, or `null` where it is none, as [indexName] says. */
    @RequiresReadLock
    internal fun moduleName(modular: PsiElement): String? = indexName(modular)?.let(Module::inspect)

    /** The index name of the module [modular], source or `.beam`, is, or `null` where it is none, as a `quote` is not: the module that calls `use` is not known here. */
    @RequiresReadLock
    internal fun indexName(modular: PsiElement): String? =
        if (modular is BeamModule) {
            beamIndexName(modular)
        } else {
            (modular as? Call)
                ?.takeIf { Stub.isModular(it) }
                ?.let { (it as? CanonicallyNamed)?.canonicalName() }
        }

    private val NO_MODULE_DOC = setOf("false", "nil")
}
