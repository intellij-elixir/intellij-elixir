package org.elixir_lang.psi

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil

/** What is written between [struct]'s `%` and its braces, or the end of what is typed: the struct's name. */
fun structName(struct: ElixirStructOperation): PsiElement? =
    PsiTreeUtil.skipWhitespacesAndCommentsForward(struct.mapPrefixOperator)
        ?.takeUnless { it is ElixirMapArguments }

/** The struct whose name is [element], `null` where it names none. */
fun namedStruct(element: PsiElement): ElixirStructOperation? =
    (element.parent as? ElixirStructOperation)?.takeIf { structName(it) == element }
