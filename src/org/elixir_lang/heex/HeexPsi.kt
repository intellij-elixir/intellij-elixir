package org.elixir_lang.heex

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.xml.XmlTokenType

/**
 * Whether [this] belongs to a HEEx view provider - a `.heex` file or a `~H` sigil's injected
 * fragment - regardless of which of its roots (HEEx, HTML, Elixir) the element sits in.
 */
fun PsiElement.isInHeex(): Boolean =
    containingFile?.viewProvider?.hasLanguage(HeexLanguage.INSTANCE) == true

private val NAMES: TokenSet = TokenSet.create(XmlTokenType.XML_NAME)

/** The names [this] writes: a tag's at each of its ends, or an attribute's. */
internal fun PsiElement.markupNames(): List<ASTNode> = node.getChildren(NAMES).toList()
