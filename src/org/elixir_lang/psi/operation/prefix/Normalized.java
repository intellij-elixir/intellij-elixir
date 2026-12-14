package org.elixir_lang.psi.operation.prefix;

import com.intellij.psi.PsiElement;
import org.elixir_lang.psi.Quotable;
import org.elixir_lang.psi.operation.Prefix;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import static org.elixir_lang.psi.operation.Normalized.operatorIndex;

/**
 * Canonical children of a {@link Prefix}, which converts an errors in the operands to `null`
 */
public class Normalized {
    /*
     *
     * Static Methods
     *
     */

    /*
     * Public Static Methods
     */

    @Contract(pure = true)
    @Nullable
    public static Quotable operand(@NotNull Prefix prefix) {
        PsiElement[] children = prefix.getChildren();

        return org.elixir_lang.psi.operation.infix.Normalized.rightOperand(children, operatorIndex(children));
    }
}
