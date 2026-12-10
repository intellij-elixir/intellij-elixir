package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementPresentation
import com.intellij.codeInsight.lookup.impl.LookupImpl
import com.intellij.testFramework.UsefulTestCase
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.testFramework.fixtures.TestLookupElementPresentation
import org.elixir_lang.code_insight.completionStringsAtCaret
import org.junit.Assert.assertEquals

/** The lookup open at the caret, else the one completion shows there, a lone item shown rather than inserted. */
internal fun CodeInsightTestFixture.shownLookup(): LookupImpl {
    (lookup as? LookupImpl)?.let { return it }

    shown { complete(CompletionType.BASIC) }

    return lookup as? LookupImpl ?: error("no lookup shown")
}

/** What completion shows at the caret, a lone item shown rather than inserted; none where no lookup is shown. */
internal fun CodeInsightTestFixture.shownLookupStrings(): List<String> = shown { completionStringsAtCaret().orEmpty() }

/** [shownLookupStrings] at `<caret>` in [text], configured as [fileName]. */
internal fun CodeInsightTestFixture.shownLookupStrings(fileName: String, text: String): List<String> {
    configureByText(fileName, text)

    return shownLookupStrings()
}

/** [shownLookupStrings], each asserted shown once. */
internal fun CodeInsightTestFixture.shownLookupStringsOnce(): List<String> =
    shownLookupStrings().also { assertEquals("Offered more than once in $it", it.distinct(), it) }

/**
 * That [offered] holds each of [names], and only names' first segments, none with a `.`. It may hold more: with the
 * expander on the leg's SDK is the module's, and the lookup's matcher also shows its names that hold the typed letters
 * past their start.
 */
internal fun assertOnlyFirstSegments(offered: List<String>, vararg names: String) {
    UsefulTestCase.assertContainsElements(offered, *names)
    UsefulTestCase.assertEmpty(offered.filter { '.' in it })
}

/** How [item] is shown once rendered: by its expensive renderer where it has one, which the lookup runs for a shown row. */
internal fun shownPresentation(item: LookupElement): LookupElementPresentation =
    TestLookupElementPresentation.renderReal(item)

/** The tail [item] is shown with: up to its first `)`, its parameters, where it starts with them. */
internal fun parameterTail(item: LookupElement): String =
    shownPresentation(item).tailText.orEmpty().let {
        if (it.startsWith("(")) it.substring(0, it.indexOf(')') + 1) else it
    }

/** [complete] run with a lone item shown rather than inserted. */
private fun <T> shown(complete: () -> T): T =
    CodeInsightSettings.runWithTemporarySettings<T, Throwable> { settings ->
        settings.AUTOCOMPLETE_ON_CODE_COMPLETION = false
        complete()
    }

/** What [shownLookup] shows whose pattern is [pattern]. */
internal fun CodeInsightTestFixture.itemsWithPattern(pattern: String): List<LookupElement> {
    val lookup = shownLookup()

    return lookup.items.filter { lookup.itemPattern(it) == pattern }
}

/** The lookup strings of [itemsWithPattern]. */
internal fun CodeInsightTestFixture.lookupStringsWithPattern(pattern: String): List<String> =
    itemsWithPattern(pattern).map(LookupElement::getLookupString)

/**
 * Chooses the first item [lookupString] whose pattern is [pattern], any pattern where it is `null`, in [shownLookup],
 * with [completionChar].
 */
internal fun CodeInsightTestFixture.chooseItem(
    pattern: String?,
    lookupString: String,
    completionChar: Char = Lookup.NORMAL_SELECT_CHAR
) {
    val lookup = shownLookup()
    lookup.currentItem =
        lookup.items.firstOrNull {
            it.lookupString == lookupString && (pattern == null || lookup.itemPattern(it) == pattern)
        } ?: error("$lookupString not offered: ${lookup.items.map(LookupElement::getLookupString)}")

    finishLookup(completionChar)
}
