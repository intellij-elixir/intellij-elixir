package org.elixir_lang.code_insight.completion

import org.elixir_lang.code_insight.completeCandidateAtCaret
import org.elixir_lang.declaration.ExpanderSettingTestCase

/**
 * What basic completion offers at the name a `defmodule`, `defprotocol` or `defimpl` declares, as IEx offers at that
 * alias: the module names an alias elsewhere is offered, each module's first segment with no qualifier, and the modules
 * under the qualifier after one. A name with its `do` carries no reference, so the names come from the head itself.
 * Module names are read from the index, not the expander, so the setting moves nothing: with it on, the SDK's modules
 * the prefix matches mid-name are offered at any alias as well, so the unqualified cases ask only for the project's.
 */
class ModuleNameHeadCompletionTest : ExpanderSettingTestCase() {
    override fun setUp() {
        super.setUp()

        myFixture.addFileToProject("lib/user.ex", "defmodule User do\nend\n")
        myFixture.addFileToProject("lib/user_profile.ex", "defmodule UserProfile do\nend\n")
        myFixture.addFileToProject("lib/my.ex", "defmodule My.Usage do\nend\n\ndefmodule My.Usage.Deep do\nend\n")
    }

    fun testADefmoduleNameOffersTheModuleNames() = assertFirstSegments("defmodule Us<caret>", "User", "UserProfile")

