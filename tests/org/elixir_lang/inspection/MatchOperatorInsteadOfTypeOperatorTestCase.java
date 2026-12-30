package org.elixir_lang.inspection;

import org.elixir_lang.PlatformTestCase;

public class MatchOperatorInsteadOfTypeOperatorTestCase extends PlatformTestCase {
    public void testMatchOperator() {
        myFixture.configureByFiles("match_operator.ex");
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.checkHighlighting();
    }

    public void testParenthesizedMatchOperator() {
        myFixture.configureByFiles("parenthesized_match_operator.ex");
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.checkHighlighting();
    }

    public void testMatchOperatorBeforeUnion() {
        myFixture.configureByFiles("match_operator_before_union.ex");
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.checkHighlighting();
    }

    public void testMatchOperatorBeforeWhen() {
        myFixture.configureByFiles("match_operator_before_when.ex");
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.checkHighlighting();
    }

    public void testMatchOperatorOfEachTypespec() {
        myFixture.configureByFiles("match_operator_of_each_typespec.ex");
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.checkHighlighting();
    }

    public void testNoMatchOperatorForTheTypeOperator() {
        myFixture.configureByFiles("no_match_operator_for_the_type_operator.ex");
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.checkHighlighting();
    }

    public void testQuickFixBeforeUnion() {
        checkQuickFix("@type status <caret>= :ok | :error", "@type status :: :ok | :error");
    }

    public void testQuickFixBeforeWhen() {
        checkQuickFix("@type pair(a) <caret>= {a, b} when b: term", "@type pair(a) :: {a, b} when b: term");
    }

    public void testQuickFixOfSpec() {
        checkQuickFix("@spec status(atom) <caret>= term", "@spec status(atom) :: term");
    }

    private void checkQuickFix(String before, String after) {
        myFixture.configureByText("status.ex", before);
        myFixture.enableInspections(new MatchOperatorInsteadOfTypeOperator());
        myFixture.launchAction(myFixture.findSingleIntention("Replace `=` in keyword pair with `::`"));
        myFixture.checkResult(after);
    }

    @Override
    protected String getTestDataPath() {
        return "testData/org/elixir_lang/inspection/match_operator_instead_of_type_operator_test_case";
    }
}
