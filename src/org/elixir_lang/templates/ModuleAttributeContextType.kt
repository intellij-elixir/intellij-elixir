package org.elixir_lang.templates

import com.intellij.codeInsight.template.TemplateActionContext
import com.intellij.codeInsight.template.TemplateContextType

/** Right after an `@` in Elixir, where a template that doesn't start with the `@` leaves it before what it writes. */
class ModuleAttributeContextType internal constructor() : TemplateContextType("Module attribute") {
    override fun isInContext(templateActionContext: TemplateActionContext): Boolean {
        if (baseContextType?.isInContext(templateActionContext) != true) return false
        val text = templateActionContext.file.viewProvider.contents
        // read from the text, as a comment or a string holds the `@` and the name after it in one token
        val before = (templateActionContext.startOffset - 1 downTo 0).firstOrNull { !text[it].isJavaIdentifierPart() }

        return before?.let(text::get) == '@'
    }
}
