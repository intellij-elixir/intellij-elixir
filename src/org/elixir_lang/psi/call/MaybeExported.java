package org.elixir_lang.psi.call;

import com.intellij.psi.PsiElement;
import com.intellij.psi.ResolveState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * An maybe exported call definition in a source or compiled module
 */
public interface MaybeExported extends PsiElement {
    int UNEXPORTED_ARITY = -1;

    /**
     * The arity of the function or macro that was exported into the compiled .beam file OR the name of {@code def} or
     * {@code defmacro} in the decompiled source.
     */
    int exportedArity(@NotNull ResolveState state);

    /**
     * The name that was exported into the compiled .beam file OR the name of {@code def} or {@code defmacro} in the
     * decompiled source.
     */
    @Nullable
    String exportedName();

    /**
     *
     * @return {@code true} if {@code def} or {@code defmacro}
     */
    boolean isExported();
}
