package org.elixir_lang.code_insight.completion

import com.intellij.codeInsight.completion.CompletionLocation
import com.intellij.codeInsight.completion.CompletionWeigher
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.openapi.util.Key
import org.elixir_lang.declaration.IndexOnly

/** An item's [org.elixir_lang.declaration.Visible.indexOnly], for [IndexOnlyLast]. */
internal val INDEX_ONLY: Key<IndexOnly> = Key.create("org.elixir_lang.code_insight.completion.INDEX_ONLY")

/**
 * Ranks a name only the name index gives, from another module, after every other item that matches as well. Registered,
 * not part of a contributor's sorter: variables come with another sorter.
 */
internal class IndexOnlyLast : CompletionWeigher() {
    // Never `null`, which the platform ranks last.
    override fun weigh(element: LookupElement, location: CompletionLocation): Boolean =
        element.getUserData(INDEX_ONLY) == null
}
