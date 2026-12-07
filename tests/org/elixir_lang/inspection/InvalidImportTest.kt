package org.elixir_lang.inspection

import com.intellij.openapi.projectRoots.Sdk
import org.elixir_lang.declaration.disableExpander
import org.elixir_lang.declaration.enableExpander
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.legLevel
import org.elixir_lang.language_level.ElixirLanguageFeature.IMPORT_OPTION_MISTAKES_WARN

/** With Run the expander on, each `import ... only:` key that names nothing the module lets it import is reported as Elixir does. */
class InvalidImportTest : LegSdkFixtureTestCase() {
    override fun setUpSdk(sdk: Sdk) {
        enableExpander(myFixture.testRootDisposable)
        myFixture.enableInspections(InvalidImport::class.java)
        myFixture.addFileToProject("lib/m.ex", "defmodule M do\n  def f(a), do: a\n  defp gp(a), do: a\n  def run, do: gp(1)\nend\n")
    }

    /** Before 1.15 Elixir raises at the first key, so the rest go unchecked. */
    fun testEachKeyThatNamesNothingImportableIsReported() =
        assertEquals(
            listOf("gp: 1: ${message("M.gp/1")}") + listOfNotNull("nope: 2: ${message("M.nope/2")}".takeIf { warnsEachKey }),
            reports(inCaller("import M, only: [gp: 1, f: 1, nope: 2]")),
        )

    /** Before 1.15 Elixir raises that the key is written twice instead. */
    fun testAKeyWrittenTwiceIsReportedOnceAtItsFirstPair() {
        val source = inCaller("import M, only: [nope: 1, f: 1, nope: 1]")

        assertEquals(
            listOfNotNull("${source.indexOf("nope")} nope: 1: ${message("M.nope/1")}".takeIf { warnsEachKey }),
            reports(source, offsets = true),
        )
    }

    /** A key written as a tuple has no keyword pair, so it is reported at the `import`, the line Elixir reports. */
    fun testAKeyWrittenAsATupleIsReportedAtTheImport() {
        val import = "import M, only: [{:nope, 1}]"

        assertEquals(listOf("$import: ${message("M.nope/1")}"), reports(inCaller(import)))
    }

    /** Before 1.15 Elixir raises at the first key, the tuple, so `gp/1` goes unchecked. */
    fun testATupleKeyBesideAPairIsReportedAtTheImportAndThePairAtItself() {
        val import = "import M, only: [{:nope, 1}, gp: 1]"

        assertEquals(
            listOf("$import: ${message("M.nope/1")}") + listOfNotNull("gp: 1: ${message("M.gp/1")}".takeIf { warnsEachKey }),
            reports(inCaller(import)),
        )
    }

    fun testTheModuleIsTheOneTheAliasNames() {
        myFixture.addFileToProject("lib/foo/bar.ex", "defmodule Foo.Bar do\n  def y(a), do: a\nend\n")

        assertEquals(
            listOf("x: 1: ${message("Foo.Bar.x/1")}"),
            reports(inCaller("alias Foo.Bar\n  import Bar, only: [x: 1]")),
        )
    }

    fun testAnErlangModuleIsWrittenAsAnAtom() =
        assertEquals(listOf("nope: 1: ${message(":lists.nope/1")}"), reports(inCaller("import :lists, only: [nope: 1]")))

    fun testAnImportOfWhatTheModuleExportsIsNotReported() =
        assertEquals(emptyList<String>(), reports(inCaller("import M, only: [f: 1]")))

    fun testExceptKeysAreNotReported() =
        assertEquals(emptyList<String>(), reports(inCaller("import M, except: [nope: 1]")))

    /** The `if` arm may not run, so Elixir may never import there. */
    fun testAnImportInAMacroArmThatMayNotRunIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports(
                "defmodule Mac do\n  defmacro maybe do\n    if System.get_env(\"IMPORT\") do\n" +
                    "      quote do: import(M, only: [nope: 1])\n    else\n      :ok\n    end\n  end\nend\n\n" +
                    inCaller("require Mac\n  Mac.maybe()")
            ),
        )

    /** Elixir doesn't compile `Inner`, since the `fn` is never called. */
    fun testAnImportInAModuleAnUncalledFnDefinesIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports("defmodule Outer do\n  _ = fn ->\n    defmodule Inner do\n      import M, only: [nope: 1]\n    end\n  end\nend"),
        )

    /** Elixir doesn't compile a documentation sample with the module. */
    fun testAnImportInADocumentationSampleIsNotReported() =
        assertEquals(
            emptyList<String>(),
            reports(inCaller("@doc \"\"\"\n      defmodule Sample do\n        import M, only: [nope: 1]\n      end\n  \"\"\"\n  def g, do: 1")),
        )

    fun testWithRunTheExpanderOffNothingIsReported() {
        disableExpander(myFixture.testRootDisposable)

        assertEquals(emptyList<String>(), reports(inCaller("import M, only: [nope: 1]")))
    }

    /** Each problem the inspection reports in [source], as `text: description`, with its offset first where [offsets]. */
    private fun reports(source: String, offsets: Boolean = false): List<String> {
        myFixture.configureFromExistingVirtualFile(caller(source).virtualFile)

        return myFixture.doHighlighting()
            .filter { it.inspectionToolId == "InvalidImport" }
            .sortedBy { it.startOffset }
            .map { "${if (offsets) "${it.startOffset} " else ""}${it.text}: ${it.description}" }
    }

    /** Whether the leg warns of each bad key, where before 1.15 Elixir raises at the first. */
    private val warnsEachKey: Boolean get() = IMPORT_OPTION_MISTAKES_WARN.isSufficient(legLevel())

    private fun message(function: String) = "cannot import $function because it is undefined or private"

    private fun inCaller(body: String) = "defmodule Caller do\n  $body\nend"
}
