package org.elixir_lang.navigation.item_presentation;

import com.intellij.navigation.ItemPresentation;
import org.elixir_lang.Icons;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.*;

public class Delegation implements ItemPresentation {
    /*
     * CONSTANTS
     */

    /*
     * Fields
     */

    private final boolean appendFirst;
    @Nullable
    private final String as;
    @NotNull
    private final String location;
    @Nullable
    private final String to;

    /*
     * Constructors
     */

    public Delegation(@NotNull String location, @Nullable String to, @Nullable String as, boolean appendFirst) {
        this.appendFirst = appendFirst;
        this.as = as;
        this.location = location;
        this.to = to;
    }

    /*
     * Instance Methods
     */

    /**
     * Whether to rearrange the {@code FunctionDelegation} argument names.
     *
     * @return {@code true} if the first {@code FunctionDelegation} argument name should be moved to the end in
     *   {@link FunctionDelegation#getPresentableText()}; {@code false} if the {@code FunctionDelegation} argument names
     *   should remain in given order.
     */
    public boolean appendFirst() {
        return appendFirst;
    }

    /**
     *
     */
    @Nullable
    public String as() {
        return as;
    }

    /**
     * The parts of the {@code defdelegate} call shared across all {@link FunctionDelegation}.
     *
     * @return {@code defdelegate append_first: (false|true), to: (to|?)}
     */
    @Nullable
    @Override
    public String getPresentableText() {
        return "defdelegate append_first: " +
                appendFirst +
                ", to: " +
                to();
    }

    /**
     * The module or anonymous module implied by {@code quote}.
     *
     *
     * @return the modular name
     */
    @Nullable
    @Override
    public String getLocationString() {
        return location;
    }

    /**
     * Returns the icon representing the object.
     *
     * @param unused Used to mean if open/close icons for tree renderer. No longer in use. The parameter is only there for API compatibility reason.
     */
    @Nullable
    @Override
    public Icon getIcon(boolean unused) {
        return Icons.DELEGATION;
    }

    /**
     * Presentable form of {@link #to}.
     *
     * @return {@code to} if it is not {@code null}; {@code "?"} if {@code null};
     */
    @NotNull
    public String to() {
        String presentable;

        if (to != null) {
            presentable = to;
        } else {
            presentable = "?";
        }

        return presentable;
    }
}
