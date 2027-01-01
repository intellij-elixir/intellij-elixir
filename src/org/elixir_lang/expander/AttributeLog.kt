package org.elixir_lang.expander

import org.elixir_lang.NameArity
import org.elixir_lang.lowering.ElixirAst

/**
 * What one module's body did to its attributes.
 *
 * @property effects each effect of the module body, in the order the body runs them
 * @property reads each `@` that read its attribute: one in a definition as the definition is stored, one in the module body
 *   as its `Module.__get_attribute__` ran; a doc attribute's read in the module body is not logged
 * @property final the attributes when the module body ends, which is what `@before_compile` sees
 * @property definitions what each definition took from the attributes, keyed as [DefinitionTable] keys it
 * @property unnamed what each definition whose name isn't known took, in order
 * @property accumulating the attributes that accumulate when the module body ends
 * @property callbacks the head of each `@callback` in its bag when the module body ends, oldest first, or `null` where
 *   one of them isn't known
 * @property macrocallbacks the same for `@macrocallback`
 * @property types the head of each `@type`, then each `@typep`, then each `@opaque`, that is known to define a type when
 *   the module body ends
 * @property typesKnown whether [types] are all the types the module body defines
 */
internal data class AttributeLog(
    val effects: List<Logged>,
    val reads: List<Read>,
    val final: Map<String, AttributeValue>,
    val definitions: Map<NameArity, DefinitionAttributes>,
    val unnamed: List<DefinitionAttributes>,
    val accumulating: Set<String>,
    val callbacks: List<TypespecHead>?,
    val macrocallbacks: List<TypespecHead>?,
    val types: List<TypespecHead>,
    val typesKnown: Boolean,
) {
    /** The module's `@behaviour` when its body ends, newest first. */
    val behaviours: AttributeValue?
        get() = final["behaviour"]

    /** Each named definition's clauses' `@impl`, in order, for the definitions that have one. */
    val impls: Map<NameArity, List<Impl>>
        get() = definitions.mapValues { it.value.impls }.filterValues { it.isNotEmpty() }

    /**
     * @property at the call that has the effect: the `@` that built it, or the `Module` call
     * @property statement whether [at] is a statement of the module body, so it runs once, where the expander places
     *   it
     * @property tie where an [Effect.Write]'s value came from, `null` for any other effect or a write with no held value
     */
    data class Logged(val effect: Effect, val at: ElixirAst, val statement: Boolean, val tie: Tie?)

    /** @property value what the table held for [name] where `@` read it */
    data class Read(val name: String, val at: ElixirAst, val owner: ExpansionResult.Owner, val value: AttributeValue)

    /** One clause's `@impl`. */
    data class Impl(val kind: DefinitionTable.Kind, val line: Int, val value: AttributeValue)

    /**
     * @property impls each clause's `@impl`, in order
     * @property doc the doc a public definition keeps, or `null` where it keeps none
     * @property hiddenByImpl whether [doc] is `false` for an `@impl` with no `@doc`, not for an `@doc false`
     * @property deprecated the reason the Docs chunk gives, the last clause's, or `null` where it isn't deprecated
     * @property reasons every clause's reason, which `__info__(:deprecated)` keeps one of for each name and arity
     */
    data class DefinitionAttributes(
        val impls: List<Impl>,
        val doc: AttributeValue?,
        val deprecated: AttributeValue?,
        val reasons: List<AttributeValue>,
        val hiddenByImpl: Boolean = false,
    )

    companion object {
        val EMPTY = AttributeLog(
            emptyList(), emptyList(), emptyMap(), emptyMap(), emptyList(), emptySet(), emptyList(), emptyList(), emptyList(),
            typesKnown = true,
        )
    }
}
