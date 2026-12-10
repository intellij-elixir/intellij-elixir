package org.elixir_lang.code_insight.lookup.element_renderer;

import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.navigation.ItemPresentation;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.psi.PsiElement;
import com.intellij.ui.RowIcon;
import org.elixir_lang.Icons;
import org.elixir_lang.beam.psi.CallDefinition;
import org.elixir_lang.call.Visibility;
import org.elixir_lang.psi.call.Call;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.function.Function;

/** A definition by its name, the parameters {@code parameters} gives for its element where it gives any, then where it is declared. */
public class CallDefinitionClause extends com.intellij.codeInsight.lookup.LookupElementRenderer<LookupElement> {
    /*
     * Fields
     */

    @NotNull
    private final String name;

    @NotNull
    private final Function<PsiElement, List<String>> parameters;

    /*
     * Constructors
     */

    public CallDefinitionClause(@NotNull String name, @NotNull Function<PsiElement, List<String>> parameters) {
        this.name = name;
        this.parameters = parameters;
    }

    /*
     * Public Instance Methods
     */

    @Override
    public void renderElement(LookupElement element, LookupElementPresentation presentation) {
        presentation.setItemText(name);
        presentation.setItemTextBold(true);

        PsiElement psiElement = element.getPsiElement();

        if (psiElement == null) {
            renderObject(element);
        } else {
            renderPsiElement(psiElement, presentation);
        }
    }

    /*
     * Private Instance Methods
     */

    private void renderCall(@NotNull Call call, @NotNull LookupElementPresentation presentation) {
        if (org.elixir_lang.psi.CallDefinitionClause.is(call)) {
            renderCallDefinitionClause(call, presentation);
        }
    }

    private void renderCallDefinitionClause(@NotNull Call call, @NotNull LookupElementPresentation presentation) {
        org.elixir_lang.structure_view.element.CallDefinitionClause structureView =
                org.elixir_lang.structure_view.element.CallDefinitionClause.Companion.fromCall(call);

        if (structureView != null) {
            renderItemPresentation(call, structureView.getPresentation(), presentation);
        }
    }

    private void renderItemPresentation(@NotNull Call call,
                                        @NotNull ItemPresentation itemPresentation,
                                        @NotNull LookupElementPresentation lookupElementPresentation) {
        lookupElementPresentation.setIcon(itemPresentation.getIcon(true));
        renderParameters(call, lookupElementPresentation);

        String locationString = itemPresentation.getLocationString();

        if (locationString != null) {
            lookupElementPresentation.appendTailText(" (" + locationString + ")", false);
        }
    }

    private void renderObject(@NotNull LookupElement lookupElement) {
        Logger logger = Logger.getInstance(CallDefinitionClause.class);

        Object object = lookupElement.getObject();
        String title  = "CallDefinitionClause render called on LookupElement with null getPsiElement";
        String message = "## name\n" +
                "\n" +
                "```\n" +
                name + "\n" +
                "```\n" +
                "\n" +
                "## getObject()\n"+
                "\n" +
                "### toString()\n" +
                "\n" +
                "```\n" +
                object + "\n" +
                "```\n" +
                "\n" +
                "### getClass().getName()\n" +
                "\n" +
                "```\n" +
                object.getClass().getName() + "\n" +
                "```\n";

        logger.error(message, new Throwable(title));
    }

    private void renderPsiElement(@NotNull PsiElement psiElement, @NotNull LookupElementPresentation presentation) {
        if (psiElement instanceof Call) {
            renderCall((Call) psiElement, presentation);
        } else if (psiElement instanceof CallDefinition) {
            renderBeamCallDefinition((CallDefinition) psiElement, presentation);
        }
    }

    private void renderBeamCallDefinition(
            @NotNull CallDefinition callDefinition,
            @NotNull LookupElementPresentation presentation) {
        LookupElementPresentationExtKt.putItemPresentation(presentation, null, parameters.apply(callDefinition));

        // Mirror the source render path's icon (navigation.item_presentation.CallDefinitionHead):
        // a RowIcon of [time (function/macro), visibility, call-definition-clause].  Only exported
        // (public) definitions are offered in completion, so visibility is PUBLIC.
        RowIcon icon = new RowIcon(3);
        icon.setIcon(
                Icons.Time.from(org.elixir_lang.structure_view.element.CallDefinitionClause.time(callDefinition.getCapabilities())),
                0);
        icon.setIcon(Icons.Visibility.from(Visibility.PUBLIC), 1);
        icon.setIcon(Icons.CALL_DEFINITION_CLAUSE, 2);
        presentation.setIcon(icon);
    }

    private void renderParameters(@NotNull PsiElement element, @NotNull LookupElementPresentation presentation) {
        List<String> given = parameters.apply(element);

        if (given != null) {
            presentation.appendTailText("(" + String.join(", ", given) + ")", true);
        }
    }
}
