package org.elixir_lang.structure_view.element;

import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.navigation.ItemPresentation;
import com.intellij.psi.PsiElement;
import org.elixir_lang.navigation.item_presentation.Parent;
import org.elixir_lang.psi.call.Call;
import org.elixir_lang.structure_view.element.modular.Modular;
import org.jetbrains.annotations.NotNull;

import static org.elixir_lang.psi.impl.call.CallImplKt.finalArguments;

public class Use extends Element<Call> {
    /*
     * Fields
     */

    @NotNull
    private final Modular modular;

    /*
     * Constructors
     */

    public Use(@NotNull Modular modular, Call navigationItem) {
        super(navigationItem);
        this.modular = modular;
    }

    /*
     * Instance Methods
     */

    @NotNull
    public Call call() {
        return navigationItem;
    }

    /**
     * Whether this stands in code that it brought in itself, as where the `__using__` of a module quotes a `use` of
     * that module.
     */
    public boolean bringsItselfIn() {
        Modular ancestor = modular;

        while (ancestor instanceof org.elixir_lang.structure_view.element.modular.Use(Use use)) {
            if (use.navigationItem.equals(navigationItem)) return true;

            ancestor = use.modular;
        }

        return false;
    }

    /**
     * Returns the children of the tree element.
     *
     * @return the children.
     */
    @Override
    public TreeElement @NotNull [] getChildren() {
        return new TreeElement[0];
    }

    /**
     * Returns the presentation of the tree element.
     *
     * @return the element presentation.
     */
    @NotNull
    @Override
    public ItemPresentation getPresentation() {
        ItemPresentation itemPresentation = modular.getPresentation();
        String location = null;

        if (itemPresentation instanceof Parent parentPresenation) {
            location = parentPresenation.getLocatedPresentableText();
        }

        PsiElement[] arguments = finalArguments(navigationItem);

        return new org.elixir_lang.navigation.item_presentation.Use(location, arguments);
    }
}
