package org.elixir_lang.declaration

import com.intellij.psi.PsiElement

/** The types of one name, at the arities asked for, that a module, or a place, has, [found]. */
sealed interface ModuleTypes {
    val found: List<TypeFound>

    /** Every type it has is known, so where nothing is [found] it has none of them. */
    data class Known(override val found: List<TypeFound>) : ModuleTypes

    /** It may have a type that isn't [found]. */
    data class Partial(override val found: List<TypeFound>) : ModuleTypes
}

/**
 * The type [name]/[arity], declared at [element]: a `@type`, `@typep` or `@opaque`, the call whose output injects it, or a
 * `.beam`'s type definition.
 *
 * @property module the atom of the module that defines it, `null` where no atom names it
 */
data class TypeFound(val module: String?, val name: String, val arity: Int, val element: PsiElement)

/** These types, and those of [others] at an arity none of these has. */
internal fun List<TypeFound>.withOtherArities(others: List<TypeFound>): List<TypeFound> {
    val arities = mapTo(HashSet(), TypeFound::arity)

    return this + others.filter { it.arity !in arities }
}
