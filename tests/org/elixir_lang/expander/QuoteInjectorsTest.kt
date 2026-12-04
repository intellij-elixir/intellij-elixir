package org.elixir_lang.expander

import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.beam.BeamLibraryFixture
import org.elixir_lang.junit.writtenFolder
import java.io.File

/** The files whose expansion may put a module's quote into a module: those that inject it, and theirs through a quote. */
class QuoteInjectorsTest : PlatformTestCase() {
    fun testAUseInjectsItsQuote() {
        myFixture.addFileToProject("u.ex", USING_QUOTE)
        myFixture.addFileToProject("a.ex", module("A", "use U"))
        myFixture.addFileToProject("other.ex", module("Other", "use V"))

        assertFiles("U", "a.ex")
    }

    fun testEachInjectingCallInjectsItsQuote() {
        myFixture.addFileToProject("u.ex", USING_QUOTE)
        myFixture.addFileToProject("a.ex", module("A", "require U"))
        myFixture.addFileToProject("b.ex", module("B", "import U"))
        myFixture.addFileToProject("c.ex", module("C", "@before_compile U"))
        myFixture.addFileToProject("d.ex", module("D", "Kernel.use U"))

        assertFiles("U", "a.ex", "b.ex", "c.ex", "d.ex")
    }

    /** A quote that injects the module is injected in turn by the files that inject its own module. */
    fun testAQuoteInjectingTheModuleReachesItsInjectorsAtDepthOne() {
        myFixture.addFileToProject("u.ex", USING_QUOTE)
        myFixture.addFileToProject("w1.ex", using("W1", "use U"))
        myFixture.addFileToProject("a.ex", module("A", "use W1"))

        assertFiles("U", "a.ex", "w1.ex")
    }

    fun testInjectorsAreReachedAtDepthTwo() {
        myFixture.addFileToProject("u.ex", USING_QUOTE)
        myFixture.addFileToProject("w1.ex", using("W1", "use U"))
        myFixture.addFileToProject("w2.ex", using("W2", "use W1"))
        myFixture.addFileToProject("a.ex", module("A", "use W2"))

        assertFiles("U", "a.ex", "w1.ex", "w2.ex")
    }

    fun testInjectorsPastDepthTwoAreNotReached() {
        myFixture.addFileToProject("u.ex", USING_QUOTE)
        myFixture.addFileToProject("w1.ex", using("W1", "use U"))
        myFixture.addFileToProject("w2.ex", using("W2", "use W1"))
        myFixture.addFileToProject("w3.ex", using("W3", "use W2"))
        myFixture.addFileToProject("a.ex", module("A", "use W3"))

        assertFiles("U", "w1.ex", "w2.ex", "w3.ex")
    }

    fun testAQuoteInjectingItsOwnModuleEnds() {
        myFixture.addFileToProject("u.ex", using("U", "use U"))
        myFixture.addFileToProject("a.ex", module("A", "use U"))

        assertFiles("U", "a.ex", "u.ex")
    }

    /** `C12`'s quote is used by `B12`'s, which is used by `A12`'s and `Y12`; `X12` uses `A12`. */
    fun testAQuoteUsedThroughTwoQuotesReachesTheirInjectors() {
        myFixture.addFileToProject(
            "c12.ex",
            using("C12", "def run_local, do: x(1)") + "\n" + using("B12", "use C12") + "\n" + using("A12", "use B12"),
        )
        myFixture.addFileToProject("x12.ex", module("X12", "use A12") + "\n" + module("Y12", "use B12"))

        assertFiles("C12", "c12.ex", "x12.ex")
    }

    /** `@before_compile R24`, written in `U24`'s quote, is injected by `A24`'s `use U24`. */
    fun testABeforeCompileWrittenInAQuoteIsInjectedByTheQuotesInjectors() {
        myFixture.addFileToProject("r24.ex", beforeCompile("R24"))
        myFixture.addFileToProject("u24.ex", using("U24", "@before_compile R24"))
        myFixture.addFileToProject("a24.ex", module("A24", "use U24"))

        assertFiles("R24", "a24.ex", "u24.ex")
    }

    /** `@before_compile unquote(__MODULE__)` names nothing, and `A14`'s `use M14` reaches `__before_compile__`'s quote. */
    fun testABeforeCompileOfTheQuotesOwnModuleIsReachedThroughItsUse() {
        myFixture.addFileToProject("m14.ex", BEFORE_COMPILE_OF_ITS_OWN_MODULE)
        myFixture.addFileToProject("a14.ex", module("A14", "use M14"))

        assertFiles("M14", "a14.ex")
    }

