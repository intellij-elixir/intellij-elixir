package org.elixir_lang.structure_view.element.structure;

import com.intellij.ide.util.treeView.smartTree.TreeElement;
import com.intellij.navigation.ItemPresentation;
import com.intellij.util.concurrency.annotations.RequiresReadLock;
import org.elixir_lang.navigation.item_presentation.Parent;
import org.elixir_lang.psi.ElixirAtom;
import org.elixir_lang.structure_view.element.Element;
import org.jetbrains.annotations.NotNull;

/**
 * A {@code defstruct} field only given by its name
 */
public class Field extends Element<ElixirAtom> {
    /*
     * Fields
     */

    @NotNull
    private final Structure structure;

    /*
     * Static Methods
     */
    @RequiresReadLock
    public static boolean is(ElixirAtom atom) {
        return Structure.isField(atom);
    }

    /*
     * Constructors
     */

    public Field(@NotNull Structure structure, @NotNull ElixirAtom name) {
        super(name);
        this.structure = structure;
    }

    /*
     * Instance Methods
     */

    /**
     * No children
     *
     * @return empty array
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
        Parent parentPresentation = (Parent) structure.getPresentation();
        String location = parentPresentation.getLocatedPresentableText();
        String name;

        String atomText = navigationItem.getText();
        name = atomText.substring(1);

        return new org.elixir_lang.navigation.item_presentation.structure.Field(location, name);
    }
}
