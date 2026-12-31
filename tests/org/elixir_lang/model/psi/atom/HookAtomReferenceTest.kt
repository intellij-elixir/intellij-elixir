package org.elixir_lang.model.psi.atom

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.openapi.vfs.VirtualFile
import org.elixir_lang.code_insight.nonDeclarationUsageCountAtCaret
import org.elixir_lang.code_insight.renameTargetAtCaret
import org.elixir_lang.declaration.expanderSwitch
import org.elixir_lang.expander.ExpanderSourceRows.locationOf
import org.elixir_lang.model.psi.config.caret

/** Where the atom beside a module in a LiveView's `on_mount` leads: the clauses of the module's `on_mount/4` it reaches. */
class HookAtomReferenceTest : NamedAtomTestCase() {
    fun testAHooksAtomLeadsToTheClauseThatTakesIt() {
        assertLeads(
            demo(DEMO_ROUTER),
            """
            {DemoWeb.UserAuth, :<caret>require_authenticated}] do: user_auth.ex:219
            {DemoWeb.UserAuth, :<caret>mount_current_scope}] do: user_auth.ex:215
            """,
        )
        assertLeads(demo(SETTINGS), "$SUDO_MODE: user_auth.ex:234")
    }

    /** The fourth clause of `Laid.Hooks` has a guard, which isn't read. */
    fun testAHooksAtomLeadsToEachClauseItReaches() = assertLeads(
        laid(HOOKS),
        """
        on_mount {Laid.Hooks, :<caret>first}: hooks.ex:2
        on_mount {Laid.Hooks, :<caret>default}: hooks.ex:3, hooks.ex:4
        on_mount {Laid.Hooks, :<caret>second}: hooks.ex:5, hooks.ex:8
        on_mount {Laid.Hooks, :<caret>third}: hooks.ex:5, hooks.ex:6
        on_mount {Laid.Hooks, :<caret>unlisted}: hooks.ex:5, hooks.ex:8
        on_mount {Laid.EarlyHooks, :<caret>first}: hooks.ex:12, hooks.ex:13
        on_mount {Laid.EarlyHooks, :<caret>second}: hooks.ex:12, hooks.ex:14
        """,
    )

    /** The clauses a `use` writes in `Laid.UsingHooks` stand between its own two, and the last of them takes any atom. */
    fun testAHooksAtomLeadsToTheClausesItReachesAmongThoseAUseWrites() = assertLeads(
        laid(HOOKS),
        """
        on_mount {Laid.UsingHooks, :<caret>own}: hooks.ex:55
        on_mount {Laid.UsingHooks, :<caret>shared}: hooks.ex:48
        on_mount {Laid.UsingHooks, :<caret>late}: hooks.ex:49
        """,
    )

    /** `Laid.LostHooks` delegates to a module nothing declares, `Laid.RefusingHooks` to clauses that all refuse the atom. */
    fun testAHooksAtomLeadsToTheClausesItReachesThroughADelegation() = assertLeads(
        laid(HOOKS),
        """
        on_mount {Laid.DelegatingHooks, :<caret>default}: hooks.ex:3, hooks.ex:4
        on_mount {Laid.RenamingHooks, :<caret>default}: hooks.ex:107
        on_mount {Laid.LostHooks, :<caret>default}: hooks.ex:112
        on_mount {Laid.RefusingHooks, :<caret>default}: show usages
        """,
    )

    /**
     * A `defdelegate` among a module's own clauses takes whatever reaches it. `Laid.PartlyLostHooks` delegates to a module
     * nothing declares.
     */
    fun testAHooksAtomLeadsThroughADelegationOnlyWhereNoClauseBeforeItRuns() = assertLeads(
        laid(HOOKS),
        """
        on_mount {Laid.MixedHooks, :<caret>admin}: hooks.ex:136
        on_mount {Laid.MixedHooks, :<caret>default}: hooks.ex:12, hooks.ex:14
        on_mount {Laid.OutrankedHooks, :<caret>admin}: hooks.ex:12, hooks.ex:14
        on_mount {Laid.PartlyLostHooks, :<caret>admin}: hooks.ex:146
        on_mount {Laid.PartlyLostHooks, :<caret>default}: hooks.ex:147
        on_mount {Laid.ChainedHooks, :<caret>admin}: hooks.ex:136
        on_mount {Laid.ChainedHooks, :<caret>default}: hooks.ex:12, hooks.ex:14
        """,
    )

    /** A `defdelegate` calls its target with its defaults too, so at another arity, and maybe with the atom elsewhere. */
    fun testAHooksAtomLeadsToTheClausesThatTakeItWhereItsDelegationPutsIt() = assertLeads(
        laid(HOOKS),
        """
        on_mount {Laid.WideningHooks, :<caret>default}: hooks.ex:160
        on_mount {Laid.ShiftingHooks, :<caret>default}: hooks.ex:170
        """,
    )

    /** One `defdelegate`, in the `quote` of `Laid.HookForward`, is both modules'. */
    fun testAHooksAtomLeadsThroughAMacrosDelegationInEachModuleThatUsesIt() =
        assertLeads(laid(HOOKS), "on_mount {Laid.OuterHooks, :<caret>first}: hooks.ex:12, hooks.ex:13")

