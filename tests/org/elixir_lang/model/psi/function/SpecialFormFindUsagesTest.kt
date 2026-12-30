package org.elixir_lang.model.psi.function

import com.intellij.find.usages.api.UsageOptions
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import org.elixir_lang.code_insight.searchTargetsAtCaret
import org.elixir_lang.code_insight.usageViewUsagesAtCaret
import org.elixir_lang.declaration.eachExpanderSetting
import org.elixir_lang.expander.ExpanderSourceRows.read
import org.elixir_lang.expander.LegSdkFixtureTestCase
import org.elixir_lang.expander.attachSdkSources
import org.elixir_lang.expander.legBeam
import org.elixir_lang.model.psi.MarkedSource
import org.elixir_lang.model.psi.config.caret

/**
 * Find Usages of a special form, or of a function Ecto's query macros take, lists its uses at every arity a call of it
 * may have, not only at the arity its documented head writes.
 */
class SpecialFormFindUsagesTest : LegSdkFixtureTestCase() {
    fun testImport() = assertUsesListed(IMPORTS)

    fun testAlias() = assertUsesListed(ALIASES)

    fun testRequire() = assertUsesListed(REQUIRES)

    fun testQuote() = assertUsesListed(QUOTES)

    fun testFor() = assertUsesListed(FORS)

    fun testWith() = assertUsesListed(WITHS)

    fun testSuper() = assertUsesListed(SUPERS)

    fun testEctosFragment() {
        addEcto()

        assertUsesListed(FRAGMENTS)
    }

    fun testEctosOver() {
        addEcto()

        assertUsesListed(OVERS)
    }

    fun testFormsWhoseHeadsWriteEveryArity() = assertUsesListed(
        """
        defmodule Uses do
          «1:use» GenServer
          «1:use» Agent, restart: :transient

          def a(x), do: «2:case»(x, do: (_ -> 1))

          def b(x) do
            «2:case» x do
              y -> y
            end
          end

          def c(x), do: «3:if»(x, do: 1)

          def d(x) do
            «3:if» x do
              1
            end
          end

          def e do
            «4:receive» do
              x -> x
            end
          end

          def f do
            «4:receive» do
              x -> x
            after
              0 -> 1
            end
          end

          def g(x) do
            «5:try» do
              x
            after
              x
            end
          end

          def h(x) do
            «5:try» do
              x
            rescue
              _ -> x
            end
          end
        end
        """.trimIndent() + "\n",
        "1", "2", "3", "4", "5",
    )

    fun testAModulesOwnFunctionsOfTheSameNames() = assertUsesListed(
        """
        defmodule Plain do
          def «1=for»(a, b, c), do: {a, b, c}
          def «2=with»(a, b), do: {a, b}
          def «3=over»(a, b), do: {a, b}
          def «4=fragment»(a, b, c), do: {a, b, c}

          def own_for, do: __MODULE__.«1:for»(1, 2, 3)
          def own_with, do: __MODULE__.«2:with»(1, 2)
          def own_over, do: «3:over»(1, 2)
        end

        defmodule Uses do
          import Plain, only: [«4:fragment»: 3]

          def for_uses, do: Plain.«1:for»(1, 2, 3)
          def with_uses, do: Plain.«2:with»(1, 2)
          def over_uses, do: Plain.«3:over»(1, 2)
          def fragment_uses, do: «4:fragment»(1, 2, 3)
          def for_form(l, m), do: for(x <- l, y <- m, do: {x, y})
          def with_form(l), do: with(x <- l, do: x)
        end
        """.trimIndent() + "\n",
        "1", "2", "3", "4",
    )

    fun testFromTheDefinitionsInTheSdksSource() {
        attachSdkSources(module)
        val specialForms = specialFormsSource()

        assertListedFromDefinitions(
            Definition(specialForms, "defmacro <caret>import(module, opts)", "Usages of 'import/1'", IMPORTS),
            Definition(specialForms, "defmacro <caret>alias(module, opts)", "Usages of 'alias/1'", ALIASES),
            Definition(specialForms, "defmacro <caret>require(module, opts)", "Usages of 'require/1'", REQUIRES),
            Definition(specialForms, "defmacro <caret>quote(opts, block)", "Usages of 'quote/1'", QUOTES),
            Definition(specialForms, "defmacro <caret>for(args)", "Usages of 'for/1'", FORS),
            Definition(specialForms, "defmacro <caret>with(args)", "Usages of 'with/1'", WITHS),
            Definition(specialForms, "defmacro <caret>super(args)", "Usages of 'super/1'", SUPERS),
        )
    }

