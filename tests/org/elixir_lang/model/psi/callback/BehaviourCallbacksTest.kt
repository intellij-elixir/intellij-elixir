package org.elixir_lang.model.psi.callback

import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.ProjectModules
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.locate

class BehaviourCallbacksTest : LegSdkFixtureTestCase() {
    /** The `.beam`'s module is asked for only where a callback has no other element. */
    fun testABehaviourWhoseSourceWritesEachCallbackIsReadWithoutItsCompiledModule() {
        attachSdkSources(module)
        val asker = myFixture.configureByText("asker.ex", "")
        val located = locate(ProjectModules.getInstance(project), asker, "Elixir.GenServer") as ProjectModules.Located.Compiled
        val callbacks = read { BehaviourCallbacks.of(located, "Elixir.GenServer", null) { error("GenServer's compiled module was asked for") } }

        assertContainsElements(callbacks!!.map { it.declaration.name }, "init", "handle_call", "handle_cast", "handle_info", "terminate")
        assertTrue(callbacks.all { it.attribute != null })
    }
}
