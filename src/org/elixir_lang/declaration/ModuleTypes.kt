package org.elixir_lang.declaration

import com.intellij.psi.PsiElement

/** The types of one name and arity that a module held defines, [found]. */
sealed interface ModuleTypes {
    val found: List<TypeFound>

    /** Every type the module defines is known, so where nothing is [found] the module doesn't define it. */
    data class Known(override val found: List<TypeFound>) : ModuleTypes

    /** The module may define a type that isn't [found]. */
    data class Partial(override val found: List<TypeFound>) : ModuleTypes
}

/**
 * The type [name]/[arity], declared at [element]: a `@type`, `@typep` or `@opaque`, the call whose output injects it, or a
 * `.beam`'s type definition.
 *
 * @property module the atom of the module that defines it, `null` where the module's name has no value
 */
data class TypeFound(val module: String?, val name: String, val arity: Int, val element: PsiElement)
