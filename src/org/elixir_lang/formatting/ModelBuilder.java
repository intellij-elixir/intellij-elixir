package org.elixir_lang.formatting;

import com.intellij.formatting.*;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleSettings;
import com.intellij.psi.codeStyle.CommonCodeStyleSettings;
import com.intellij.psi.tree.TokenSet;
import org.elixir_lang.ElixirLanguage;
import org.elixir_lang.formatter.Block;
import org.elixir_lang.psi.ElixirTypes;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class ModelBuilder implements FormattingModelBuilder {
    private static final TokenSet ADDITION_OPERATION_TOKEN_SET = TokenSet.create(
            ElixirTypes.MATCHED_ADDITION_OPERATION,
            ElixirTypes.UNMATCHED_ADDITION_OPERATION
    );
    private static final TokenSet BLOCK_IDENTIFIER_TOKEN_SET = TokenSet.create(
            ElixirTypes.AFTER,
            ElixirTypes.CATCH,
            ElixirTypes.ELSE,
            ElixirTypes.RESCUE
    );
    private static final TokenSet CAPTURE_NON_NUMERIC_OPERATION_TOKEN_SET = TokenSet.create(
            ElixirTypes.MATCHED_CAPTURE_NON_NUMERIC_OPERATION,
            ElixirTypes.UNMATCHED_CAPTURE_NON_NUMERIC_OPERATION
    );
    private static final boolean DUMP_FORMATTING_AST = false;
    private static final TokenSet MULTIPLICATIVE_OPERATOR_TOKEN_SET = TokenSet.create(ElixirTypes.DIVISION_OPERATOR, ElixirTypes.MULTIPLICATION_OPERATOR);
    private static final TokenSet UNARY_OPERATION_TOKEN_SET = TokenSet.create(
            ElixirTypes.MATCHED_UNARY_OPERATION,
            ElixirTypes.UNMATCHED_UNARY_OPERATION
    );

    @NotNull
    private static SpacingBuilder createSpaceBuilder(CodeStyleSettings settings) {
        CommonCodeStyleSettings elixirCommonSettings = settings.getCommonSettings(ElixirLanguage.INSTANCE);
        org.elixir_lang.code_style.CodeStyleSettings elixirCustomSettings =
                settings.getCustomSettings(org.elixir_lang.code_style.CodeStyleSettings.class);
        // Not using `spacesIf` as `spacing` is needed to override keepLineBreaks
        int aroundArrowOperatorSpaceCount;

        if (elixirCustomSettings.SPACE_AROUND_ARROW_OPERATORS) {
            aroundArrowOperatorSpaceCount = 1;
        } else {
            aroundArrowOperatorSpaceCount = 0;
        }

        return new SpacingBuilder(settings, ElixirLanguage.INSTANCE)
                .after(BLOCK_IDENTIFIER_TOKEN_SET).spaces(1)
                .around(ElixirTypes.AND_WORD_OPERATOR).spaces(1)
                .around(ElixirTypes.AND_SYMBOL_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_AND_OPERATORS)
                .before(ElixirTypes.ARROW_OPERATOR).spaces(aroundArrowOperatorSpaceCount)
                /* Don't keep line breaks, so that pipelines that end with |> can be converted to pipelines that start
                   with |> instead */
                .after(
                        ElixirTypes.ARROW_OPERATOR
                ).spacing(aroundArrowOperatorSpaceCount, aroundArrowOperatorSpaceCount, 0, false, 0)
                .around(ElixirTypes.ASSOCIATION_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_ASSOCIATION_OPERATOR)
                .after(ElixirTypes.AT_OPERATOR).none()
                .withinPair(ElixirTypes.OPENING_BIT, ElixirTypes.CLOSING_BIT).spaceIf(elixirCustomSettings.SPACE_WITHIN_BITS)
                .withinPair(ElixirTypes.OPENING_BRACKET, ElixirTypes.CLOSING_BRACKET).spaceIf(elixirCommonSettings.SPACE_WITHIN_BRACKETS)
                /* From Elixir 1.15.0 `& 1` is `&` applied to `1`, not the capture argument `&1`, so
                   spacing here would change what the code means: `& &1 + &2` is `&(&1 + &2)` but
                   `& & 1 + & 2` is `&(&(1 + &2))`.  Must precede the general CAPTURE_OPERATOR rule
                   below - SpacingBuilder takes the first match. */
                .afterInside(ElixirTypes.CAPTURE_OPERATOR, ElixirTypes.CAPTURE_NUMERIC_OPERATION).none()
                .after(ElixirTypes.CAPTURE_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AFTER_CAPTURE_OPERATOR)
                .afterInside(
                        ElixirTypes.COMMA,
                        ElixirTypes.NO_PARENTHESES_KEYWORDS
                ).spaceIf(elixirCommonSettings.SPACE_AFTER_COMMA, true)
                .before(ElixirTypes.COMMA).spaceIf(elixirCommonSettings.SPACE_BEFORE_COMMA)
                .after(ElixirTypes.COMMA).spaceIf(elixirCommonSettings.SPACE_AFTER_COMMA)
                .around(ElixirTypes.COMPARISON_OPERATOR).spaceIf(elixirCommonSettings.SPACE_AROUND_EQUALITY_OPERATORS)
                .withinPair(ElixirTypes.OPENING_CURLY, ElixirTypes.CLOSING_CURLY).spaceIf(elixirCommonSettings.SPACE_WITHIN_BRACES)
                .around(ElixirTypes.DOT_OPERATOR).none()
                .after(ElixirTypes.FN).spaces(1)
                .around(ElixirTypes.ADDITION_OPERATOR).spaceIf(elixirCommonSettings.SPACE_AROUND_ADDITIVE_OPERATORS)
                .around(ElixirTypes.SUBTRACTION_OPERATOR).spaceIf(elixirCommonSettings.SPACE_AROUND_ADDITIVE_OPERATORS)
                .aroundInside(
                        // Cannot contain `ElixirTypes.DUAL_OPERATOR` because a space makes them invalid.
                        // Cannot contain `ElixirTypes.NOT_OPERATOR` because it MUST have a space.
                        ElixirTypes.UNARY_OPERATOR,
                        UNARY_OPERATION_TOKEN_SET
                ).spaceIf(elixirCommonSettings.SPACE_AROUND_UNARY_OPERATOR)
                .after(ElixirTypes.KEYWORD_PAIR_COLON).spaces(1)
                .around(ElixirTypes.IN_MATCH_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_IN_MATCH_OPERATORS)
                .around(ElixirTypes.IN_OPERATOR).spaces(1)
                .around(ElixirTypes.MATCH_OPERATOR).spaceIf(elixirCommonSettings.SPACE_AROUND_ASSIGNMENT_OPERATORS)
                /* This isn't precisely strict enough as there's no check that there's a name or qualified name to the
                   left of `/` and an integer to the right of `/` before no space is allowed */
                .aroundInside(ElixirTypes.DIVISION_OPERATOR, CAPTURE_NON_NUMERIC_OPERATION_TOKEN_SET).none()
                .around(
                        MULTIPLICATIVE_OPERATOR_TOKEN_SET
                ).spaceIf(elixirCommonSettings.SPACE_AROUND_MULTIPLICATIVE_OPERATORS)
                .before(ElixirTypes.NO_PARENTHESES_KEYWORDS).spaces(1)
                .after(ElixirTypes.NOT_OPERATOR).spaces(1)
                .around(ElixirTypes.OR_WORD_OPERATOR).spaces(1)
                .around(ElixirTypes.OR_SYMBOL_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_OR_OPERATORS)
                .withinPair(ElixirTypes.OPENING_PARENTHESIS, ElixirTypes.CLOSING_PARENTHESIS).spaceIf(elixirCommonSettings.SPACE_WITHIN_PARENTHESES)
                .around(ElixirTypes.PIPE_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_PIPE_OPERATOR)
                .around(ElixirTypes.RANGE_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_RANGE_OPERATOR)
                .around(ElixirTypes.RELATIONAL_OPERATOR).spaceIf(elixirCommonSettings.SPACE_AROUND_RELATIONAL_OPERATORS)
                .around(ElixirTypes.STAB_OPERATOR).spaceIf(elixirCommonSettings.SPACE_AROUND_LAMBDA_ARROW)
                .around(ElixirTypes.THREE_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_THREE_OPERATOR)
                .around(ElixirTypes.TWO_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_TWO_OPERATORS)
                .around(ElixirTypes.TYPE_OPERATOR).spaceIf(elixirCustomSettings.SPACE_AROUND_TYPE_OPERATOR)
                .around(ElixirTypes.WHEN_OPERATOR).spaces(1);
    }

    // @see com.jetbrains.python.formatter.PythonFormattingModelBuilder
    private static void printAST(ASTNode node, int indent) {
        ASTNode sibling = node;

        while (sibling != null) {
            for (int i = 0; i < indent; i++) {
                System.out.print(" ");
            }

            System.out.println(sibling.toString() + " " + sibling.getTextRange().toString());
            printAST(sibling.getFirstChildNode(), indent + 2);
            sibling = sibling.getTreeNext();
        }
    }

    @Override
    public @NotNull FormattingModel createModel(@NotNull FormattingContext formattingContext) {
        PsiElement element = formattingContext.getPsiElement();
        PsiFile containingFile = element.getContainingFile();

        if (DUMP_FORMATTING_AST) {
            System.out.println("AST tree for " + containingFile.getName() + ":");
            printAST(containingFile.getNode(), 0);
        }

        CodeStyleSettings settings = formattingContext.getCodeStyleSettings();

        Block block = new Block(
                element.getNode(),
                createSpaceBuilder(settings),
                formattingContext.getFormattingRange()
        );

        if (DUMP_FORMATTING_AST) {
            FormattingModelDumper.dumpFormattingModel(block, 2, System.out);
        }

        return FormattingModelProvider.createFormattingModelForPsiFile(containingFile, block, settings);
    }

    /**
     * Returns the TextRange which should be processed by the formatter in order to calculate the
     * indent for a new line when a line break is inserted at the specified offset.
     *
     * @param file            the file in which the line break is inserted.
     * @param offset          the line break offset.
     * @param elementAtOffset the parameter at {@code offset}
     * @return the range to reformat, or null if the default range should be used
     */
    @Nullable
    @Override
    public TextRange getRangeAffectingIndent(PsiFile file, int offset, ASTNode elementAtOffset) {
        return null;
    }
}
