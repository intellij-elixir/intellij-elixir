package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.testFramework.fixtures.CompletionAutoPopupTester
import com.intellij.testFramework.runInEdtAndGet
import com.intellij.testFramework.runInEdtAndWait
import org.elixir_lang.declaration.ExpanderSettingTestCase
import org.elixir_lang.expander.LegSdk

/**
 * What opens once a struct's name is accepted, or a `{` is typed after one: with the expander on, a struct's fields,
 * the caret between its braces; with it off, or where completion offers no fields there, nothing.
 */
class StructBraceAutoPopupTest : ExpanderSettingTestCase() {
    private lateinit var tester: CompletionAutoPopupTester

    override fun runInDispatchThread(): Boolean = false

    override fun setUp() {
        super.setUp()
        tester = CompletionAutoPopupTester(myFixture)
        myFixture.addFileToProject("lib/shop/catalog/product_link.ex", "defmodule Shop.Catalog.ProductLink do\n  defstruct [:link, :id]\nend\n")
        myFixture.addFileToProject("lib/shop/catalog/product.ex", "defmodule Shop.Catalog.Product do\n  defstruct [:name]\nend\n")
    }

    fun testAcceptingAStructWritesItsBracesAndOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>")
            accept("Catalog.ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink{<caret>}"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeItsBracesPutsTheCaretInsideAndOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Catalog.P<caret>{}")
            accept("ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink{<caret>}"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    /** Elixir reads braces after a space or a newline as the struct's, so the caret goes into those. */
    fun testAcceptingAStructBeforeItsBracesAfterASpacePutsTheCaretInsideWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Catalog.P<caret> {}")
            accept("ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink {<caret>}"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeItsBracesOnTheNextLinePutsTheCaretInsideWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Catalog.P<caret>\n    {}")
            accept("ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink\n    {<caret>}"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeItsBracesAfterACommentPutsTheCaretInsideWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Catalog.P<caret> # note\n    {}")
            accept("ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink # note\n    {<caret>}"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeAnUnclosedBracePutsTheCaretAfterItWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>{")
            accept("Catalog.ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink{<caret>"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeAnUnclosedBraceAfterASpaceOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret> {")
            accept("Catalog.ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink {<caret>"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeAnUnclosedBraceOnTheNextLineOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>\n    {")
            accept("Catalog.ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink\n    {<caret>"))
            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testAcceptingAStructBeforeUnclosedBracesHoldingAPairAndANamePutsTheCaretAfterTheBraceWithTheExpanderOn() =
        expanderOnOffTheEdt {
            tester.runWithAutoPopupEnabled {
                runInEdtAndWait { myFixture.configureByText("caret.exs", "%Shop.Catalog.P<caret>{id: 1, li") }
                accept("ProductLink")

                myFixture.checkResult("%Shop.Catalog.ProductLink{<caret>id: 1, li")
            }
        }

    fun testAcceptingAStructBeforeBracesHoldingAPairAndANamePutsTheCaretAfterTheBraceWithTheExpanderOn() =
        expanderOnOffTheEdt {
            tester.runWithAutoPopupEnabled {
                runInEdtAndWait { myFixture.configureByText("caret.exs", "%Shop.Catalog.P<caret>{id: 1, li}") }
                accept("ProductLink")

                myFixture.checkResult("%Shop.Catalog.ProductLink{<caret>id: 1, li}")
            }
        }

    fun testAcceptingAStructUnderModuleWritesItsBracesAndOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        myFixture.addFileToProject("lib/shop/catalog/sub.ex", "defmodule Shop.Catalog.Sub do\n  defstruct [:s]\nend\n")
        tester.runWithAutoPopupEnabled {
            val catalog = "defmodule Shop.Catalog do\n  def f, do: %s\nend\n"
            runInEdtAndWait { myFixture.configureByText("catalog.ex", catalog.format("%__MODULE__.Su<caret>")) }
            accept("Sub")

            myFixture.checkResult(catalog.format("%__MODULE__.Sub{<caret>}"))
            assertContainsElements(offered(), "s")
        }
    }

    /** A character typed to accept a struct, as `.` or a space, is what comes next, so it follows the name alone. */
    fun testAcceptingAStructByTypingADotWritesTheNameAndTheDotWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>")
            acceptProductLinkTyping('.')

            myFixture.checkResult(text("%Shop.Catalog.ProductLink.<caret>"))
        }
    }

    fun testAcceptingAStructByTypingASpaceWritesTheNameAndTheSpaceWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>")
            acceptProductLinkTyping(' ')

            myFixture.checkResult(text("%Shop.Catalog.ProductLink <caret>"))
        }
    }

    fun testTypingABraceAfterAStructOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Catalog.ProductLink<caret>")
            tester.typeWithPauses("{")

            assertContainsElements(offered(), "link", "id")
        }
    }

    fun testTypingABraceAfterAcceptingModuleOffersItsFieldsWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            runInEdtAndWait {
                myFixture.configureByText("caret.ex", "defmodule Caret do\n  defstruct [:link, :id]\n\n  def f, do: %__MO<caret>\nend\n")
            }
            accept("__MODULE__")
            tester.typeWithPauses("{")

            assertContainsElements(offered(), "link", "id")
        }
    }

