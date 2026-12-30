package org.elixir_lang.navigation.item_presentation;

import com.intellij.navigation.ItemPresentation;
import com.intellij.ui.RowIcon;
import org.elixir_lang.Icons;
import org.elixir_lang.call.Visibility;
import org.elixir_lang.psi.call.Call;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;

public class Type implements ItemPresentation {
    /*
     * Fields
     */

    @Nullable
    private final String location;
    @Nullable
    private final Call type;
    @NotNull
    private final Visibility visibility;

    /*
     * Constructors
     */

    public Type(@Nullable String location, @Nullable Call type, @NotNull Visibility visibility) {
        this.location = location;
        this.type = type;
        this.visibility = visibility;
    }

    /*
     *
     * Instance Methods
     *
     */

    /*
     * Public Instance Methods
     */

    /**
     * Returns the icon representing the object.
     *
     * @param unused Used to mean if open/close icons for tree renderer. No longer in use. The parameter is only there for API compatibility reason.
     */
    @NotNull
    @Override
    public Icon getIcon(boolean unused) {
        Icon[] icons = new Icon[]{
                Icons.Time.COMPILE,
                Icons.Visibility.from(visibility),
                Icons.TYPE
        };

        RowIcon rowIcon = new RowIcon(icons.length);

        for (int layer = 0; layer < icons.length; layer++) {
            rowIcon.setIcon(icons[layer], layer);
        }

        return rowIcon;
    }

    /**
     * Returns the location of the object (for example, the package of a class). The location
     * string is used by some renderers and usually displayed as grayed text next to the item name.
     *
     * @return the location description, or null if none is applicable.
     */
    @Nullable
    @Override
    public String getLocationString() {
        return location;
    }

    /**
     * The text of the {@link #type}, {@code ?} where there is none.
     */
    @NotNull
    @Override
    public String getPresentableText() {
        return type != null ? type.getText() : "?";
    }
}