    fun testWithoutAUseTheBeforeCompileQuoteHasNoFile() {
        myFixture.addFileToProject("m14.ex", BEFORE_COMPILE_OF_ITS_OWN_MODULE)

        assertFiles("M14")
    }

    fun testAModuleNoneInjectsHasNoFile() {
        myFixture.addFileToProject("u3.ex", using("U3", "def run, do: x(1)"))
        myFixture.addFileToProject("other3.ex", module("Other3", "def x(a), do: a"))

        assertFiles("U3")
    }

    /** The alias `U` is not read, so `use U` names `U`, not `Lib16.U`. */
    fun testAUseThroughAnAliasHasNoFile() {
        myFixture.addFileToProject("u16.ex", using("Lib16.U", "def run_local, do: x(1)"))
        myFixture.addFileToProject("a16.ex", "defmodule A16 do\n  alias Lib16.U\n  use U\nend\n")

        assertFiles("Lib16.U")
    }

    fun testAUseOfAnUnquotedModuleHasNoFile() {
        myFixture.addFileToProject(
            "u18.ex",
            using("U18", "def run_local, do: x(1)") +
                "\n" +
                "defmodule W18 do\n" +
                "  defmacro __using__(_) do\n" +
                "    m = U18\n" +
                "\n" +
                "    quote do\n" +
                "      use unquote(m)\n" +
                "    end\n" +
                "  end\n" +
                "end\n",
        )
        myFixture.addFileToProject("a18.ex", module("A18", "use W18"))

        assertFiles("U18")
    }

    /** `H19.code/0` returns the quote, so no call names `H19`. */
    fun testAQuoteReturnedByAFunctionHasNoFile() {
        myFixture.addFileToProject(
            "h19.ex",
            "defmodule H19 do\n  def code do\n    quote do\n      def run_local, do: x(1)\n    end\n  end\nend\n",
        )
        myFixture.addFileToProject("u19.ex", module("U19", "defmacro __using__(_), do: H19.code()"))
        myFixture.addFileToProject("a19.ex", module("A19", "use U19"))

        assertFiles("H19")
    }

    /** A dependency's quote is injected from the project, outside the dependency's own resolve scope. */
    fun testALibrarysQuoteIsInjectedFromTheProject() {
        val dependency = FileUtil.createTempDirectory("dependency", null)
        File(dependency, "u.ex").writeText(using("Lib.U", "def run_local, do: x(1)"))
        val root = writtenFolder(dependency)
        BeamLibraryFixture.addLibrary(
            project,
            myFixture.module,
            "dependency",
            classesRoots = emptyList(),
            sourcesRoots = listOf(root),
        )

        try {
            myFixture.addFileToProject("a.ex", module("A", "use Lib.U"))

            assertFiles("Lib.U", "a.ex")
        } finally {
            BeamLibraryFixture.removeLibrary(project, myFixture.module, "dependency")
            FileUtil.delete(dependency)
        }
    }

    private fun assertFiles(module: String, vararg expected: String) {
        assertEquals(expected.toList(), quoteInjectorFileNames(project, module))
    }

    private companion object {
        val USING_QUOTE = using("U", "def run, do: x(1)")
        const val BEFORE_COMPILE_OF_ITS_OWN_MODULE =
            "defmodule M14 do\n" +
                "  defmacro __using__(_) do\n" +
                "    quote do\n" +
                "      @before_compile unquote(__MODULE__)\n" +
                "    end\n" +
                "  end\n" +
                "\n" +
                "  defmacro __before_compile__(_env) do\n" +
                "    quote do\n" +
                "      def run_local, do: x(1)\n" +
                "    end\n" +
                "  end\n" +
                "end\n"

        fun module(name: String, body: String): String = "defmodule $name do\n  $body\nend\n"

        fun beforeCompile(module: String): String =
            "defmodule $module do\n" +
                "  defmacro __before_compile__(_env) do\n" +
                "    quote do\n" +
                "      def run_local, do: x(1)\n" +
                "    end\n" +
                "  end\n" +
                "end\n"
    }
}

/** [module], whose `__using__` quotes [quoted]. */
internal fun using(module: String, quoted: String): String =
    "defmodule $module do\n  defmacro __using__(_) do\n    quote do\n      $quoted\n    end\n  end\nend\n"

/** The names of the files [QuoteInjectors.files] gives for [module], sorted. */
internal fun quoteInjectorFileNames(project: Project, module: String): List<String> =
    ReadAction.computeBlocking<List<String>, Throwable> {
        QuoteInjectors.files(project, module).map { it.name }.sorted()
    }
