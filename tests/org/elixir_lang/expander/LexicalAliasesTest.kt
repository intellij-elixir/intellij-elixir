package org.elixir_lang.expander

import com.intellij.psi.util.PsiTreeUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.language_level.atLanguageLevel
import org.elixir_lang.mix.Project
import org.elixir_lang.mix.ProjectKeywords
import org.elixir_lang.mix.ProjectKeywords.UsesMixProject
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.psi.ElixirAlias
import org.elixir_lang.psi.QualifiedAlias

class LexicalAliasesTest : PlatformTestCase() {
    /** phx_new runs this before its `defmodule`: a scope-opening form adds no alias around it. */
    fun testATopLevelForBeforeTheModuleKeepsTheProject() {
        assertProject(
            """
            for path <- :code.get_path(), Regex.match?(~r/phx_new-[\w\.\-]+\/ebin$/, List.to_string(path)) do
              Code.delete_path(path)
            end

            ${module("use Mix.Project")}
            """
        )
    }

    /** inflex starts Hex before its `defmodule`: `and` is `Kernel`'s, and the remote calls are function calls. */
    fun testATopLevelAndBeforeTheModuleKeepsTheProject() {
        assertProject("Code.ensure_loaded?(Hex) and Hex.start()\n\n${module("use Mix.Project")}")
    }

    /** `use` expands a group into a `use` of each member, so `use Mix.{Project}` is `use Mix.Project`. */
    fun testAGroupedUseOfMixProjectNamesTheProject() {
        assertProject(module("use Mix.{Project}"))
    }

    /** A member of `Elixir.Mix.{Project}` is rooted as its base is, so no form before it changes what it names. */
    fun testAGroupedUseRootedAtElixirAfterAUseNamesTheProject() {
        assertProject(module("use Foo\nuse Elixir.Mix.{Project}"))
    }

    /** Elixir drops the parentheses round a module, a group or a member of one. */
    fun testAUseInParenthesesOfMixProjectNamesTheProject() {
        for (use in listOf("use (Mix.Project)", "use (Mix).Project", "use Mix.{(Project)}", "use Mix.{((Project))}", "(use Mix.Project)")) {
            assertProject(module(use))
        }
    }

    fun testAMemberOfAMultiAliasInParenthesesNamesItsModule() {
        for (member in listOf("Abc", "(Abc)", "((Abc))")) {
            val file = myFixture.configureByText("m.ex", "alias Foo.{$member, B}\n")
            val name = PsiTreeUtil.getParentOfType(file.findElementAt(file.text.indexOf("Abc")), ElixirAlias::class.java)!!

            assertEquals(member, "Elixir.Foo.Abc", LexicalAliases.moduleNamedBy(name))
        }
    }

    fun testAModuleAttributeBeforeTheUseKeepsTheProject() {
        assertProject(module("@moduledoc false\nuse Mix.Project"))
    }

    /** `Kernel.defmodule` is the `defmodule` macro, so it aliases its first segment as `defmodule` does. */
    fun testAQualifiedNestedDefmoduleMakesMixProjectAnotherModule() {
        assertModule(UsesMixProject.NO, module("Kernel.defmodule Mix.Project do\nend\n\nuse Mix.Project"))
    }

    /** `defimpl`'s module name is computed, so it aliases nothing. */
    fun testAnImplementationBeforeTheUseKeepsTheProject() {
        assertProject(module("defimpl String.Chars, for: Integer do\n  def to_string(_), do: \"\"\nend\n\nuse Mix.Project"))
    }

