package org.elixir_lang.structure_view.element

import com.intellij.ide.util.treeView.smartTree.TreeElement
import com.intellij.navigation.ItemPresentation
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.PsiElement
import com.intellij.psi.ResolveState
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.declaration.ArityKnowledge
import org.elixir_lang.declaration.Declaration
import org.elixir_lang.declaration.SameFunction
import org.elixir_lang.navigation.item_presentation.Parent
import org.elixir_lang.psi.AtUnqualifiedNoParenthesesCall
import org.elixir_lang.psi.ElixirNoParenthesesOneArgument
import org.elixir_lang.psi.arityInterval
import org.elixir_lang.psi.arityKnowledge
import org.elixir_lang.psi.call.Call
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.headAtomValue
import org.elixir_lang.psi.impl.stripAccessExpressionAndParentheses
import org.elixir_lang.psi.impl.withAccessExpressionAndParentheses
import org.elixir_lang.psi.operation.Infix
import org.elixir_lang.psi.operation.Match
import org.elixir_lang.psi.operation.Pipe
import org.elixir_lang.psi.operation.Type
import org.elixir_lang.psi.operation.When
import org.elixir_lang.psi.scope.ancestorTypeSpec
import org.elixir_lang.structure_view.element.modular.Modular
import org.jetbrains.annotations.Contract

/**
 * A call definition @spec
 */
