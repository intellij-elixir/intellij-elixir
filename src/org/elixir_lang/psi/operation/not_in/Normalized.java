package org.elixir_lang.psi.operation.not_in;

import com.intellij.psi.PsiElement;
import org.elixir_lang.psi.Operator;
import org.elixir_lang.psi.Quotable;
import org.elixir_lang.psi.operation.NotIn;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Canonical children of an {@link org.elixir_lang.psi.operation.NotIn}, which converts any errors in the operands to `null`
 */
public class Normalized {
    @Contract(pure = true)
    @Nullable
    public static Quotable leftOperand(@NotNull NotIn notIn) {
        PsiElement[] children = notIn.getChildren();
        return leftOperand(children);
    }

    @Contract(pure = true)
    @Nullable
    public static Quotable leftOperand(@NotNull PsiElement[] children) {
        return org.elixir_lang.psi.operation.infix.Normalized.leftOperand(children, leftOperatorIndex(children));
    }

    @Contract(pure = true)
    public static int leftOperatorIndex(@NotNull PsiElement[] children) {
        int operatorIndex = -1;
        for (int i = 0; i < children.length; i++) {
            if (children[i] instanceof Operator) {
                operatorIndex = i;
                break;
            }
        }

        assert operatorIndex != -1;

        return operatorIndex;
    }

    @Contract(pure = true)
    @Nullable
    public static Quotable rightOperand(@NotNull NotIn notIn) {
        PsiElement[] children = notIn.getChildren();

        return rightOperand(children);
    }

    @Contract(pure = true)
    @Nullable
    public static Quotable rightOperand(@NotNull PsiElement[] children) {
        return org.elixir_lang.psi.operation.infix.Normalized.rightOperand(children, rightOperatorIndex(children));
    }

    @Contract(pure = true)
    public static int rightOperatorIndex(@NotNull PsiElement[] children) {
        int operatorIndex = -1;

        for (int i = children.length - 1; i >= 0; i--) {
            if (children[i] instanceof Operator) {
                operatorIndex = i;
                break;
            }
        }

        assert operatorIndex != -1;

        return operatorIndex;
    }
}