    /** A segment before a name's last is not the struct's whole name, so nothing is written after it. */
    fun testAcceptingASegmentBeforeTheLastWritesItAloneWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>.Sub{}")
            accept("Catalog.ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink<caret>.Sub{}"))
        }
    }

    fun testAcceptingItsOwnModuleWritesItsBracesWithTheExpanderOn() = expanderOnOffTheEdt {
        tester.runWithAutoPopupEnabled {
            val own = "defmodule Shop.Own do\n  defstruct [:a]\n\n  def f, do: %s\nend\n"
            runInEdtAndWait { myFixture.configureByText("own.ex", own.format("%Shop.Ow<caret>")) }
            accept("Own")

            myFixture.checkResult(own.format("%Shop.Own{<caret>}"))
            assertContainsElements(offered(), "a")
        }
    }

    fun testAcceptingAStructWritesItsNameAlone() = onTheWalkOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.P<caret>")
            accept("Catalog.ProductLink")

            myFixture.checkResult(text("%Shop.Catalog.ProductLink<caret>"))
            assertNoLookup()
        }
    }

    fun testTypingABraceAfterAStructOpensNothing() = onTheWalkOffTheEdt {
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Catalog.ProductLink<caret>")
            tester.typeWithPauses("{")

            assertNoLookup()
        }
    }

    /** `Shop.Dup` is defined twice, so the expander can't place it and its fields aren't known. */
    fun testAStructWhoseFieldsAreNotKnownIsWrittenAloneWithTheExpanderOn() = expanderOnOffTheEdt {
        addDuplicated()
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Du<caret>")
            accept("Dup")

            myFixture.checkResult(text("%Shop.Dup<caret>"))
            assertNoLookup()
        }
    }

    fun testTypingABraceAfterAStructWhoseFieldsAreNotKnownOpensNothingWithTheExpanderOn() = expanderOnOffTheEdt {
        addDuplicated()
        tester.runWithAutoPopupEnabled {
            configure("%Shop.Dup<caret>")
            tester.typeWithPauses("{")

            assertNoLookup()
        }
    }

    /** [test], off the EDT as autopopup needs, with the expander on, which is set on the EDT. */
    private fun expanderOnOffTheEdt(test: () -> Unit) {
        runInEdtAndWait { expanderOn() }
        test()
    }

    /** [test], off the EDT as autopopup needs, on the walk with the leg's SDK, which is held on the EDT. */
    private fun onTheWalkOffTheEdt(test: () -> Unit) {
        runInEdtAndWait { LegSdk.heldUntil(module, testRootDisposable) }
        test()
    }

    private fun addDuplicated() {
        myFixture.addFileToProject("lib/shop/dup.ex", "defmodule Shop.Dup do\n  defstruct [:a]\nend\n")
        myFixture.addFileToProject("lib/shop/dup_again.ex", "defmodule Shop.Dup do\n  defstruct [:b]\nend\n")
    }

    /** Completes at the caret, a lone item shown rather than inserted, and accepts [lookupString]. */
    private fun accept(lookupString: String) {
        runInEdtAndWait { myFixture.chooseItem(null, lookupString) }
        tester.joinAutopopup()
        tester.joinCompletion()
    }

    /** Completes at the caret, and accepts `Catalog.ProductLink` by typing [char], as the lookup lets `.` or a space do. */
    private fun acceptProductLinkTyping(char: Char) {
        runInEdtAndWait {
            val lookup = myFixture.shownLookup()
            lookup.currentItem = lookup.items.firstOrNull { it.lookupString == "Catalog.ProductLink" }
                ?: error("Catalog.ProductLink not offered: ${lookup.items.map(LookupElement::getLookupString)}")
            myFixture.type(char)
        }
        tester.joinAutopopup()
        tester.joinCompletion()
    }

    private fun offered(): List<String> =
        runInEdtAndGet { myFixture.lookupElementStrings.orEmpty() }

    private fun assertNoLookup() {
        assertNull(runInEdtAndGet { myFixture.lookup })
    }

    private fun configure(expression: String) {
        runInEdtAndWait { myFixture.configureByText("caret.ex", text(expression)) }
    }

    private fun text(expression: String): String = "defmodule Caret do\n  def f, do: $expression\nend\n"
}
