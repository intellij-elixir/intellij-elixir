package org.elixir_lang.reference.resolver.atom.resolvable

import com.intellij.psi.ResolveResult
import org.elixir_lang.psi.ElixirAtom
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.reference.resolver.atom.Resolvable
import org.elixir_lang.reference.resolver.Module as ModuleResolver

/** The modulars [module] names. */
class Exact(private val module: ModuleName) : Resolvable() {
    override fun resolve(element: ElixirAtom): Array<ResolveResult> =
        ModuleResolver
            .resolvePreferred(element, module, incompleteCode = false)
            .toTypedArray<ResolveResult>()
}