    fun testFromTheDecompiledDefinitions() {
        val specialForms = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(legBeam("Elixir.Kernel.SpecialForms")!!)!!

        assertListedFromDefinitions(
            Definition(specialForms, "defmacro <caret>import(", "Usages of 'import/1'", IMPORTS),
            Definition(specialForms, "defmacro <caret>alias(", "Usages of 'alias/1'", ALIASES),
            Definition(specialForms, "defmacro <caret>require(", "Usages of 'require/1'", REQUIRES),
            Definition(specialForms, "defmacro <caret>quote(", "Usages of 'quote/1'", QUOTES),
            Definition(specialForms, "defmacro <caret>for(", "Usages of 'for/1'", FORS),
            Definition(specialForms, "defmacro <caret>with(", "Usages of 'with/1'", WITHS),
            Definition(specialForms, "defmacro <caret>super(", "Usages of 'super/1'", SUPERS),
        )
    }

    fun testFromEctosDefinitions() {
        addEcto()
        val ecto = myFixture.findFileInTempDir(ECTO_EX)
        val definitions = arrayOf(
            Definition(ecto, "def <caret>over(window_function, window_name)", "Usages of 'over/1'", OVERS),
            Definition(ecto, "def <caret>fragment(fragments)", "Usages of 'fragment/1'", FRAGMENTS),
        )

        assertListedFromDefinitions(*definitions)
        attachSdkSources(module)
        assertListedFromDefinitions(*definitions)
    }

    /** A definition in [file], at the caret in [marked], the [title] its usages are under, and [uses], a module with each marked. */
    private class Definition(val file: VirtualFile, val marked: String, val title: String, val uses: String)

    /** Find Usages from each of [definitions] is of its title and lists its uses, whatever "Run the expander" is. */
    private fun assertListedFromDefinitions(vararg definitions: Definition) {
        val differences = mutableListOf<String>()

        for (definition in definitions) {
            val source = MarkedSource(definition.uses)
            caller(source.text, USES_EX)
            val expected = listOf(definition.title) + source.lines("")

            eachExpanderSetting(testRootDisposable) { setting ->
                myFixture.caret(definition.file, definition.marked)
                val actual = listOf(title()) + usages()

                if (actual != expected) differences += "$setting ${definition.marked}: expected $expected but was $actual"
            }
        }

        assertEquals("", differences.joinToString("\n"))
    }

    /**
     * From each name marked in [text], the usage view lists the names of its group, each of [groups], with and without the
     * SDK's sources, whatever "Run the expander" is.
     */
    private fun assertUsesListed(text: String, vararg groups: String = arrayOf("")) {
        val source = MarkedSource(text)
        val differences = mutableListOf<String>()
        caller(source.text, USES_EX)

        for (sources in listOf("without sources", "with sources")) {
            if (sources == "with sources") attachSdkSources(module)

            eachExpanderSetting(testRootDisposable) { setting ->
                for (group in groups) {
                    val expected = source.lines(group)

                    for (mark in source.marks(group)) {
                        myFixture.configureFromExistingVirtualFile(myFixture.findFileInTempDir(USES_EX))
                        myFixture.editor.caretModel.moveToOffset(mark.offset + 1)
                        val actual = usages()

                        if (actual != expected) {
                            differences += "$sources, $setting, ${source.line(mark)}: expected $expected but was $actual"
                        }
                    }
                }
            }
        }

        assertEquals("", differences.joinToString("\n"))
    }

    /** The line and name of each use the Find Usages tool window lists from the caret, in the caller's module; none where the caret has no single target. */
    private fun usages(): List<String> {
        val found = myFixture.usageViewUsagesAtCaret(project, GlobalSearchScope.projectScope(project)) { it.singleOrNull() }

        return read { found.map { (file, range) -> line(file, range.startOffset) to range.substring(file.text) } }
            .sortedBy { it.first }
            .map { (line, name) -> "$line $name" }
    }

