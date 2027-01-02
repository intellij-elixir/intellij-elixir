package org.elixir_lang.generic_server

import com.intellij.ide.impl.HeadlessDataManager
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.code_insight.GtduNavigation
import org.elixir_lang.code_insight.assertGotoDeclarationChosenAtCaret
import org.elixir_lang.code_insight.assertNoNavigationAtCaret
import org.elixir_lang.code_insight.assertShowUsagesChosenAtCaret
import org.elixir_lang.code_insight.destinationLine
import org.elixir_lang.code_insight.gotoDeclarationDestinationAtCaret
import org.elixir_lang.code_insight.gtduNavigationAtCaret
import org.elixir_lang.declaration.eachExpander
import org.elixir_lang.psi.call.Call

/**
 * Behavioural tests for **GenServer message dispatch**.
 *
 * A GenServer's client API sends a message that the runtime routes to a server callback by matching
 * on the message term:
 *
 *  - `GenServer.call(pid, request)` -> `handle_call(request, from, state)`,
 *  - `GenServer.cast(pid, request)` -> `handle_cast(request, state)`,
 *  - `send(pid, message)` / `Process.send(pid, message, opts)` / `Process.send_after(pid, message, time)` ->
 *    `handle_info(message, state)`.
 *
 * That semantic link drives navigation, exercised here through the real IDE gesture rather than
 * hand-resolved PSI:
 *
 *  - **Navigation:** Ctrl+Click on the message at the send site should jump to the matching handler
 *    clause (e.g. `Process.send(pid, :tick, [])` -> `handle_info(:tick, ...)`).
 */
class GenServerDispatchTest : PlatformTestCase() {
    override fun setUp() {
        super.setUp()
        HeadlessDataManager.fallbackToProductionDataManager(myFixture.testRootDisposable)
    }

    // ---- Navigation: client request -> handler clause ----

