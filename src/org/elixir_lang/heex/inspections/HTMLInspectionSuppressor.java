package org.elixir_lang.heex.inspections;

import com.intellij.codeInspection.InspectionSuppressor;
import com.intellij.codeInspection.SuppressQuickFix;
import com.intellij.codeInspection.htmlInspections.XmlEntitiesInspection;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.xml.XmlTag;
import org.elixir_lang.file.TemplateOutputKt;
import org.elixir_lang.heex.HeexPsiKt;
import org.elixir_lang.heex.xml.ComponentTagName;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class HTMLInspectionSuppressor implements InspectionSuppressor {
    // Inspections are named by InspectionProfileEntry#getSuppressId(), which defaults to getShortName().
    public boolean isSuppressedFor(@NotNull PsiElement element, @NotNull String toolId) {
        XmlTag tag = PsiTreeUtil.getParentOfType(element, XmlTag.class, false);

        if (tag == null) {
            return false;
        }

        return switch (toolId) {
            case "HtmlRequiredTitleElement" -> TemplateOutputKt.elixirWritesInto(tag);
            case "HtmlRequiredAltAttribute", "HtmlRequiredLangAttribute", XmlEntitiesInspection.REQUIRED_ATTRIBUTES_SHORT_NAME ->
                TemplateOutputKt.elixirWritesAttributesOf(tag);
            // Only valid HEEx component or slot syntax is suppressed; a dotted or colon-prefixed
            // name that Phoenix.LiveView.HTMLEngine.classify_type/1 would reject is flagged like any typo.
            case XmlEntitiesInspection.TAG_SHORT_NAME ->
                HeexPsiKt.isInHeex(tag) && ComponentTagName.parse(tag.getName()) != null;
            // Phoenix writes `<div />` as `<div></div>`. CheckEmptyTagInspection exports no constant for this name.
            case "CheckEmptyScriptTag" -> HeexPsiKt.isInHeex(tag);
            default -> false;
        };
    }

    @Override
    public SuppressQuickFix @NotNull [] getSuppressActions(@Nullable PsiElement psiElement, @NotNull String s) {
        return SuppressQuickFix.EMPTY_ARRAY;
    }
}