    /** A `use` may define any alias, so what a later `use` names isn't known. */
    fun testAUseBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("use Foo\nuse Mix.Project"))
    }

    /** No alias applies to an `Elixir.`-rooted name, so what it names is known after a `use`. */
    fun testARootedUseAfterAUseKeepsTheProject() {
        assertProject(module("use Foo\nuse Elixir.Mix.Project"))
    }

    /** No alias applies to an atom, so what it names is known after a `use`. */
    fun testAnAtomUseAfterAUseKeepsTheProject() {
        assertProject(module("use Foo\nuse :\"Elixir.Mix.Project\""))
    }

    /** A module that uses `Mix.Project` is the project whatever else it uses, so a `use` whose name isn't known doesn't hide a later one. */
    fun testARootedUseAfterAUseWhoseNameIsNotKnownNamesTheProject() {
        assertProject(module("use Foo\nuse Bar\nuse Elixir.Mix.Project"))
    }

    fun testARootedUseAfterAUseWhoseModuleCannotBeReadNamesTheProject() {
        assertProject(module("use unquote(m)\nuse Elixir.Mix.Project"))
    }

    fun testAUseAfterAUseUnderABranchNamesTheProject() {
        assertProject(module("if Mix.env() == :prod, do: use(Mix.Project)\nuse Mix.Project"))
    }

    /** A rooted `alias` after a `use` binds its name whatever the `use` did, so a `use` through it is known. */
    fun testAUseThroughARootedAliasAfterAUseNamesTheProject() {
        assertProject(module("use Defaults\nalias Elixir.Mix.Project, as: Project\nuse Project"))
    }

    /** An `alias` through a name a certain `alias` bound is itself certain. */
    fun testAUseThroughAnAliasOfACertainAliasAfterAUseNamesTheProject() {
        assertProject(module("use Defaults\nalias Elixir.Mix, as: M\nalias M.Project\nuse Project"))
    }

    /** An `alias` after a `use` binds its name whatever the `use` did, to the module it had before the `use` too. */
    fun testAUseThroughARootedAliasRepeatedAfterAUseNamesTheProject() {
        assertProject(
            module("alias Elixir.Mix.Project, as: Project\nuse Defaults\nalias Elixir.Mix.Project, as: Project\nuse Project"),
        )
    }

    /** `alias Elixir.Mix` unbinds `Mix` whatever the `use` before it bound, so `Mix.Project` after it is `Mix.Project`. */
    fun testAUseAfterARootedAliasUnbindingItsHeadAfterAUseNamesTheProject() {
        assertProject(module("use Defaults\nalias Elixir.Mix\nuse Mix.Project"))
    }

    /** Before Elixir 1.16 a name expands through each alias in turn, so `M`'s `Elixir.Mix` may be another alias's. */
    fun testAUseThroughAnAliasOfASingleSegmentModuleAfterAUseBefore116MakesItUnknown() {
        atLanguageLevel(project, "1.15.0") {
            assertModule(UsesMixProject.UNKNOWN, module("use Defaults\nalias Elixir.Mix, as: M\nalias M.Project\nuse Project"))
        }
    }

    /** An `alias` of a name the `use` may have aliased is no more certain than that name. */
    fun testAUseThroughAnUnrootedAliasAfterAUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("use Defaults\nalias Mix.Project, as: Project\nuse Project"))
    }

    /** A `use` after the rooted `alias` may alias its name again. */
    fun testAUseBetweenARootedAliasAndTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("use Defaults\nalias Elixir.Mix.Project, as: Project\nuse Other\nuse Project"))
    }

    /** `defmodule __MODULE__.Helper` defines `MyApp.MixProject.Helper` and aliases nothing. */
    fun testANestedDefmoduleThroughModuleBeforeTheUseKeepsTheProject() {
        assertProject(module("defmodule __MODULE__.Helper do\nend\n\nuse Mix.Project"))
    }

    /** A list's elements are expanded where it is written, so the `alias` in it aliases `Mix`. */
    fun testAListOfAnAliasOfMixMakesMixProjectAnotherModule() {
        assertModule(UsesMixProject.NO, module("[alias(Foo.Mix)]\nuse Mix.Project"))
    }

    /** A `def`'s head is a call of the function it defines, which reaches no macro that stores an alias. */
    fun testADefAfterAnImportBeforeTheUseKeepsTheProject() {
        assertProject(module("import Foo\ndef helper(a), do: a\nuse Mix.Project"))
    }

    /**
     * A known gap: a macro an `import` may bring, called inside an argument, isn't read, so whether it aliases `Mix`
     * isn't seen.
     */
    fun testAnImportedCallInAnArgumentBeforeTheUseKeepsTheProject() {
        assertProject(module("import Foo\nEnum.at([aliasing(Foo.Mix)], 0)\nuse Mix.Project"))
    }

    /** A function's body runs when it is called, so an `alias` in it aliases nothing around it. */
    fun testAFunctionWhoseBodyAliasesMixKeepsTheProject() {
        assertProject(module("fn -> alias Foo.Mix end\nuse Mix.Project"))
    }

    /** A list's values are expanded where it is written, a `do:` key's too, so `alias(Foo.Mix)` aliases `Mix`. */
    fun testAListWhoseDoKeyAliasesMixMakesMixProjectAnotherModule() {
        assertModule(UsesMixProject.NO, module("[do: alias(Foo.Mix)]\nuse Mix.Project"))
    }

    /** A capture is a function, so an `alias` in its body aliases nothing around it. */
    fun testACaptureWhoseBodyAliasesMixKeepsTheProject() {
        assertProject(module("&{&1, alias(Foo.Mix)}\nuse Mix.Project"))
    }

    /** After an `import`, a local call may be the imported module's macro, which may define any alias. */
    fun testALocalCallAfterAnImportBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("import Foo\nfoo()\nuse Mix.Project"))
    }

    /** No `import` brings a special form, so `quote` is `Kernel.SpecialForms`' after one. */
    fun testASpecialFormAfterAnImportBeforeTheUseKeepsTheProject() {
        assertProject(module("import Foo\nquote do: 1\nuse Mix.Project"))
    }

    /** A macro of `Kernel` and an imported one of the same name make an ambiguous call, so an `import` alone shadows none. */
    fun testAKernelMacroAfterAnImportBeforeTheUseKeepsTheProject() {
        assertProject(module("import Foo\nunless true, do: 1\nuse Mix.Project"))
    }

    /** A function's head isn't expanded, so after an `import` it is no call before a `do:` body that may alias. */
    fun testANameInAKeywordBodyOfAFunctionAfterAnImportIsKnown() {
        val file = myFixture.configureByText(
            "m.ex",
            "defmodule U do\n  import Foo\n  alias A.Repo\n  def g(x), do: Re<caret>po.f(x)\nend\n"
        )
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertEquals("Elixir.A.Repo", LexicalAliases.moduleNamedBy(name))
    }

    /** The same for a guarded head. */
    fun testANameInAKeywordBodyOfAGuardedFunctionAfterAnImportIsKnown() {
        val file = myFixture.configureByText(
            "m.ex",
            "defmodule U do\n  import Foo\n  alias A.Repo\n  def g(x) when is_atom(x), do: Re<caret>po.f(x)\nend\n"
        )
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertEquals("Elixir.A.Repo", LexicalAliases.moduleNamedBy(name))
    }

    /** The same for a head in parentheses. */
    fun testANameInAKeywordBodyOfAParenthesizedFunctionAfterAnImportIsKnown() {
        val file = myFixture.configureByText(
            "m.ex",
            "defmodule U do\n  import Foo\n  alias A.Repo\n  def(g(x), do: Re<caret>po.f(x))\nend\n"
        )
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertEquals("Elixir.A.Repo", LexicalAliases.moduleNamedBy(name))
    }

    /** Once `Kernel` is imported without `if`, `if` may be another module's macro, which may define any alias. */
    fun testAKernelMacroAfterAnImportOfKernelExceptItMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("import Kernel, except: [if: 2]\nif true, do: 1\nuse Mix.Project"))
    }

    /** `alias` is a special form, so `Kernel.alias` is a call of a function `Kernel` doesn't define, and aliases nothing. */
    fun testAQualifiedKernelAliasBeforeTheUseMakesMixProjectAnotherModule() {
        assertModule(UsesMixProject.NO, module("Kernel.alias Mix, as: M\nuse M.Project"))
    }

    /** `Kernel` defines `if/2` only, so after an `import`, `if/3` may be the imported module's macro. */
    fun testAnIfOfAnotherArityAfterAnImportBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("import Foo\nif(true, 1, 2)\nuse Mix.Project"))
    }

    /** A remote call to a required module may be its macro, which may define any alias. */
    fun testARemoteCallToARequiredModuleBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("require Foo\nFoo.bar()\nuse Mix.Project"))
    }

    /** `require Tools.{Macros, Other}` requires each member, so `Tools.Macros.install()` may be a macro too. */
    fun testARemoteCallToAMemberOfAGroupedRequireBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("require Tools.{Macros, Other}\nTools.Macros.install()\nuse Mix.Project"))
    }

    /** `Foo.if` is `Foo`'s call, not `Kernel`'s `if`, so after `require Foo` it may be a macro that defines any alias. */
    fun testARemoteIfOfARequiredModuleBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("require Foo\nFoo.if(true)\nuse Mix.Project"))
    }

    /** `should_warn/3` crashes on a `warn:` other than `true` or `false`, so the alias is never stored. */
    fun testAnAliasWhoseWarnIsNotABooleanMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("alias Mix.Project, warn: :maybe\nuse Project"))
    }

    /** `alias` raises on an option it doesn't take. */
    fun testAnAliasWithAnOptionItDoesNotTakeMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("alias Mix.Project, only: :functions\nuse Project"))
    }

    /** A `defmodule` without a body isn't `defmodule/2`, so it aliases nothing. */
    fun testADefmoduleWithoutABodyBeforeTheUseKeepsTheProject() {
        assertProject(module("defmodule Mix\nuse Mix.Project"))
    }

    /** A `defmodule` without a `do` defines nothing, so it aliases nothing. */
    fun testADefmoduleWithoutADoBeforeTheUseKeepsTheProject() {
        assertProject(module("defmodule Mix, []\nuse Mix.Project"))
    }

    /** `Application` is required by default, and `compile_env/2` stores no alias. */
    fun testACallToADefaultRequireBeforeTheUseKeepsTheProject() {
        assertProject(module("Application.compile_env(:a, :b)\nuse Mix.Project"))
    }

    /** Before 1.16 a `require` without `as:` removes the alias keyed by its module, so `Mix` names `Mix` again. */
    fun testARequireOfAnAliasedNameRemovesItsAliasBefore116() {
        atLanguageLevel(project, "1.15.0") {
            assertProject(module("alias Other.Mix\nrequire Elixir.Mix\nuse Mix.Project"))
        }
    }

    /** From 1.16 a `require` without `as:` stores nothing, so `Mix` still names `Other.Mix`. */
    fun testARequireOfAnAliasedNameKeepsItsAliasFrom116() {
        atLanguageLevel(project, "1.16.0") {
            assertModule(UsesMixProject.NO, module("alias Other.Mix\nrequire Elixir.Mix\nuse Mix.Project"))
        }
    }

    /** Before 1.16 an `import` implies a `require` without `as:`, whatever its `only:`, so it removes the alias too. */
    fun testAnImportOfAnAliasedNameRemovesItsAliasBefore116() {
        atLanguageLevel(project, "1.15.0") {
            assertProject(module("alias Other.Mix\nimport Elixir.Mix, only: [env: 0]\nuse Mix.Project"))
        }
    }

    /** From 1.16 an `import` stores nothing. */
    fun testAnImportOfAnAliasedNameKeepsItsAliasFrom116() {
        atLanguageLevel(project, "1.16.0") {
            assertModule(UsesMixProject.NO, module("alias Other.Mix\nimport Elixir.Mix, only: [env: 0]\nuse Mix.Project"))
        }
    }

    /** `__MODULE__` in an alias is the module around it, so `alias __MODULE__.Helpers` aliases `Helpers` only. */
    fun testAnAliasThroughModuleBeforeTheUseKeepsTheProject() {
        assertProject(module("alias __MODULE__.Helpers\nuse Mix.Project"))
    }

    /** `alias __MODULE__.Mix` aliases `Mix` to `MyApp.MixProject.Mix`, so `use Mix.Project` names another module. */
    fun testAnAliasThroughModuleOfMixMakesMixProjectAnotherModule() {
        assertModule(UsesMixProject.NO, module("alias __MODULE__.Mix\nuse Mix.Project"))
    }

    /** `__MODULE__` in a grouped alias is the module around it, so `alias __MODULE__.{Helpers, Tasks}` aliases those only. */
    fun testAGroupedAliasThroughModuleBeforeTheUseKeepsTheProject() {
        assertProject(module("alias __MODULE__.{Helpers, Tasks}\nuse Mix.Project"))
    }

    /** `alias __MODULE__.{Mix}` aliases `Mix` to `MyApp.MixProject.Mix`, so `use Mix.Project` names another module. */
    fun testAGroupedAliasThroughModuleOfMixMakesMixProjectAnotherModule() {
        assertModule(UsesMixProject.NO, module("alias __MODULE__.{Mix}\nuse Mix.Project"))
    }

    /** `use __MODULE__.Project` names `MyApp.MixProject.Project`, not `Mix.Project`. */
    fun testAUseThroughModuleNamesAnotherModule() {
        assertModule(UsesMixProject.NO, module("use __MODULE__.Project"))
    }

    /** An alias whose module can't be read may alias `Mix`, so what the `use` names isn't known. */
    fun testAnAliasOfAnUnreadableModuleBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("alias unquote(m).Mix\nuse Mix.Project"))
    }

    /** A group with no members expands to no `require`, so Elixir never reads its `warn:`. */
    fun testARequireOfAnEmptyGroupWithAWarnNotABooleanKeepsTheProject() {
        assertProject(module("require Foo.{}, warn: :unexpected\nuse Mix.Project"))
    }

    /** Elixir raises on `as:` in a group even when it has no members. */
    fun testAnAliasOfAnEmptyGroupWithAsMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("alias Foo.{}, as: X\nuse Mix.Project"))
    }

    /** A member's module comes from its group, so a member of a group that can't be read names no module. */
    fun testAUseOfAMemberOfAnUnreadableGroupMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("alias Mix.Project\nuse Foo.{Project, unquote(x)}"))
    }

    /** A `require` in a match's operand is expanded where the match is written, so a call after it may be a macro. */
    fun testARemoteCallToAModuleRequiredInAMatchBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("required = require Foo\nFoo.bar()\nuse Mix.Project"))
    }

    /** An `import` in a match's operand is expanded where the match is written, so a local call after it may be a macro. */
    fun testALocalCallAfterAnImportInAMatchBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("_ = import Foo\nbar()\nuse Mix.Project"))
    }

    /** After a `use`, `K.defmodule` may be any macro, so the aliases in its body aren't known, a rooted one's included. */
    fun testANameInsideACallOfAnUnknownDefmoduleAfterAUseNamesNoModule() {
        val file = myFixture.configureByText("m.ex", "use X\nalias Elixir.Foo.Bar\nK.defmodule Sub do\n  B<caret>ar\nend\n")
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** What a `quote` unquotes runs where the `quote` is, so an `alias` there may change what a name after it names. */
    fun testANameAfterAQuoteThatUnquotesAnAliasNamesNoModule() {
        val file = myFixture.configureByText("m.ex", "_ = quote do\n  unquote(alias MyApp.Repo)\nend\n\nRe<caret>po\n")
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** An `import` a `quote` unquotes runs where the `quote` is, so a local call after it may be a macro it brings. */
    fun testALocalCallAfterAQuoteThatUnquotesAnImportBeforeTheUseMakesItUnknown() {
        assertModule(UsesMixProject.UNKNOWN, module("_ = quote do\n  unquote(import Foo)\nend\nbar()\nuse Mix.Project"))
    }

    /** In a `quote`, `__MODULE__` is the module the code is injected into, so what `__MODULE__.Sub` names isn't known. */
    fun testAnAliasUnderTheModuleInAQuoteIsNotKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      __MODULE__.S<caret>ub\n    end\n  end\nend\n"
        )

        assertEquals("Elixir.Provider.Sub", LexicalAliases.named(name)?.module)
        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** What a `quote` unquotes runs where the `quote` is, so `__MODULE__` there is the module around the `quote`. */
    fun testAnAliasUnderTheModuleThatAQuoteUnquotesIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      unquote(__MODULE__.S<caret>ub)\n    end\n  end\nend\n"
        )

        assertEquals("Elixir.Provider.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** A `quote` aliases `__MODULE__.Sub` in the module the code is injected into, so what `Sub` names isn't known. */
    fun testAnAliasOfAModuleUnderTheModuleInAQuoteIsNotKnown() {
        val file = myFixture.configureByText(
            "m.ex",
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      alias __MODULE__.Sub\n      S<caret>ub\n    end\n  end\nend\n"
        )
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** A `defmodule` in a `quote` is nested in the module the code is injected into, so what its alias names isn't known. */
    fun testAModuleAQuoteDefinesIsNotKnown() {
        val file = myFixture.configureByText(
            "m.ex",
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      defmodule Inner do\n      end\n\n      In<caret>ner\n    end\n  end\nend\n"
        )
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** In a module a `quote` defines, `__MODULE__` is under the module the code is injected into, so it isn't known. */
    fun testAnAliasUnderTheModuleOfAModuleAQuoteDefinesIsNotKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule Provider do\n  defmacro __using__(_) do\n    quote do\n      defmodule __MODULE__.Inner do\n        __MODULE__.S<caret>ub\n      end\n    end\n  end\nend\n"
        )

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** A `defmodule` in a `quote` with an `Elixir.`-rooted name isn't nested, so `__MODULE__` in it is that module. */
    fun testAnAliasUnderTheModuleOfARootedModuleAQuoteDefinesIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule L do\n  defmacro m do\n    quote do\n      defmodule Elixir.Generated do\n        __MODULE__.S<caret>ub\n      end\n    end\n  end\nend\n"
        )

        assertEquals("Elixir.Generated.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** `__MODULE__` in a module with an `Elixir.`-rooted name reads no alias, so a form before it not known doesn't matter. */
    fun testAnAliasUnderTheModuleOfARootedModuleAQuoteDefinesAfterAModuleNotReadIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule L do\n  defmacro m do\n    quote do\n      defmodule Inner do\n      end\n\n      defmodule Elixir.Generated do\n        __MODULE__.S<caret>ub\n      end\n    end\n  end\nend\n"
        )

        assertEquals("Elixir.Generated.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** `__MODULE__` in a module with an `Elixir.`-rooted name reads no alias, so a `use` before it doesn't matter. */
    fun testAnAliasUnderTheModuleOfARootedModuleAQuoteDefinesAfterAUseIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule L do\n  defmacro m do\n    quote do\n      use Foo\n\n      defmodule Elixir.Generated do\n        __MODULE__.S<caret>ub\n      end\n    end\n  end\nend\n"
        )

        assertEquals("Elixir.Generated.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** `__MODULE__` in a module with an `Elixir.`-rooted name reads no alias, so a `use` before the module doesn't matter. */
    fun testAnAliasUnderTheModuleOfARootedModuleAfterAUseIsKnown() {
        val name = qualifiedAliasAtCaret("use Foo\n\ndefmodule Elixir.Generated do\n  __MODULE__.S<caret>ub\nend\n")

        assertEquals("Elixir.Generated.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** `__MODULE__` in a module named through an alias a form before it may have bound isn't known. */
    fun testAnAliasUnderTheModuleOfAModuleAfterAUseIsNotKnown() {
        val name = qualifiedAliasAtCaret("use Foo\n\ndefmodule Generated do\n  __MODULE__.S<caret>ub\nend\n")

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** A nested module is named under the module around it, whatever the aliases, so it is known where that one is. */
    fun testAnAliasUnderTheModuleOfANestedModuleInARootedModuleAfterAUseIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule Elixir.G do\n  use Foo\n\n  defmodule Inner do\n    __MODULE__.S<caret>ub\n  end\nend\n"
        )

        assertEquals("Elixir.G.Inner.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** A nested module in a module that isn't known isn't known either. */
    fun testAnAliasUnderTheModuleOfANestedModuleInAModuleAfterAUseIsNotKnown() {
        val name = qualifiedAliasAtCaret(
            "use Foo\n\ndefmodule Generated do\n  defmodule Inner do\n    __MODULE__.S<caret>ub\n  end\nend\n"
        )

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** A module named through an alias bound certainly after a form not known is that alias's module. */
    fun testAnAliasUnderTheModuleOfAModuleNamedThroughACertainAliasAfterAUseIsKnown() {
        val name = qualifiedAliasAtCaret(
            "use X\nalias Elixir.X.Gen\n\ndefmodule Gen do\n  __MODULE__.S<caret>ub\nend\n"
        )

        assertEquals("Elixir.X.Gen.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** A module named through `__MODULE__` reads no alias either, so it is known where the module around it is. */
    fun testAnAliasUnderTheModuleOfAModuleNamedThroughTheModuleInARootedModuleAfterAUseIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule Elixir.G do\n  use Foo\n\n  defmodule __MODULE__.Inner do\n    __MODULE__.S<caret>ub\n  end\nend\n"
        )

        assertEquals("Elixir.G.Inner.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** [testAnAliasUnderTheModuleOfAModuleNamedThroughTheModuleInARootedModuleAfterAUseIsKnown] in a `quote`. */
    fun testAnAliasUnderTheModuleOfAModuleNamedThroughTheModuleInARootedModuleAQuoteDefinesAfterAUseIsKnown() {
        val name = qualifiedAliasAtCaret(
            "defmodule L do\n  defmacro m do\n    quote do\n      defmodule Elixir.G do\n        use Foo\n\n" +
                "        defmodule __MODULE__.Inner do\n          __MODULE__.S<caret>ub\n        end\n      end\n    end\n  end\nend\n"
        )

        assertEquals("Elixir.G.Inner.Sub", LexicalAliases.moduleNamedBy(name))
    }

    /** A module named through `__MODULE__` in a module that isn't known isn't known either. */
    fun testAnAliasUnderTheModuleOfAModuleNamedThroughTheModuleInAModuleAfterAUseIsNotKnown() {
        val name = qualifiedAliasAtCaret(
            "use Foo\n\ndefmodule Generated do\n  defmodule __MODULE__.Inner do\n    __MODULE__.S<caret>ub\n  end\nend\n"
        )

        assertNull(LexicalAliases.moduleNamedBy(name))
    }

    /** `R` after `alias Foo.Bar, as: R` is bound by that `as:`. */
    fun testANameAnAsBindsIsBoundByTheAs() = assertAsValueBinding(19, "alias Foo.Bar, as: R\nR<caret>")

    /** `require` with `as:` binds as `alias` does. */
    fun testANameARequireAsBindsIsBoundByTheAs() = assertAsValueBinding(21, "require Foo.Bar, as: R\nR<caret>")

    /** The head of `R.Sub` is the name `as:` bound. */
    fun testTheHeadOfANestedNameIsBoundByTheAs() = assertAsValueBinding(19, "alias Foo.Bar, as: R\nR<caret>.Sub")

    /** A later `as:` binding the same name is the one that binds it. */
    fun testANameReboundByALaterAsIsBoundByTheLaterAs() =
        assertAsValueBinding(40, "alias Foo.Bar, as: R\nalias Foo.Baz, as: R\nR<caret>")

    /** `alias Other.R` binds `R` with no `as:`. */
    fun testANameAnImplicitAliasRebindsIsBoundByNoAs() =
        assertAsValueBinding(null, "alias Foo.Bar, as: R\nalias Other.R\nR<caret>")

    /** A `use` before the `alias` can't unbind what the `alias` binds after it, though the module isn't known. */
    fun testANameAnAsBindsAfterAUseIsBoundByTheAs() = assertAsValueBinding(27, "use Foo\nalias Foo.Bar, as: R\nR<caret>")

    /** A `use` after the `alias` leaves the binding the aliases hold, so `R` is still the `as:`'s, though not known. */
    fun testANameAfterAUseIsStillBoundByTheAs() = assertAsValueBinding(19, "alias Foo.Bar, as: R\nuse Foo\nR<caret>")

    /** A function's head after a `use` doesn't unbind what an `as:` before it binds. */
    fun testANameInAKeywordBodyOfAFunctionAfterAUseIsBoundByTheAs() =
        assertAsValueBinding(46, "defmodule U do\n  use Foo\n  alias Foo.Bar, as: R\n  def g, do: R<caret>\nend\n")

    /** The `as:` value of the `alias` or `require` that binds the name at the caret of [text], by its offset. */
    private fun assertAsValueBinding(offset: Int?, text: String) {
        val file = myFixture.configureByText("m.ex", text)
        val name = PsiTreeUtil.getParentOfType(file.findElementAt(myFixture.caretOffset - 1), ElixirAlias::class.java)!!

        assertEquals(offset, LexicalAliases.asValueBinding(name)?.textRange?.startOffset)
    }

    /** A `defmodule` in `defimpl P, for: T` is nested in the implementation's module, `P.T`, and aliased there. */
    fun testAModuleAnImplementationDefinesIsUnderTheImplementation() {
        val file = myFixture.configureByText(
            "m.ex",
            "defimpl P, for: T do\n  defmodule Child do\n  end\n\n  Chi<caret>ld\nend\n"
        )
        val name = file.findElementAt(myFixture.caretOffset)!!.parent

        assertEquals("Elixir.P.T.Child", LexicalAliases.moduleNamedBy(name))
    }

    /** The qualified alias around the caret in the file [text]. */
    private fun qualifiedAliasAtCaret(text: String): QualifiedAlias {
        val file = myFixture.configureByText("m.ex", text)

        return PsiTreeUtil.getParentOfType(file.findElementAt(myFixture.caretOffset), QualifiedAlias::class.java)!!
    }

    private fun assertProject(text: String) {
        assertEquals(ProjectKeywords.Reading.Written("my_app"), ProjectKeywords.app(mixExs(text)))
    }

    /** That the file [text] has no project, and that its first module, the project module, is marked [expected]. */
    private fun assertModule(expected: UsesMixProject, text: String) {
        val mixExs = mixExs(text)

        assertEquals(ProjectKeywords.Reading.Unknown, ProjectKeywords.app(mixExs))

        assertEquals(expected, ProjectKeywords.projectModules(mixExs).first().usesMixProject)
    }

    /** A project module whose [body] precedes its `project/0`. */
    private fun module(body: String): String =
        "defmodule MyApp.MixProject do\n${body.prependIndent("  ")}\n\n  def project, do: [app: :my_app]\nend\n"

    private fun mixExs(text: String): ElixirFile = myFixture.configureByText(Project.MIX_EXS, text.trimIndent()) as ElixirFile
}