    fun testGenServerCallRequestNavigatesToHandleCallClause() {
        myFixture.configureByText(
            "stack.ex",
            """
                defmodule Stack do
                  use GenServer

                  def pop(pid), do: GenServer.call(pid, :<caret>pop)

                  @impl true
                  def handle_call(:pop, _from, [head | tail]) do
                    {:reply, head, tail}
                  end

                  @impl true
                  def handle_cast(:clear, _state) do
                    {:noreply, []}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_call", ":pop")
    }

    fun testGenServerCastRequestNavigatesToHandleCastClause() {
        myFixture.configureByText(
            "stack.ex",
            """
                defmodule Stack do
                  use GenServer

                  def clear(pid), do: GenServer.cast(pid, :<caret>clear)

                  @impl true
                  def handle_call(:pop, _from, [head | tail]) do
                    {:reply, head, tail}
                  end

                  @impl true
                  def handle_cast(:clear, _state) do
                    {:noreply, []}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_cast", ":clear")
    }

    fun testProcessSendMessageNavigatesToHandleInfoClause() {
        myFixture.configureByText(
            "worker.ex",
            """
                defmodule Worker do
                  use GenServer

                  def ping(pid), do: Process.send(pid, :<caret>tick, [])

                  @impl true
                  def handle_info(:tick, state) do
                    {:noreply, state}
                  end

                  @impl true
                  def handle_info(:refresh, state) do
                    {:noreply, state}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_info", ":tick")
    }

    fun testProcessSendAfterMessageNavigatesToHandleInfoClause() {
        myFixture.configureByText(
            "worker.ex",
            """
                defmodule Worker do
                  use GenServer

                  def schedule(pid), do: Process.send_after(pid, :<caret>timeout, 1000)

                  @impl true
                  def handle_info(:tick, state) do
                    {:noreply, state}
                  end

                  @impl true
                  def handle_info(:timeout, state) do
                    {:noreply, state}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_info", ":timeout")
    }

    // ---- Only the message argument itself is the message ----

    fun testAtomInsideATupleMessageDoesNotNavigateToTheHandler() {
        configureCall("{:<caret>ping, 1}", ":ping")
        myFixture.assertShowUsagesChosenAtCaret("An atom inside a tuple message is a bare atom, not the message")
    }

    fun testAtomInsideACallInTheMessageDoesNotNavigateToTheHandler() {
        configureCall("Keyword.get(opts, :<caret>ping)", ":ping")
        myFixture.assertShowUsagesChosenAtCaret("An atom inside a call in the message is a bare atom, not the message")
    }

    fun testQuotedAtomInsideACallInTheMessageDoesNotNavigateToTheHandler() {
        configureCall("Keyword.get(opts, :\"<caret>ping\")", ":ping")
        myFixture.assertNoNavigationAtCaret("An atom inside a call in the message is not the message")
    }

    /** Parentheses leave no trace in the quoted message, so `(:ping)` is `:ping`. */
    fun testParenthesisedRequestNavigatesToTheHandler() {
        configureCall("(:<caret>ping)", ":ping")
        assertRequestNavigatesToHandler("handle_call", ":ping")
    }

    fun testRequestNavigatesToTheHandlerOfAParenthesisedAtom() {
        configureCall(":<caret>ping", "(:ping)")
        assertRequestNavigatesToHandler("handle_call", "(:ping)")
    }

    fun testRequestNavigatesToTheHandlerThatMatchesTheAtomWithAVariable() {
        configureCall(":<caret>ping", ":ping = message")
        assertRequestNavigatesToHandler("handle_call", ":ping = message")
    }

    fun testRequestDoesNotNavigateToAHandlerThatMatchesAnotherAtomWithAVariable() {
        configureCall(":<caret>ping", ":other = message")
        myFixture.assertShowUsagesChosenAtCaret()
    }

    fun testAtomInsideAParenthesisedTupleMessageDoesNotNavigateToTheHandler() {
        configureCall("({:<caret>ping, 1})", ":ping")
        myFixture.assertShowUsagesChosenAtCaret("An atom inside a tuple message is a bare atom, not the message")
    }

    // ---- The atoms match by value, however each is written ----

    /** `:"pop"` is the same atom as `:pop`, so it reaches the same handler. */
    fun testQuotedRequestNavigatesToTheBareAtomsHandler() {
        myFixture.configureByText(
            "stack.ex",
            """
                defmodule Stack do
                  use GenServer

                  def pop(pid), do: GenServer.call(pid, :"<caret>pop")

                  @impl true
                  def handle_call(:pop, _from, [head | tail]) do
                    {:reply, head, tail}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_call", ":pop")
    }

    fun testBareRequestNavigatesToTheQuotedAtomsHandler() {
        configureCall(":<caret>ping", ":\"ping\"")
        assertRequestNavigatesToHandler("handle_call", ":\"ping\"")
    }

    fun testQuotedRequestNavigatesToTheQuotedAtomsHandler() {
        configureCall(":\"<caret>ping\"", ":\"ping\"")
        assertRequestNavigatesToHandler("handle_call", ":\"ping\"")
    }

    fun testSingleQuotedCastRequestNavigatesToHandleCastClause() {
        myFixture.configureByText(
            "stack.ex",
            """
                defmodule Stack do
                  use GenServer

                  def ping(pid), do: GenServer.cast(pid, :'<caret>ping')

                  @impl true
                  def handle_cast(:ping, state) do
                    {:noreply, state}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_cast", ":ping")
    }

    /** The escape tells the atom's value from its content with the quotes stripped. */
    fun testEscapedProcessSendMessageNavigatesToHandleInfoClause() {
        myFixture.configureByText(
            "worker.ex",
            """
                defmodule Worker do
                  use GenServer

                  def ping(pid), do: Process.send(pid, :"<caret>ping\x20pong", [])

                  @impl true
                  def handle_info(:"ping pong", state) do
                    {:noreply, state}
                  end
                end
            """.trimIndent()
        )
        assertRequestNavigatesToHandler("handle_info", ":\"ping pong\"")
    }

    /** From Elixir 1.14 a bare atom's `µ` (micro sign) is `μ` (Greek mu). */
    fun testBareRequestNavigatesToTheHandlerOfTheAtomItNormalizesTo() {
        configureCall(":<caret>${"μ"}", ":${"µ"}")
        assertRequestNavigatesToHandler("handle_call", ":${"µ"}")
    }

    /** A quoted atom is not normalized, so `:"µ"` is not `:µ`. */
    fun testQuotedMicroSignRequestDoesNotNavigateToTheBareMicroSignHandler() {
        configureCall(":\"<caret>${"µ"}\"", ":${"µ"}")
        myFixture.assertNoNavigationAtCaret("A quoted atom is not normalized")
    }

    fun testComposedRequestNavigatesToTheDecomposedAtomsHandler() {
        configureCall(":caf<caret>${"é"}", ":caf${"é"}")
        assertRequestNavigatesToHandler("handle_call", ":caf${"é"}")
    }

    fun testInterpolatedRequestDoesNotNavigateToTheHandler() {
        configureCall(":\"<caret>ping#{n}\"", ":ping")
        myFixture.assertNoNavigationAtCaret("An interpolated atom has no value")
    }

    /**
     * A module with `ping/3` sending [message] by `GenServer.call/2`, and `handle_call/3` clauses for
     * [handler] and `:pong`.
     */
    private fun configureCall(message: String, handler: String) {
        myFixture.configureByText(
            "stack.ex",
            """
                defmodule Stack do
                  use GenServer

                  def ping(pid, opts, n), do: GenServer.call(pid, $message)

                  @impl true
                  def handle_call($handler, _from, state) do
                    {:reply, :ok, state}
                  end

                  @impl true
                  def handle_call(:pong, _from, state) do
                    {:reply, :ok, state}
                  end
                end
            """.trimIndent()
        )
    }

    fun testAMessageNavigatesToTheHandlerBelowAHeadWithDefaults() {
        myFixture.configureByText("worker.ex", worker("  def handle_info(msg, state, extra \\\\ nil)\n\n"))
        assertRequestNavigatesToHandler("handle_info", ":tick")
    }

    /** The server calls `handle_info/2`. */
    fun testAMessageNavigatesToNoHandlerOfAnotherArity() {
        myFixture.configureByText("worker.ex", worker(""))
        myFixture.assertShowUsagesChosenAtCaret()
    }

    /** The default comes first, so the server's message is the second parameter. */
    fun testAMessageNavigatesPastALeadingDefaultToTheParameterItReaches() {
        myFixture.configureByText("worker.ex", leadingDefault(":<caret>tick"))
        myFixture.assertGotoDeclarationChosenAtCaret()
        assertEquals(
            myFixture.file.text.indexOf("handle_cast(:ping, :tick, state)"),
            myFixture.gotoDeclarationDestinationAtCaret()?.textRange?.startOffset
        )
    }

    fun testAMessageThatEqualsALeadingDefaultNavigatesToTheHandlerThatTakesItAsTheMessage() {
        myFixture.configureByText("worker.ex", leadingDefault(":<caret>ping"))
        myFixture.assertGotoDeclarationChosenAtCaret()
        assertEquals(
            myFixture.file.text.indexOf("handle_cast(:ping, _message, state)"),
            myFixture.gotoDeclarationDestinationAtCaret()?.textRange?.startOffset
        )
    }

    /** Elixir allows only variables in a head without a body, so this one is still being typed. */
    fun testAMessageNavigatesToNoHandlerWithoutABody() {
        myFixture.configureByText(
            "worker.ex",
            "defmodule Worker do\n  use GenServer\n\n  def ping(pid), do: GenServer.cast(pid, :<caret>ping)\n\n" +
                "  def handle_cast(:ping, state)\nend\n"
        )
        myFixture.assertShowUsagesChosenAtCaret()
    }

    private fun leadingDefault(message: String): String =
        "defmodule Worker do\n  use GenServer\n\n  def ping(pid), do: GenServer.cast(pid, $message)\n\n" +
            "  def handle_cast(prefix \\\\ :ping, message, state)\n\n" +
            "  def handle_cast(:ping, :tick, state), do: {:noreply, state}\n" +
            "  def handle_cast(:ping, _message, state), do: {:noreply, state}\nend\n"

    private fun worker(head: String): String =
        "defmodule Worker do\n  use GenServer\n\n  def ping, do: Process.send_after(self(), :<caret>tick, 10)\n\n$head" +
            "  def handle_info(:tick, state, extra), do: {:noreply, {state, extra}}\n\n" +
            "  def handle_info(:refresh, state, _extra), do: {:noreply, state}\nend\n"

    // ---- Every clause the message reaches ----

    fun testAMessageNavigatesToEachHandlerItReaches() = assertSends(
        Send("GenServer.call(pid, :<caret>unknown)", CALLS, CATCH_ALL),
        Send("GenServer.call(pid, :<caret>pop)", CALLS, POP),
        Send("GenServer.call(pid, :<caret>pop)", listOf(POP_NOT_EMPTY, CATCH_ALL), POP_NOT_EMPTY, CATCH_ALL),
        Send("GenServer.call(pid, :<caret>pop, 5000)", CALLS, POP),
        Send("GenServer.call(pid, :<caret>unknown, 5000)", CALLS, CATCH_ALL),
        Send("Process.send(self(), :<caret>unknown, [])", INFOS, GUARDED, INFO),
        Send("Process.send_after(self(), :<caret>unknown, 100, [])", INFOS, GUARDED, INFO),
        Send("send(self(), :<caret>load)", listOf(LOAD), LOAD),
        Send("send(self(), :<caret>load)", listOf(INFO), INFO),
        Send("send(self(), :<caret>load)", listOf("start(state)")),
    )

    fun testAPipedValueIsTheServer() = assertSends(
        Send("pid |> GenServer.call(:<caret>pop, 5000)", CALLS, POP),
        Send("pid |> GenServer.call(:<caret>unknown)", CALLS, CATCH_ALL),
        Send("pid |> GenServer.call(:<caret>unknown, 5000)", CALLS, CATCH_ALL),
        Send("self() |> send(:<caret>load)", listOf(LOAD), LOAD),
        Send("self() |> send(:<caret>unknown)", listOf(INFO), INFO),
        Send("pid |> send(:<caret>unknown)", listOf(INFO)),
        Send("pid |> (GenServer.call(:<caret>pop, 5000))", CALLS, POP),
        Send("pid |> ((GenServer.call(:<caret>pop, 5000)))", CALLS, POP),
        Send("pid |> (GenServer.call(:<caret>pop, 5000) |> inspect())", CALLS, POP),
        Send("pid |> GenServer.call(:pop, :<caret>infinity)", CALLS),
        Send("pid |> GenServer.call({:pop, 1}, :<caret>infinity)", CALLS),
    )

    fun testAMessageWrittenWithAMatchNavigatesToItsHandler() = assertSends(
        Send("GenServer.call(pid, message = :<caret>get)", listOf("handle_call(:get, _from, state)"), "handle_call(:get, _from, state)"),
    )

    fun testADefaultIsWhatTheServerLeavesOut() {
        val tick = "handle_info(:internal, :tick, state)"
        val other = "handle_info(tag, msg, _state)"
        val head = "def handle_info(tag \\\\ :internal, msg, state)"

        assertSends(
            Send("send(self(), :<caret>tick)", listOf(tick, other), tick, above = head),
            Send("send(self(), :<caret>internal)", listOf(tick, other), other, above = head),
        )
    }

    fun testAHandlerWhoseParametersASpliceMovesIsOneThatDoesntWriteTheMessage() {
        val spliced = "handle_info(tag \\\\ 1, :load, unquote_splicing(rest))"

        assertSends(
            Send("send(self(), :<caret>load)", listOf(spliced), spliced),
            Send("send(pid, :<caret>load)", listOf(spliced)),
        )
    }

    /** `handle_info/2` is called with both its arguments, so no default moves the message. */
    fun testAHandlerWithASpliceBesideAHeadWithADefaultWritesTheMessage() {
        val spliced = "handle_info(:load, unquote_splicing(rest))"

        assertSends(
            Send("Process.send(pid, :<caret>load, [])", listOf(spliced), spliced, above = "def handle_info(message, state \\\\ nil)"),
            Send("Process.send(pid, :<caret>load, [])", listOf(spliced), spliced, above = "def handle_info(message \\\\ :x, state)"),
        )
    }

    /** A `Stack`'s call to another server isn't handled by the `Stack`'s own catch-all. */
    fun testAMessageToAnotherServerNavigatesToNoCatchAll() {
        myFixture.addFileToProject("other.ex", "defmodule Other do\nend\n\ndefmodule Other.Counter do\nend\n")
        val calls = listOf(CATCH_ALL)

        assertSends(
            Send("GenServer.call(Other, :<caret>get)", calls),
            Send("GenServer.call(:counter, :<caret>get)", calls),
            Send("GenServer.call(:\"Elixir.Other\", :<caret>get)", calls),
            Send("GenServer.call(:\"counter_1\", :<caret>get)", calls),
            Send("GenServer.call(@name, :<caret>get)", calls, above = "@name Other"),
            Send("GenServer.call(@name, :<caret>get)", calls, above = "@name :counter"),
            Send("GenServer.call((@name), :<caret>get)", calls, above = "@name :counter"),
            Send("GenServer.call(Counter, :<caret>get)", calls, module = "Counter", above = "alias Other.Counter"),
            Send("GenServer.call(Missing, :<caret>get)", calls, module = "MissingServer"),
            Send("Other |> GenServer.call(:<caret>get)", calls),
            Send("GenServer.call(Other, :<caret>pop)", CALLS, POP),
        )
    }

    fun testAMessageToTheModulesOwnServerNavigatesToItsCatchAll() {
        val calls = listOf(CATCH_ALL)
        val infos = listOf(INFO)

        assertSends(
            *listOf(
                "__MODULE__" to "",
                "Counter" to "alias __MODULE__",
                "@name" to "@name __MODULE__",
                "@name" to "alias __MODULE__\n  @name Counter",
                "(@name)" to "@name __MODULE__",
                ":\"Elixir.MyApp.Counter\"" to "",
                "@name" to "@name :\"Elixir.MyApp.Counter\"",
            ).flatMap { (server, above) ->
                listOf(
                    Send("GenServer.call($server, :<caret>unknown)", calls, CATCH_ALL, module = "MyApp.Counter", above = above),
                    Send("send($server, :<caret>unknown)", infos, INFO, module = "MyApp.Counter", above = above),
                )
            }.toTypedArray(),
        )
    }

    /** Which server isn't known, so a call may be to this one, and a message to a process may be to any. */
    fun testAMessageToAServerThatIsntKnown() {
        val calls = listOf(CATCH_ALL)

        assertSends(
            Send("GenServer.call(@name, :<caret>unknown)", calls, CATCH_ALL),
            Send("GenServer.call(@name, :<caret>unknown)", calls, CATCH_ALL, above = "@server Other\n  @name @server"),
            Send("GenServer.call({:via, Registry, {Names, 1}}, :<caret>unknown)", calls, CATCH_ALL),
            Send("GenServer.call(:\"counter_#{pid}\", :<caret>unknown)", calls, CATCH_ALL),
            Send("GenServer.call({Counter, node()}, :<caret>unknown)", calls, CATCH_ALL),
        )
    }

    fun testAMessageToAProcessThatIsntKnownToBeThisOneNavigatesToNoCatchAll() {
        val infos = listOf(INFO)

        assertSends(
            Send("send(pid, :<caret>unknown)", INFOS),
            Send("Process.send(pid, :<caret>unknown, [])", INFOS),
            Send("Process.send_after(pid, :<caret>unknown, 100)", INFOS),
            Send("Process.send_after(pid, :<caret>unknown, 100, [])", INFOS),
            Send("send(Other, :<caret>unknown)", infos),
            Send("send(:counter, :<caret>unknown)", infos),
            Send("send(@name, :<caret>unknown)", infos, above = "@name Other"),
            Send("send(@name, :<caret>unknown)", infos),
            Send("send({Counter, node()}, :<caret>unknown)", infos),
            Send("pid = self()\n    send(pid, :<caret>unknown)", infos),
            Send("self = self()\n    send(self, :<caret>unknown)", infos),
        )
    }

    fun testAMessageToAProcessNavigatesToTheHandlersThatWriteIt() {
        val matched = "handle_info(:load = message, state)"

        assertSends(
            Send("Process.send(pid, :<caret>load, [])", listOf(INFO, LOAD), LOAD),
            Send("send(pid, :<caret>load)", listOf(INFO, LOAD), LOAD),
            Send("Process.send(pid, :<caret>load, [])", listOf(matched), matched),
            Send("Process.send(pid, :<caret>load, [])", listOf("handle_info(message, state) when message == :load")),
        )
    }

    /** Code in a `quote` runs in the module that uses it, whose process and `__MODULE__` aren't the `Stack`'s. */
    fun testAMessageThatAQuoteSendsItsCallersProcessNavigatesToNoCatchAll() {
        val calls = listOf(CATCH_ALL)
        val infos = listOf(INFO)

        assertSends(
            quoted("Process.send(self(), :<caret>unknown, [])", infos),
            quoted("Process.send(self(), :<caret>load, [])", listOf(INFO, LOAD), LOAD),
            quoted("Process.send(__MODULE__, :<caret>unknown, [])", infos),
            quoted("GenServer.call(__MODULE__, :<caret>unknown)", calls),
            quoted("@name __MODULE__\n      GenServer.call(@name, :<caret>unknown)", calls),
            quoted("GenServer.call(@name, :<caret>unknown)", calls, above = "@name __MODULE__"),
            quoted("Process.send(@name, :<caret>unknown, [])", infos, above = "@name __MODULE__"),
            quoted("@name Stack\n      GenServer.call(@name, :<caret>unknown)", calls, CATCH_ALL),
            quoted("GenServer.call(Stack, :<caret>unknown)", calls, CATCH_ALL),
            quoted("GenServer.call(unquote(__MODULE__), :<caret>unknown)", calls, CATCH_ALL),
        )
    }

    private fun quoted(send: String, handlers: List<String>, vararg expected: String, above: String = "") =
        Send("quote do\n      $send\n    end", handlers, *expected, above = above)

    /** A private macro's `quote` runs in its own module, whose attribute it reads. */
    fun testAMessageThatAPrivateMacroSendsTheServerAnAttributeNamesNavigatesToItsCatchAll() {
        fun ask(send: String) = "@name Stack\n\n  defmacrop ask do\n    quote do\n      $send\n    end\n  end"

        assertSends(
            Send("ask()", listOf(CATCH_ALL), CATCH_ALL, above = ask("GenServer.call(@name, :<caret>unknown)")),
            Send("ask()", listOf(INFO), INFO, above = ask("Process.send(@name, :<caret>unknown, [])")),
        )
    }

    /** An attribute is the module's that reads it, wherever the `quote` that sets it is written. */
    fun testAMessageToTheServerAUsesAttributeNamesNavigatesToItsCatchAll() {
        myFixture.addFileToProject(
            "named.ex",
            "defmodule Named do\n  defmacro __using__(_) do\n    quote do\n      @name __MODULE__\n    end\n  end\nend\n",
        )

        assertSends(
            Send("GenServer.call(@name, :<caret>unknown)", listOf(CATCH_ALL), CATCH_ALL, above = "use Named"),
            Send("Process.send(@name, :<caret>unknown, [])", listOf(INFO), INFO, above = "use Named"),
        )
    }

    /** A module's own `send/2` is read as `Kernel`'s. */
    fun testAMessageOfTheModulesOwnSendNavigatesToTheHandler() = assertSends(
        Send(
            "send(self(), :<caret>load)",
            listOf("send(server, message)", LOAD),
            LOAD,
            above = "import Kernel, except: [send: 2]",
        ),
    )

    /**
     * [send] in a function of [module], below the lines [above] and before a clause for each of [handlers], leads to
     * [expected]; to the message's own usages where that is empty.
     */
    private class Send(
        val send: String,
        val handlers: List<String>,
        vararg val expected: String,
        val module: String = "Stack",
        val above: String = "",
    ) {
        val text: String
            get() = "defmodule $module do\n  $above\n\n  def run(pid) do\n    $send\n  end\n\n" +
                handlers.joinToString("") { "  def $it, do: {:noreply, state}\n" } + "end\n"

        fun row(reached: List<String>): String = "$module, $above, $send, $handlers: ${reached.sorted().ifEmpty { listOf("show usages") }}"
    }

    /** Go to Declaration from each of [sends], with each setting. */
    private fun assertSends(vararg sends: Send) = eachExpander(module, testRootDisposable) {
        assertEquals(
            sends.joinToString("\n") { it.row(it.expected.toList()) },
            sends.joinToString("\n") { send ->
                myFixture.configureByText("sends.ex", send.text)
                send.row(
                    when (val navigation = myFixture.gtduNavigationAtCaret()) {
                        is GtduNavigation.GotoDeclaration ->
                            navigation.targets.map { it.destinationLine().text.trim().removePrefix("def ").substringBefore(", do:") }
                        GtduNavigation.None -> listOf("none")
                        is GtduNavigation.ShowUsages -> emptyList()
                    }
                )
            },
        )
    }

    /**
     * Asserts that Ctrl+Click on the GenServer request under the caret chooses "go to declaration"
     * and lands **inside the specific handler clause that matches the request** - i.e. the
     * `def handlerName(request, ...)` call-definition clause, verified by PSI ancestry rather than a
     * loose "somewhere after" offset comparison.
     */
    private fun assertRequestNavigatesToHandler(handlerName: String, request: String) {
        // Independently locate the exact call-definition clause that handles this request.
        val expectedClause = expectedHandlerClause(handlerName, request)

        myFixture.assertGotoDeclarationChosenAtCaret(
            "Ctrl+Click on the GenServer request should go to the $handlerName clause"
        )

        val destination = myFixture.gotoDeclarationDestinationAtCaret()
        assertNotNull("Go To Declaration produced no destination element", destination)
        assertTrue(
            "Go To Declaration must land inside the $handlerName($request, ...) clause, " +
                "landed on: '${destination?.text}'",
            PsiTreeUtil.isAncestor(expectedClause, destination!!, false)
        )
    }

    /**
     * The `def <handlerName>(<request>, ...) do ... end` call-definition clause: found by locating the
     * inner `handlerName(<request>, ...)` head call whose first primary argument is [request], then
     * taking its enclosing `def` call.
     */
    private fun expectedHandlerClause(handlerName: String, request: String): PsiElement {
        val head = PsiTreeUtil.collectElementsOfType(myFixture.file, Call::class.java)
            .firstOrNull { call ->
                val args = call.primaryArguments()
                call.functionName() == handlerName && args != null && args.isNotEmpty() && args[0]?.text == request
            }
        assertNotNull("Fixture must define $handlerName($request, ...)", head)
        val clause = PsiTreeUtil.getParentOfType(head, Call::class.java, true)
        assertNotNull("Handler head $handlerName($request, ...) must be inside a def clause", clause)
        return clause!!
    }

    private companion object {
        const val POP = "handle_call(:pop, _from, state)"
        const val POP_NOT_EMPTY = "handle_call(:pop, _from, [head | tail])"
        const val CATCH_ALL = "handle_call(request, from, state)"
        val CALLS = listOf(POP, CATCH_ALL)
        const val LOAD = "handle_info(:load, state)"
        const val GUARDED = "handle_info(message, state) when is_tuple(message)"
        const val INFO = "handle_info(message, state)"
        val INFOS = listOf(GUARDED, INFO)
    }
}