    fun testADefmoduleNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defmodule Us<caret>", "User", "UserProfile")
    }

    fun testADefprotocolNameOffersTheModuleNames() = assertFirstSegments("defprotocol Us<caret>", "User", "UserProfile")

    fun testADefprotocolNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defprotocol Us<caret>", "User", "UserProfile")
    }

    fun testADefimplNameOffersTheModuleNames() = assertFirstSegments("defimpl Us<caret>, for: Map", "User", "UserProfile")

    fun testADefimplNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defimpl Us<caret>, for: Map", "User", "UserProfile")
    }

    fun testAQualifiedNameOffersTheModulesUnderTheQualifier() = assertOffered("defmodule My.Us<caret>", "Usage", "Usage.Deep")

    fun testAQualifiedNameOffersTheModulesUnderTheQualifierWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("defmodule My.Us<caret>", "Usage", "Usage.Deep")
    }

    fun testAfterTheDotTheModulesUnderTheQualifierAreOffered() = assertOffered("defmodule My.<caret>", "Usage", "Usage.Deep")

    fun testAfterTheDotTheModulesUnderTheQualifierAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("defmodule My.<caret>", "Usage", "Usage.Deep")
    }

    fun testANestedDefmoduleNameOffersTheModuleNames() =
        assertFirstSegments("defmodule Outer do\n  defmodule Us<caret>\nend", "User", "UserProfile")

    fun testANestedDefmoduleNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defmodule Outer do\n  defmodule Us<caret>\nend", "User", "UserProfile")
    }

    fun testADeclaredNameOffersTheModuleNames() =
        assertFirstSegments("defmodule Us<caret> do\nend\n", "User", "UserProfile")

    fun testADeclaredNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defmodule Us<caret> do\nend\n", "User", "UserProfile")
    }

    fun testADeclaredDefprotocolNameOffersTheModuleNames() =
        assertFirstSegments("defprotocol Us<caret> do\nend\n", "User", "UserProfile")

    fun testADeclaredDefprotocolNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defprotocol Us<caret> do\nend\n", "User", "UserProfile")
    }

    fun testADeclaredDefimplNameOffersTheModuleNames() =
        assertFirstSegments("defimpl Us<caret>, for: Map do\nend\n", "User", "UserProfile")

    fun testADeclaredDefimplNameOffersTheModuleNamesWithTheExpanderOn() = withTheExpanderOn {
        assertFirstSegments("defimpl Us<caret>, for: Map do\nend\n", "User", "UserProfile")
    }

    fun testADeclaredQualifiedNameOffersTheModulesUnderTheQualifier() =
        assertOffered("defmodule My.Us<caret> do\nend\n", "Usage", "Usage.Deep")

    fun testADeclaredQualifiedNameOffersTheModulesUnderTheQualifierWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("defmodule My.Us<caret> do\nend\n", "Usage", "Usage.Deep")
    }

    fun testAfterADeclaredNamesDotTheModulesUnderTheQualifierAreOffered() =
        assertOffered("defmodule My.<caret> do\nend\n", "Usage", "Usage.Deep")

    fun testAfterADeclaredNamesDotTheModulesUnderTheQualifierAreOfferedWithTheExpanderOn() = withTheExpanderOn {
        assertOffered("defmodule My.<caret> do\nend\n", "Usage", "Usage.Deep")
    }

    fun testTheModuleADeclaredNameDeclaresIsNotOffered() = assertNotOfferedItself()

    fun testTheModuleADeclaredNameDeclaresIsNotOfferedWithTheExpanderOn() = withTheExpanderOn { assertNotOfferedItself() }

    private fun assertNotOfferedItself() {
        myFixture.configureByText("head.ex", "defmodule Zq<caret> do\nend\n")

        assertDoesntContain(myFixture.shownLookupStringsOnce(), "Zq")
    }

    fun testANamespaceAnotherModuleWritesIsOfferedAtTheNameThatDeclaresItsFirstSegment() = assertNamespaceOfferedAlongside()

    fun testANamespaceAnotherModuleWritesIsOfferedAtTheNameThatDeclaresItsFirstSegmentWithTheExpanderOn() =
        withTheExpanderOn { assertNamespaceOfferedAlongside() }

    /** `Zq.Profile` writes `Zq` too, so `Zq` is offered though the module being named is `Zq`. */
    private fun assertNamespaceOfferedAlongside() {
        myFixture.addFileToProject("lib/zq_profile.ex", "defmodule Zq.Profile do\nend\n")
        myFixture.configureByText("head.ex", "defmodule Zq<caret> do\nend\n")

        assertContainsElements(myFixture.shownLookupStringsOnce(), "Zq")
    }

    fun testANamespaceTheDeclaredNameSharesWithAnotherModuleIsOffered() = assertSharedNamespaceOffered()

    fun testANamespaceTheDeclaredNameSharesWithAnotherModuleIsOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertSharedNamespaceOffered() }

    /** `Zqx.Other` writes `Zqx` too, so `Zqx` is offered at the name `Zqx.New` declares. */
    private fun assertSharedNamespaceOffered() {
        myFixture.addFileToProject("lib/zqx_other.ex", "defmodule Zqx.Other do\nend\n")
        myFixture.configureByText("head.ex", "defmodule Zq<caret>x.New do\nend\n")

        assertContainsElements(myFixture.shownLookupStringsOnce(), "Zqx")
    }

    fun testTheDeclaredNameInCompletionsCopyIsNotOffered() = assertCopyNotOffered()

    fun testTheDeclaredNameInCompletionsCopyIsNotOfferedWithTheExpanderOn() = withTheExpanderOn { assertCopyNotOffered() }

    private fun assertCopyNotOffered() = assertNoneStartingWithZqOffered("defmodule Zq<caret> do\nend\n")

    fun testANamespaceOnlyTheDeclaredNameWritesIsNotOffered() = assertNamespaceNotOfferedItself()

    fun testANamespaceOnlyTheDeclaredNameWritesIsNotOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertNamespaceNotOfferedItself() }

    private fun assertNamespaceNotOfferedItself() = assertNoneStartingWithZqOffered("defmodule Zq<caret>x.World do\nend\n")

    private fun assertNoneStartingWithZqOffered(text: String) {
        myFixture.configureByText("head.ex", text)

        assertEmpty(myFixture.shownLookupStringsOnce().filter { it.startsWith("Zq") })
    }

    fun testInTheMiddleOfADeclaredNameTheModulesUnderWhatIsBeforeTheCaretAreOffered() = assertMiddleOfName()

    fun testInTheMiddleOfADeclaredNameTheModulesUnderWhatIsBeforeTheCaretAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertMiddleOfName() }

    private fun assertMiddleOfName() =
        assertOffered("defmodule My.Us<caret>age.Leaf do\nend\n", "Usage", "Usage.Deep")

    fun testAfterModuleInADeclaredNameTheModulesUnderTheEnclosingModuleAreOffered() = assertAfterModule()

    fun testAfterModuleInADeclaredNameTheModulesUnderTheEnclosingModuleAreOfferedWithTheExpanderOn() =
        withTheExpanderOn { assertAfterModule() }

    private fun assertAfterModule() {
        myFixture.addFileToProject("lib/outer/sub.ex", "defmodule Outer.Sub do\nend\n")
        myFixture.configureByText("outer.ex", "defmodule Outer do\n  defmodule __MODULE__.S<caret> do\n  end\nend\n")

        assertSameElements(myFixture.shownLookupStringsOnce(), "Sub")
    }

    fun testTabReplacesTheWholeName() = assertTabbed()

    fun testTabReplacesTheWholeNameWithTheExpanderOn() = withTheExpanderOn { assertTabbed() }

    private fun assertTabbed() {
        myFixture.configureByText("head.ex", "defmodule Us<caret>er do\nend\n")

        assertEquals("defmodule UserProfile do\nend\n", myFixture.completeCandidateAtCaret("UserProfile"))
    }

    private fun assertOffered(text: String, vararg names: String) {
        myFixture.configureByText("head.ex", text)

        assertSameElements(myFixture.shownLookupStringsOnce(), *names)
    }

    /** The project's [names] are offered at [text]'s caret, and no name with a `.`. */
    private fun assertFirstSegments(text: String, vararg names: String) {
        myFixture.configureByText("head.ex", text)

        assertOnlyFirstSegments(myFixture.shownLookupStringsOnce(), *names)
    }
}
