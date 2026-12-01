package org.elixir_lang.model.psi.protocol

import com.intellij.psi.PsiElement
import org.elixir_lang.code_insight.FileLine
import org.elixir_lang.code_insight.lineAt

/** [this] as `file:line`. */
internal val FileLine.location: String get() = "$file:$number"

/** The line [this] starts on, as `file:line`. */
internal fun PsiElement.location(): String = lineAt(containingFile, textOffset).location