class CallDefinitionSpecification(
        private val modular: Modular,
        moduleAttributeDefinition: AtUnqualifiedNoParenthesesCall<*>,
        private val callback: Boolean,
        private val time: Timed.Time
) : Element<AtUnqualifiedNoParenthesesCall<*>>(moduleAttributeDefinition) {
    /**
     * No children.
     *
     * @return empty array
     */
    override fun getChildren(): Array<TreeElement> = emptyArray()

    /**
     * Returns the presentation of the tree element.
     *
     * @return the element presentation.
     */
    override fun getPresentation(): ItemPresentation {
        val location = (modular.presentation as Parent).locatedPresentableText

        return org.elixir_lang.navigation.item_presentation.CallDefinitionSpecification(
                location,
                specification(navigationItem),
                callback,
                time
        )
    }

    companion object {
        fun elementDescription(
                @Suppress("UNUSED_PARAMETER") call: Call,
                location: ElementDescriptionLocation
        ): String? =
            if (location === UsageViewTypeLocation.INSTANCE) {
                "specification"
            } else {
                null
            }

        @Contract(pure = true)
        fun `is`(call: Call): Boolean = `is`(SyntacticCall.of(call))

        @Contract(pure = true)
        fun `is`(call: SyntacticCall): Boolean = call.moduleAttributeName() == "@spec"

        @RequiresReadLock
        @JvmStatic
        fun moduleAttributeNameArity(
                atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>
        ): org.elixir_lang.NameArity? =
                head(atUnqualifiedNoParenthesesCall)?.let { typeNameArity(it) }

        @RequiresReadLock
        @JvmStatic
        fun moduleAttributeNameArity(call: Call): org.elixir_lang.NameArity? =
            (call as? AtUnqualifiedNoParenthesesCall<*>)?.let { moduleAttributeNameArity(it) }

        /** The element the `@spec`'s head writes its name as: in `@spec unquote(:name)(...) :: ...`, the atom. */
        @RequiresReadLock
        fun nameIdentifier(atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>): PsiElement? =
            specification(atUnqualifiedNoParenthesesCall)?.let(::specificationType)?.let(CallDefinitionHead::nameElement)

        fun nameIdentifier(call: Call): PsiElement? =
                (call as? AtUnqualifiedNoParenthesesCall<*>)?.let { nameIdentifier(it) }

        fun specification(atUnqualifiedNoParenthesesCall: AtUnqualifiedNoParenthesesCall<*>): Call? =
            atUnqualifiedNoParenthesesCall.argument as? Call

        fun specificationType(specification: Call): Call? =
                (headOperation(specification) as? Type)?.let(::leftCall)

        /** The call left of [operation]'s operator. Elixir reads `(head) :: type` as `head :: type`. */
        private fun leftCall(operation: Infix): Call? =
            operation.leftOperand()?.stripAccessExpressionAndParentheses() as? Call

        /**
         * `null` when [type] has no function name, as for the `foo.()` and `bar not in baz` heads
         * the parser produces from a malformed `@spec`: [Call.functionName] is `@Nullable` and
         * every caller here already treats a missing name as "not a specification". `null` too where the arity is open, as
         * an `unquote_splicing` head's, which pairs with no function.
         */
        @RequiresReadLock
        @JvmStatic
        fun typeNameArity(type: Call): org.elixir_lang.NameArity? {
            val (name, arityInterval) = CallDefinitionHead.nameArityInterval(type, ResolveState.initial()) ?: return null
            val arity = arityInterval.singleOrNull() ?: return null

            return org.elixir_lang.NameArity(name, arity)
        }

        /** The name [spec], a `@spec`, writes; `null` where it can't be read, as `unquote(name)`'s can't. */
        @RequiresReadLock
        fun writtenName(spec: AtUnqualifiedNoParenthesesCall<*>): String? =
            head(spec)?.let(::headAtomValue)

        /**
         * The head [attribute], a typespec, writes, whether or not its `::` is typed yet; `null` for
         * `@spec unquote(spec)`, which computes the `::` too. An unfinished typespec defines nothing: what one defines is
         * named by its [specificationType].
         */
        @RequiresReadLock
        fun head(attribute: AtUnqualifiedNoParenthesesCall<*>): Call? = specification(attribute)?.let(::writtenHead)

        /** What [attribute], a typespec, writes right of its `::`, `null` where that isn't typed yet. */
        @RequiresReadLock
        fun definition(attribute: AtUnqualifiedNoParenthesesCall<*>): PsiElement? =
            (specification(attribute)?.let(::headOperation) as? Type)?.rightOperand()

        /** The `=` that [attribute], a typespec, writes where its `::` belongs, `null` where it writes none. */
        @RequiresReadLock
        fun matchForTypeOperator(attribute: AtUnqualifiedNoParenthesesCall<*>): Match? =
            specification(attribute)?.let(::headOperation) as? Match

        private tailrec fun writtenHead(specification: Call): Call? =
            when (val operation = headOperation(specification)) {
                is Type -> leftCall(operation)
                is Match -> writtenHead(leftCall(operation) ?: return null)
                else -> operation?.takeIf(CallDefinitionHead::writesArity)
            }

        /** What [specification] writes its head in: its `::`, a `=` typed for it, or the head alone. */
        private tailrec fun headOperation(specification: Call): Call? =
            when (specification) {
                is When -> headOperation(leftCall(specification) ?: return null)
                // `|` binds looser than a `=` typed for the `::`: `head = a | b` is `(head = a) | b`.
                is Pipe -> leftCall(specification) as? Match
                else -> specification
            }

        /** The typespec around [call] whose [head] it is, `null` where it is none's. */
        @RequiresReadLock
        fun attributeOfHead(call: Call): AtUnqualifiedNoParenthesesCall<*>? =
            // Every call asks, so the ones whose place rules a head out are turned away first.
            call.takeIf(::isWhereAHeadIsWritten)?.ancestorTypeSpec()?.takeIf { head(it)?.isEquivalentTo(call) == true }

        /** Whether [call] is where [writtenHead] looks. */
        private fun isWhereAHeadIsWritten(call: Call): Boolean =
            call.withAccessExpressionAndParentheses().parent.let {
                it is Type || it is When || it is Match ||
                    it is ElixirNoParenthesesOneArgument && it.parent is AtUnqualifiedNoParenthesesCall<*>
            }

        /**
         * Whether [spec], a `@spec`, specifies the function that [function] declares, which it names with one of its
         * arities (`Kernel.Typespec`). [unnamed] are the arities of its declarations whose names can't be read. Where
         * either name can't be read, as `unquote(name)`'s can't, the arity alone decides; `true` where [spec] writes no
         * arity, as `unquote(head)` doesn't, and where no declaration of the function is known.
         */
        @RequiresReadLock
        fun specifies(
            spec: AtUnqualifiedNoParenthesesCall<*>,
            function: List<Declaration>,
            unnamed: List<ArityKnowledge> = emptyList()
        ): Boolean {
            val head = head(spec) ?: return true
            val named = writtenName(spec) != null
            val (name, arities) = head
                .takeIf(CallDefinitionHead::writesArity)
                ?.let { CallDefinitionHead.nameArityInterval(it, ResolveState.initial()) }
                ?: return true
            val ofAnyName = if (named) unnamed else unnamed + function.map(Declaration::arity)

            return (function.isEmpty() && unnamed.isEmpty()) ||
                named && function.any { it.sameFunction(name, arities.arityKnowledge()) != SameFunction.NO } ||
                ofAnyName.any { it.arityInterval()?.overlaps(arities) != false }
        }
    }
}