    /** What the Find Usages tool window names the search from the caret. */
    @Suppress("UnstableApiUsage")
    private fun title(): String {
        val target = myFixture.searchTargetsAtCaret(project).singleOrNull() ?: return "none"

        return read { target.usageHandler.getSearchString(UsageOptions.createOptions(GlobalSearchScope.projectScope(project))) }
    }

    private fun line(file: PsiFile, offset: Int): Int = file.text.take(offset).count { it == '\n' } + 1

    private fun MarkedSource.line(mark: MarkedSource.Mark): String = "${text.take(mark.offset).count { it == '\n' } + 1} ${mark.name}"

    private fun MarkedSource.lines(group: String): List<String> = marks(group).filterNot { it.isDeclaration }.map { line(it) }

    private fun specialFormsSource(): VirtualFile =
        read {
            ModuleRootManager.getInstance(module).orderEntries().withoutModuleSourceEntries()
                .sourceRoots.firstNotNullOf { it.findFileByRelativePath("kernel/special_forms.ex") }
        }

    /** The heads Ecto documents for what its query macros take, and the macros. */
    private fun addEcto() {
        caller(
            """
            defmodule Ecto.Query do
              defmacro from(expr, kw \\ []) do
                _ = {expr, kw}
                nil
              end
            end

            defmodule Ecto.Query.API do
              def fragment(fragments), do: doc!([fragments])
              defp doc!(_), do: raise("a query's")
            end

            defmodule Ecto.Query.WindowAPI do
              def over(window_function, window_name), do: doc!([window_function, window_name])
              defp doc!(_), do: raise("a query's")
            end
            """,
            ECTO_EX,
        )
    }

    private companion object {
        const val USES_EX = "lib/uses.ex"
        const val ECTO_EX = "lib/ecto.ex"
        const val IMPORTS = "defmodule Uses do\n  «import» Enum\n  «import» List, only: [first: 1]\nend\n"
        const val ALIASES = "defmodule Uses do\n  «alias» Other.In\n  «alias» Other.In, as: Out\nend\n"
        const val REQUIRES = "defmodule Uses do\n  «require» Logger\n  «require» Integer, as: I\nend\n"
        val QUOTES =
            """
            defmodule Uses do
              defmacro a, do: «quote»(do: 1)
              defmacro b, do: «quote»(unquote: false, do: 2)

              defmacro c do
                «quote» do
                  3
                end
              end

              defmacro d do
                «quote» bind_quoted: [a: 1] do
                  a
                end
              end
            end
            """.trimIndent() + "\n"
        const val FORS = "defmodule Uses do\n  def a(l), do: «for»(x <- l, do: x)\n\n  def b(l, m) do\n" +
            "    «for» x <- l, y <- m do\n      {x, y}\n    end\n  end\nend\n"
        const val WITHS = "defmodule Uses do\n  def a(l), do: «with»(x <- l, do: x)\n\n  def b(l, m) do\n" +
            "    «with» x <- l, y <- m do\n      {x, y}\n    end\n  end\nend\n"
        val SUPERS =
            """
            defmodule Uses do
              def one(l), do: l
              def two(l, m), do: {l, m}
              defoverridable one: 1, two: 2

              def one(l), do: «super»(l)
              def two(l, m), do: «super»(l, m)
            end
            """.trimIndent() + "\n"
        const val FRAGMENTS = "defmodule Uses do\n  import Ecto.Query\n\n" +
            "  def a, do: from(p in Post, where: «fragment»(\"now()\"))\n" +
            "  def b, do: from(p in Post, where: «fragment»(\"lower(?)\", p.a))\n" +
            "  def c, do: from(p in Post, where: «fragment»(\"? + ?\", p.a, p.b))\nend\n"
        const val OVERS = "defmodule Uses do\n  import Ecto.Query\n\n" +
            "  def a, do: from(p in Post, select: «over»(p.a))\n" +
            "  def b, do: from(p in Post, select: «over»(p.a, :w))\nend\n"
    }
}
