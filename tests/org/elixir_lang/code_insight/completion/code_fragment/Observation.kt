package org.elixir_lang.code_insight.completion.code_fragment

import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionContributorEP
import com.intellij.codeInsight.completion.CompletionInitializationContext
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.Disposable
import com.intellij.openapi.extensions.DefaultPluginDescriptor
import com.intellij.openapi.extensions.LoadingOrder
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.ElixirLanguage
import org.elixir_lang.lowering.ElementLowering
import org.elixir_lang.lowering.ElixirAst
import org.elixir_lang.psi.CallDefinitionClause
import org.elixir_lang.psi.DefinitionDeclaration
import org.elixir_lang.psi.QualifiableAlias
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.CanonicallyNamed
import org.elixir_lang.psi.call.Named
import org.elixir_lang.psi.scope.module.Variants
import org.elixir_lang.psi.stub.type.call.Stub
import org.elixir_lang.reference.Callable
import org.elixir_lang.beam.psi.CallDefinition as BeamCallDefinition
import org.elixir_lang.code_insight.completion.INDEX_ONLY
import org.elixir_lang.declaration.IndexOnly
import org.elixir_lang.code_insight.completion.insert_handler.CallDefinitionClause as CallDefinitionClauseInsertHandler
import org.elixir_lang.beam.psi.Module as BeamModule
import org.elixir_lang.psi.ModuleAttribute as PsiModuleAttribute

/**
 * Records what basic completion read: where its identifier ends and the dummy identifier it inserted at the caret.
 * Registered last, so it reads what the other contributors set.
 */
class CompletionRecorder : CompletionContributor() {
    override fun beforeCompletion(context: CompletionInitializationContext) {
        dummyIdentifier = context.dummyIdentifier
    }

    /** Tab's end, once the platform has moved it to the reference's where no contributor set it. */
    override fun duringCompletion(context: CompletionInitializationContext) {
        identifierEnd = context.identifierEndOffset
    }

    /** Records the copy before any contributor fills, so a contributor that stops the result still leaves it read. */
    class CopyRecorder : CompletionContributor() {
        override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
            val file = parameters.position.containingFile

            copy = ElementLowering.lower(file)
            copyText = file.text
        }
    }

    /** What one completion recorded: the completion copy, lowered, and its text. */
    class Recorded(val identifierEnd: Int, val dummyIdentifier: String, val copy: ElixirAst, val copyText: String)

    companion object {
        @Volatile
        private var identifierEnd: Int = -1

        @Volatile
        private var dummyIdentifier: String? = null

        @Volatile
        private var copy: ElixirAst? = null

        @Volatile
        private var copyText: String? = null

        fun register(disposable: Disposable) {
            fun add(contributor: Class<out CompletionContributor>, order: LoadingOrder) =
                EP.point.registerExtension(
                    CompletionContributorEP(ElixirLanguage.id, contributor.name, DefaultPluginDescriptor(contributor.name)),
                    order,
                    disposable,
                )

            add(CompletionRecorder::class.java, LoadingOrder.LAST)
            add(CopyRecorder::class.java, LoadingOrder.readOrder("first, before elixirDummyIdentifier"))
        }

        /** Runs [complete] and answers what it recorded, failing where completion ran no contributor. */
        fun record(description: String, complete: () -> Unit): Recorded {
            identifierEnd = -1
            dummyIdentifier = null
            copy = null
            copyText = null

            complete()

            val identifierEnd = identifierEnd
            val dummyIdentifier = checkNotNull(dummyIdentifier) { "$description: no completion ran" }
            val copy = checkNotNull(copy) { "$description: completion filled no variants" }
            val copyText = checkNotNull(copyText) { "$description: completion filled no variants" }

            check(identifierEnd >= 0) { "$description: no completion ran" }

            return Recorded(identifierEnd, dummyIdentifier, copy, copyText)
        }
    }
}

/**
 * What [item] is: a call, defined where its element is, when it carries the signature completion offered it with; a
 * module, by its name, when it is offered as a module with no element; a call of no one module when it stands for
 * several modules' functions; else what its element is.
 */
@RequiresReadLock
fun kind(item: LookupElement, expanded: Kind?): Pair<Kind, String?> {
    val builder = item.`as`(LookupElementBuilder::class.java)
    val module = item.`object` as? Variants.OfferedModule

    return when {
        builder?.getUserData(CallDefinitionClauseInsertHandler.SIGNATURE) != null ->
            Kind.CALL to item.psiElement?.let(::definingModule)
        module != null -> Kind.MODULE to module.name
        item.getUserData(INDEX_ONLY) == IndexOnly.SEVERAL_MODULES -> Kind.CALL to null
        else -> kind(item.psiElement, expanded)
    }
}

/**
 * What an item's PSI [element] is, and for a call the module defining it, or for a module the module it names.
 * An item without an element is what Elixir [expanded] its name as at the point, else other.
 */
@RequiresReadLock
fun kind(element: PsiElement?, expanded: Kind? = null): Pair<Kind, String?> =
    when {
        element == null -> (expanded ?: Kind.OTHER) to null
        element is Variants.NamespaceSegment -> kind(element.navigationElement, expanded)
        element is Call && DefinitionDeclaration.`is`(element) || element is BeamCallDefinition ->
            Kind.CALL to definingModule(element)
        element is Named && Stub.isModular(element) -> Kind.MODULE to (element as? CanonicallyNamed)?.canonicalName()
        element is QualifiableAlias -> Kind.MODULE to element.fullyQualifiedName()
        element is BeamModule -> Kind.MODULE to element.name
        Callable.isVariable(element) || Callable.isParameter(element) -> Kind.VARIABLE to null
        PsiModuleAttribute.isDeclaration(element) -> Kind.ATTRIBUTE to null
        else -> Kind.OTHER to null
    }

/** The module whose body holds [element], a definition. */
private fun definingModule(element: PsiElement): String? =
    when (element) {
        is BeamCallDefinition -> element.parent.name
        is Call -> (CallDefinitionClause.enclosingModularMacroCall(element) as? CanonicallyNamed)?.canonicalName()
        else -> null
    }
