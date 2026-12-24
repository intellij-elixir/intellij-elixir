package org.elixir_lang.code_insight.enter

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.codeInsight.template.impl.LiveTemplateCompletionContributor
import com.intellij.codeInsight.template.impl.TemplateManagerImpl
import com.intellij.testFramework.fixtures.CompletionAutoPopupTester
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.declaration.legSdkWhenTheExpanderIsOn
import org.elixir_lang.injection.markdown.assertNoProblems
import org.elixir_lang.injection.markdown.compare

/** Enter at the end of an unclosed `do` writes its `end`, at the depth of the line the call starts on. */
class EndAfterDoTest : PlatformTestCase() {
    private lateinit var tester: CompletionAutoPopupTester
    private var files = 0

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        tester = CompletionAutoPopupTester(myFixture)
        LiveTemplateCompletionContributor.setShowTemplatesInTests(true, testRootDisposable)
    }

    fun testEndAfterDo() {
        val rows = listOf(
            "def foo(x) do",
            "def foo(x) when is_atom(x) do",
            "test \"x\" do",
            "test \"x\", %{a: a} do",
            "describe \"x\" do",
            "defmodule Foo do",
            "scope \"/\", RWeb do",
            "foo [1] do",
            "foo 1 do",
            "foo :a do",
            "defimpl P, for: Foo do",
        ).map { inModule(it) } + listOf(
            inBody("case g(user) do"),
            Row("<caret>", "defmodule Foo do", "defmodule Foo do\n  ▮\nend"),
            Row(
                "defmodule M do\n  def f(x) do\n    y = fn y -> y end\n    <caret>\n  end\nend\n",
                "if g(x) do",
                "defmodule M do\n  def f(x) do\n    y = fn y -> y end\n    if g(x) do\n      ▮\n    end\n  end\nend\n",
            ),
            Row(
                "defmodule M do\n  def f(x) do\n    <caret>\n    |> g()\n  end\nend\n",
                "if g(x) do",
                "defmodule M do\n  def f(x) do\n    if g(x) do\n      ▮\n    end\n    |> g()\n  end\nend\n",
            ),
            Row(
                "defmodule M do\n  def f(x), do: x\n  <caret>\nend\n",
                "def g(x) do",
                "defmodule M do\n  def f(x), do: x\n  def g(x) do\n    ▮\n  end\nend\n",
            ),
        )

        check(rows, list = true)
    }

    fun testEndAfterDoInDocumentationCode() {
        val rows = listOf(
            Row(
                "defmodule M do\n  @doc \"\"\"\n  Text\n\n      <caret>\n  \"\"\"\nend\n",
                "case g(x) do",
                "defmodule M do\n  @doc \"\"\"\n  Text\n\n      case g(x) do\n        ▮\n      end\n  \"\"\"\nend\n",
            )
        )

        check(rows, list = false)
        check(rows, list = true)
    }

    fun testEndAfterDoAtTwoCarets() {
        val rows = listOf(
            Row(
                "def f(a) do\n  <caret>\nend\ndef g(a) do\n  <caret>\nend\n",
                "if a do",
                "def f(a) do\n  if a do\n    ▮\n  end\nend\ndef g(a) do\n  if a do\n    ▮\n  end\nend\n",
            )
        )

        check(rows, list = true, listOpen = true)
        check(rows, list = false)
    }

    fun testEndAfterDoWithTheListOpen() {
        check(bareNameRows(), list = true, listOpen = true)
    }

    fun testEndAfterDoBeforeTheListOpens() {
        check(bareNameRows(), list = false)
    }

    fun testNoSecondEnd() {
        check(
            listOf(
                Row(
                    "defmodule M do\n  <caret>\n    x\n  end\nend\n",
                    "def foo(x) do",
                    "defmodule M do\n  def foo(x) do\n    ▮\n    x\n  end\nend\n",
                ),
                Row(
                    "defmodule M do\n  def f(user) do\n    <caret>\n      x\n    end\n  end\nend\n",
                    "case user do",
                    "defmodule M do\n  def f(user) do\n    case user do\n      ▮\n      x\n    end\n  end\nend\n",
                ),
            ),
            list = true
        )
    }

    fun testInsideBrackets() {
        val rows = listOf(
            inModule("foo(if g(x) do", closing = "end)"),
            inModule("foo(if x do", closing = "end)"),
            inModule("[if g(x) do", closing = "end]"),
            inModule("{:ok, if g(x) do", closing = "end}"),
            Row(
                "defmodule M do\n  foo(<caret>, 1)\nend\n",
                "if g(x) do",
                "defmodule M do\n  foo(if g(x) do\n    ▮\n  end, 1)\nend\n",
            ),
        )

        check(rows, list = true)
        check(rows, list = false)
    }

    fun testNothingWritten() {
        check(
            listOf(
                Row(
                    "defmodule M do\n  <caret>\nend\n",
                    "def foo(x) do ",
                    "defmodule M do\n  def foo(x) do \n  ▮end\nend\n",
                ),
                Row(
                    "defmodule M do\n  <caret> # why\nend\n",
                    "def foo(x) do",
                    "defmodule M do\n  def foo(x) do\n    ▮# why\nend\n",
                ),
                Row(
                    "defmodule M do\n  @doc \"\"\"\n  <caret>\n  \"\"\"\nend\n",
                    "what to do",
                    "defmodule M do\n  @doc \"\"\"\n  what to do\n  ▮\n  \"\"\"\nend\n",
                ),
                Row(
                    "defmodule M do\n  def f(x) do\n    if x do\n      y\n    <caret>\n    end\n  end\nend\n",
                    "else",
                    "defmodule M do\n  def f(x) do\n    if x do\n      y\n    else\n      ▮\n    end\n  end\nend\n",
                ),
                Row("<%= if g(@x) <caret> %>\n", "do", "<%= if g(@x) do\n ▮%>\n", "page.html.eex"),
                Row("<%= if g(@x) <caret> %>\n", "do", "<%= if g(@x) do\n ▮%>\n", "page.html.heex"),
                Row(
                    "defmodule M do\n  <caret>\nend\n",
                    "Enum.map(x, fn y ->",
                    "defmodule M do\n  Enum.map(x, fn y ->\n  ▮end)\nend\n",
                ),
            ),
            list = false
        )
    }

    fun testKeywordKeysAreNotBlocks() {
        check(
            listOf(
                Row(
                    "defmodule M do\n  [do: x, end: 1, fn: 2]\n  <caret>\nend\n",
                    "g(x) do",
                    "defmodule M do\n  [do: x, end: 1, fn: 2]\n  g(x) do\n    ▮\n  end\nend\n",
                ),
                Row(
                    "defmodule M do\n  <caret>\n  [end: 1]\nend\n",
                    "g(x) do",
                    "defmodule M do\n  g(x) do\n    ▮\n  end\n  [end: 1]\nend\n",
                ),
            ),
            list = false
        )
    }

    /** A field or function named after a dot, as `p.end`, opens and closes no block. */
    fun testNamesAfterADotAreNotBlocks() {
        runInEdtAndWait { legSdkWhenTheExpanderIsOn(module, testRootDisposable) }
        check(
            listOf(
                Row(
                    "defmodule M do\n  x = p.end\n  <caret>\nend\n",
                    "g(x) do",
                    "defmodule M do\n  x = p.end\n  g(x) do\n    ▮\n  end\nend\n",
                ),
            ),
            list = false
        )
        // Only the lines are compared: where the caret lands is the formatter's answer.
        runInEdtAndWait {
            myFixture.configureByText("${files++}caret.ex", "def f(p) do\n  p.do<caret>\n")
            myFixture.type('\n')
        }
        val lines = runInEdtAndGet { myFixture.editor.document.text.lines().map(String::trim) }
        assertEquals(listOf("def f(p) do", "p.do", "", ""), lines)
        // The list offers the module's functions, and Enter accepts `do` as a call.
        val mod = "defmodule Mod do\n  def unquote(:do)(), do: 1\n  def done(), do: 2\nend\n\n"
        check(
            listOf(
                Row(
                    "${mod}defmodule User do\n  def f do\n    Mod<caret>\n  end\nend\n",
                    ".do",
                    "${mod}defmodule User do\n  def f do\n    Mod.do(▮)\n  end\nend\n",
                )
            ),
            list = true,
            listOpen = true
        )
    }

    fun testSettingOff() {
        val settings = CodeInsightSettings.getInstance()
        val was = settings.INSERT_BRACE_ON_ENTER
        settings.INSERT_BRACE_ON_ENTER = false
        try {
            val case = inBody("case user do", closing = null)
            check(listOf(case), list = true, listOpen = true)
            check(listOf(case, inModule("def foo(x) do", closing = null)), list = false)
        } finally {
            settings.INSERT_BRACE_ON_ENTER = was
        }
    }

    fun testEndAfterDoOnAContinuationLine() {
        val rows = listOf(
            Row(
                "defmodule M do\n  def foo(x)\n      <caret>\nend\n",
                "when is_atom(x) do",
                "defmodule M do\n  def foo(x)\n      when is_atom(x) do\n    ▮\n  end\nend\n",
            ),
            Row(
                "defmodule M do\n  def foo(%{\n        a: a\n  <caret>\nend\n",
                "}) do",
                "defmodule M do\n  def foo(%{\n        a: a\n  }) do\n    ▮\n  end\nend\n",
            ),
            Row(
                "defmodule MTest do\n  use ExUnit.Case\n\n  test \"x\",\n       <caret>\nend\n",
                "%{conn: conn} do",
                "defmodule MTest do\n  use ExUnit.Case\n\n  test \"x\",\n       %{conn: conn} do\n    ▮\n  end\nend\n",
            ),
            Row(
                "defmodule M do\n  def f(x) do\n    with {:ok, a} <- g(x),\n         <caret>\n  end\nend\n",
                "{:ok, b} <- h(a) do",
                "defmodule M do\n  def f(x) do\n    with {:ok, a} <- g(x),\n         {:ok, b} <- h(a) do\n      ▮\n    end\n  end\nend\n",
            ),
            Row(
                "defmodule M do\n  def f(x) do\n    x\n    |> g()\n    <caret>\n  end\nend\n",
                "|> case do",
                "defmodule M do\n  def f(x) do\n    x\n    |> g()\n    |> case do\n      ▮\n    end\n  end\nend\n",
            ),
            Row(
                "defmodule M do\n  def f(x) do\n    case x do\n      <caret>\n    end\n  end\nend\n",
                "1 -> if g(y) do",
                "defmodule M do\n  def f(x) do\n    case x do\n      1 -> if g(y) do\n        ▮\n      end\n    end\n  end\nend\n",
            ),
        )

        check(rows, list = true)
        check(rows, list = false)
    }

    /** A space after `do` or `fn` writes ` end` only where the block has none yet. */
    fun testSpaceAfterDo() {
        val rows = listOf(
            "if x do<caret>\n  y\nend\n" to "if x do ▮\n  y\nend\n",
            "Enum.map(l, fn<caret> x -> x end)\n" to "Enum.map(l, fn ▮ x -> x end)\n",
            "defmodule M do\n  if x do<caret>\nend\n" to "defmodule M do\n  if x do ▮ end\nend\n",
            "defmodule M do\n  fn<caret>\nend\n" to "defmodule M do\n  fn ▮ end\nend\n",
            "if x do<caret>" to "if x do ▮ end",
            "fn<caret>" to "fn ▮ end",
            "do<caret>" to "do ▮ end",
            "def f(p) do\n  x = p.end\n  if x do<caret>\nend\n" to "def f(p) do\n  x = p.end\n  if x do ▮ end\nend\n",
            "def f(p) do\n  x = p.\n    end\n  if x do<caret>\nend\n" to "def f(p) do\n  x = p.\n    end\n  if x do ▮ end\nend\n",
            "if x do<caret>\n  p.do\nend\n" to "if x do ▮\n  p.do\nend\n",
            "def f(p) do\n  p.do<caret>\n" to "def f(p) do\n  p.do ▮\n",
        )
        assertNoProblems {
            for ((text, expected) in rows) {
                runInEdtAndWait {
                    myFixture.configureByText("${files++}caret.ex", text)
                    myFixture.type(' ')
                }
                compare(text, expected, textWithCaret())
            }
        }
    }

    fun testOtherItemsAreAccepted() {
        check(
            listOf(
                Row(
                    "defmodule M do\n  <caret>\n  def f, do: 1\nend\n",
                    "@doc",
                    "defmodule M do\n  @doc \"\"\"\n  \n  \"\"\"\n  ▮\n  def f, do: 1\nend\n",
                )
            ),
            list = true,
            listOpen = true
        )
    }

    /** [text] with its caret, typed there [typed], then Enter, leaving [expected], `▮` the caret. */
    private class Row(val text: String, val typed: String, val expected: String, val fileName: String = "caret.ex")

    private fun inModule(typed: String, closing: String? = "end"): Row = Row(
        "defmodule M do\n  <caret>\nend\n",
        typed,
        "defmodule M do\n  $typed\n    ▮\n" + closing?.let { "  $it\n" }.orEmpty() + "end\n",
    )

    private fun inBody(typed: String, closing: String? = "end"): Row = Row(
        "defmodule M do\n  def f(user) do\n    <caret>\n  end\nend\n",
        typed,
        "defmodule M do\n  def f(user) do\n    $typed\n      ▮\n" + closing?.let { "    $it\n" }.orEmpty() + "  end\nend\n",
    )

    private fun bareNameRows(): List<Row> = listOf(
        inModule("def foo do"),
        inBody("case user do"),
        inBody("if user do"),
        inBody("with {:ok, a} <- user do"),
        inBody("cond do"),
        inBody("x = case user do"),
        Row("x = 1\n<caret>", "case user do", "x = 1\ncase user do\n  ▮\nend"),
    )

    /** Each of [rows], typed with the completion list allowed to open ([list]) or not, asserting it did ([listOpen]). */
    private fun check(rows: List<Row>, list: Boolean, listOpen: Boolean = false) = assertNoProblems {
        for (row in rows) {
            val name = "${files++}${row.fileName}"
            runInEdtAndWait { myFixture.configureByText(name, row.text) }
            if (list) {
                tester.runWithAutoPopupEnabled {
                    tester.typeWithPauses(row.typed)
                    tester.joinCompletion()
                    if (listOpen && runInEdtAndGet { LookupManager.getActiveLookup(myFixture.editor) } == null) {
                        add("${row.typed}: no completion list opened")
                    }
                    runInEdtAndWait { myFixture.type('\n') }
                    tester.joinAutopopup()
                }
            } else {
                runInEdtAndWait {
                    myFixture.typeCommitted(row.typed)
                    myFixture.type('\n')
                }
            }
            compare(row.typed, row.expected, textWithCaret())
            runInEdtAndWait {
                LookupManager.getInstance(project).hideActiveLookup()
                TemplateManagerImpl.getTemplateState(myFixture.editor)?.gotoEnd(true)
            }
        }
    }

    private fun textWithCaret(): String = runInEdtAndGet { myFixture.textWithCarets() }
}
