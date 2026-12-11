package org.elixir_lang.sdk.condition

import com.intellij.ui.CollectionListModel

/** The order a list users see names modules or SDKs in: by [name], ignoring case. */
fun <T> byName(name: (T) -> String): Comparator<T> = compareBy(String.CASE_INSENSITIVE_ORDER, name)

/**
 * Adds [item] and puts every row back in [order], by the names the rows carry now: a copy renamed meanwhile fires nothing.
 */
fun <T> CollectionListModel<T>.addInOrder(item: T, order: Comparator<in T>) {
    add(item)
    sort(order)
    // `sort` fires no event.
    allContentsChanged()
}
