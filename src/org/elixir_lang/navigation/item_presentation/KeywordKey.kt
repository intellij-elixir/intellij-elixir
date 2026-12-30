package org.elixir_lang.navigation.item_presentation

import com.intellij.navigation.ItemPresentation
import org.elixir_lang.exunit.configuration.lineNumber
import org.elixir_lang.psi.ElixirKeywordKey
import org.elixir_lang.psi.impl.locationString
import javax.swing.Icon

class KeywordKey(private val keywordKey: ElixirKeywordKey) : ItemPresentation {
    override fun getPresentableText(): String = keywordKey.parent.text

    override fun getLocationString(): String =
        "${keywordKey.containingFile.locationString(keywordKey.project)} at line ${lineNumber(keywordKey)}"

    override fun getIcon(unused: Boolean): Icon? = null
}