    fun testAHooksAtomLeadsToTheClausesBelowADelegationThatMayNotBeCompiled() =
        assertLeads(laid(HOOKS), "on_mount {Laid.OptionalHooks, :<caret>first}: hooks.ex:12, hooks.ex:13, hooks.ex:241")

    /** What the splice brings isn't read, so the atom may be any argument of `Laid.KindHooks`. */
    fun testAHooksAtomLeadsToEachClauseItsDelegationMayReachThroughASplice() =
        assertLeads(laid(HOOKS), "on_mount {Laid.SplicedHooks, :<caret>first}: hooks.ex:169, hooks.ex:170, hooks.ex:171")

    /** `Laid.NearHooks` delegates to `Laid.LostHooks`, and `Laid.LoopedHooks` back to `Laid.LoopingHooks`. */
    fun testAHooksAtomLeadsWhereACallDoesWhereItsDelegationsReachNoFunction() {
        assertLeads(
            laid(HOOKS),
            """
            on_mount {Laid.FarHooks, :<caret>default}: hooks.ex:207
            on_mount {Laid.LoopingHooks, :<caret>default}: hooks.ex:179
            """,
        )
        assertLeads(laid(HOOKS), "Laid.FarHooks.<caret>on_mount(: hooks.ex:207", off = "hooks.ex:207")
    }

    /** LiveView applies `on_mount/4` from outside: none here has one it can call. */
    fun testAHooksAtomLeadsToNoFunctionThatCantBeAppliedToIt() = assertLeads(
        laid(HOOKS),
        """
        on_mount {Laid.ShortHooks, :<caret>default}: show usages
        on_mount {Laid.PrivateHooks, :<caret>default}: show usages
        on_mount {Laid.PromisedHooks, :<caret>default}: show usages
        """,
    )

    fun testALiveSessionsHooksLeadToTheClausesTheyReach() = assertLeads(
        laid(HOOKS),
        """
        on_mount: {Laid.Hooks, :<caret>first}: hooks.ex:2
        on_mount: [{Laid.Hooks, :<caret>third}: hooks.ex:5, hooks.ex:6
        {DemoWeb.UserAuth, :<caret>mount_current_scope}: user_auth.ex:215
        """,
    )

    fun testAQuotedHooksAtomLeadsToTheClausesItReaches() {
        assertLeads(builtHook(""":"built""""), """:"<caret>built": built.ex:2""", off = "none")
        assertLeads(builtHook(""":"b\x75ilt""""), """:"<caret>b\x75ilt": built.ex:2""", off = "none")
    }

    /** The hook gets `:"Elixir.built"` and `:late_built`. */
    fun testAnAtomAHooksAtomIsBuiltFromLeadsToNoClause() {
        assertLeads(builtHook(":built"), "BuiltHooks, :<caret>built}: built.ex:2")
        assertLeads(builtHook("Module.concat([:built])"), "concat([:<caret>built]): show usages")
        assertLeads(builtHook("String.to_atom(Enum.join([\"late\", :built], \"_\"))"), "\"late\", :<caret>built]: show usages")
    }

    /** A LiveView whose hook's argument is written [argument]. */
    private fun builtHook(argument: String): VirtualFile? {
        demo(DEMO_ROUTER) ?: return null

        return caller(
            """
            defmodule Laid.BuiltHooks do
              def on_mount(:built, _params, _session, socket), do: {:cont, socket}
              def on_mount(:"Elixir.built", _params, _session, socket), do: {:cont, {1, socket}}
              def on_mount(:late_built, _params, _session, socket), do: {:cont, {2, socket}}
            end

            defmodule Laid.BuiltLive do
              use DemoWeb, :live_view

              on_mount {Laid.BuiltHooks, $argument}

              def render(assigns), do: ~H""
            end
            """,
            "lib/laid/built.ex",
        ).virtualFile
    }

    /** The atom is the function's argument, so it isn't the function's name even where it is spelled as one. */
    fun testAHooksAtomIsNoUsageOfTheFunctionItReaches() {
        demo(DEMO_ROUTER) ?: return
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
        expanderSwitch(true, myFixture.testRootDisposable)
        val file = caller(
            """
            defmodule Laid.NamesakeHooks do
              def on_mount(:on_mount, _params, _session, socket), do: {:cont, socket}
            end

            defmodule Laid.NamesakeLive do
              use DemoWeb, :live_view

              on_mount {Laid.NamesakeHooks, :on_mount}

              def render(assigns), do: ~H""
            end
            """,
            "lib/laid/namesake.ex",
        ).virtualFile
        myFixture.caret(file, "NamesakeHooks, :<caret>on_mount}")
        assertEquals("the atom's link", "namesake.ex:2", destinationsAtCaret(::locationOf))

        myFixture.caret(file, "def <caret>on_mount(")
        val before = myFixture.file.text

        assertEquals(0, myFixture.nonDeclarationUsageCountAtCaret(project))

        myFixture.renameTargetAtCaret("enter")

        assertEquals(before.replace("def on_mount(", "def enter("), myFixture.file.text)
    }

    fun testAnAtomInsideAHooksArgumentKeepsItsOwnUsages() = assertLeads(
        laid(HOOKS),
        """
        {:<caret>role, :admin}}: show usages
        {:role, :<caret>admin}}: show usages
        """,
    )
}
