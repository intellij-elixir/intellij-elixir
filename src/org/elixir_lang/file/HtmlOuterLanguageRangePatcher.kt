package org.elixir_lang.file

import com.intellij.psi.templateLanguages.DefaultOuterLanguagePatcher
import com.intellij.psi.templateLanguages.TemplateDataElementType

/**
 * Puts a placeholder in the HTML where a HEEx or EEx template writes a value, so what follows the value isn't read as
 * it.
 *
 * Registered for `language="HTML"`: `TemplateDataElementType.OuterLanguageRangePatcher.EXTENSION` has one patcher per
 * language, so this runs for every HTML-data template language in the IDE. It answers `null`, "insert nothing", for
 * anyone else's, to leave their behaviour alone.
 */
class HtmlOuterLanguageRangePatcher : TemplateDataElementType.OuterLanguageRangePatcher {
    override fun getTextForOuterLanguageInsertionRange(
        templateDataElementType: TemplateDataElementType,
        outerElementText: CharSequence
    ): String? {
        if (templateDataElementType !== org.elixir_lang.heex.file.psi.TemplateData.INSTANCE &&
            templateDataElementType !is org.elixir_lang.eex.element_type.TemplateData
        ) {
            return null
        }

        return DefaultOuterLanguagePatcher.OUTER_EXPRESSION_PLACEHOLDER
    }
}
