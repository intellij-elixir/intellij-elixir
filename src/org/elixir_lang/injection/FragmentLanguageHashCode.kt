@file:JvmName("FragmentLanguageHashCode")

package org.elixir_lang.injection

import com.intellij.lang.html.HTMLLanguage

/**
 * The hash code of a language whose tree shares an injected fragment with HTML's. [place], from 1 to 3, is its own.
 *
 * After an edit `InjectionRegistrarImpl.reparse` matches a fragment's new trees to its files by position, the trees in a
 * `HashSet`'s order and the files in a `ConcurrentHashMap`'s. Codes that differ only in their two lowest bits come in
 * the same order in both. The platform's fix for the matching by position is
 * [IJPL-263808](https://youtrack.jetbrains.com/issue/IJPL-263808).
 */
internal fun fragmentLanguageHashCode(place: Int): Int = HTMLLanguage.INSTANCE.hashCode() xor place
