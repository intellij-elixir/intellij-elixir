package org.elixir_lang.psi.stub

import com.intellij.util.concurrency.annotations.RequiresReadLock
import org.elixir_lang.Module
import org.elixir_lang.psi.Import
import org.elixir_lang.psi.Require
import org.elixir_lang.psi.Use
import org.elixir_lang.psi.call.SyntacticCall
import org.elixir_lang.psi.impl.ModuleName
import org.elixir_lang.psi.impl.call.CanonicallyNamedImpl

/** A call that can put a module's macro output into the module it runs in: `use`, `require`, `import`, `@before_compile`. */
object InjectingCall {
    /**
     * The index names of the modules [call] names as written, with `__MODULE__` expanded; none where it injects nothing.
     * An alias is not resolved, so `use U` after `alias Lib.U` names `U`, and a module named only at run time, as
     * `__MODULE__` is in a `quote`, is none.
     */
    @JvmStatic
    @RequiresReadLock
    fun targets(call: SyntacticCall): Set<String> =
        moduleNames(call)
            .flatMap { CanonicallyNamedImpl.expandModuleNames(it.name, call) }
            .mapNotNullTo(LinkedHashSet()) { name -> name?.takeIf { Module.atom(it) != null } }

    private fun moduleNames(call: SyntacticCall): List<ModuleName> =
        when {
            call.moduleAttributeName() == "@before_compile" -> listOfNotNull(call.firstPrimaryArgumentAttributeModuleName())
            Use.`is`(call) || Require.`is`(call) || Import.`is`(call) -> call.firstPrimaryArgumentModuleNames()
            else -> emptyList()
        }
}
