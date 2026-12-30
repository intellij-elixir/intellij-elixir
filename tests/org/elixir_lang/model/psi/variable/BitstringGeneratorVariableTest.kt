package org.elixir_lang.model.psi.variable

/** Every name that a bitstring generator matches, `<<r::8, g::8 <- pixels>>`, is a variable. */
class BitstringGeneratorVariableTest : MarkedVariablesTestCase() {
    fun testDoKeyword() = assertRows(inFunction("run(3!)", "for <<1!::8, 2!::8 <- 3>>, do: {1, 2}"))

    fun testDoBlock() = assertRows(inFunction("run(3!)", "for <<1!::8, 2!::8 <- 3>> do\n  {1, 2}\nend"))

    fun testSize() = assertRows(inFunction("run(3!)", "for <<1!::size(7), 2!::9 <- 3>>, do: {2, f(1)}"))

    fun testReduce() = assertRows(
        inFunction("run(3!)", "for <<1!::8, 2!::8 <- 3>>, reduce: [] do\n  acc -> [{1, 2} | acc]\nend")
    )

    fun testFilterGeneratorAndInto() = assertRows(
        inFunction("run(3!)", "for <<1!::8, 2!::8 <- 3>>, 1 > 5, x <- f(2), into: <<>>, do: <<1, 2, x>>")
    )

    fun testGeneratorBefore() = assertRows(inFunction("run(3!)", "for 1! <- 3, <<2!::8, x::8 <- 1>>, do: {2, x}"))

    fun testNestedBitstring() = assertRows(inFunction("run(3!)", "for <<(<<1!::8>>), 2!::8 <- 3>>, do: {1, 2}"))

    fun testParameterOfTheSameName() = assertRows(inFunction("run(4!, 3!)", "for <<1!::8, 2!::8 <- 3>>, do: {1, 2}\n4"))

    fun testValueReadsAParameterTheGeneratorBindsAgain() =
        assertRows(inFunction("run(4!)", "for <<1!::8, 2!::8 <- 4>>, do: {1, 2}\n4"))

    fun testSecondGeneratorBindsTheFirstsNameAgain() =
        assertRows(inFunction("run(3!)", "for <<1!::8, 2!::8 <- 3>>, <<4!::8, x::8 <- 1>>, do: {4, x, 2}"))

    fun testSegmentsSizeReadsAnEarlierSegment() = assertRows(
        inFunction("run(3!)", "for <<1!::8, 2!::binary-size(1), x::8 <- 3>>, do: {1, 2, x}"),
        inFunction("run(3!)", "for <<1!::8, 2!::binary-size(1) <- 3>>, do: {1, 2}"),
        inFunction("run(4!, 3!)", "for <<1!::8, 2!::binary-size(1), x::8 <- 3>>, do: {1, 2, x}\n4"),
        inFunction("run(4!, 3!)", "for <<1!::8, 2!::binary-size(1) <- 3>>, do: {1, 2}\n4"),
    )

    fun testNameWrittenTwice() = assertRows(inFunction("run(3!)", "for <<1!::8, 1b!::8 <- 3>>, do: 1"))

    fun testPin() = assertRows(inFunction("run(1!, 3!)", "for <<^1::8, 2!::8 <- 3>>, do: {1, 2}"))

    fun testOtherBitstringsAndGenerators() = assertRows(
        inFunction("run(3!)", "for <<1! <- 3>>, do: 1"),
        inFunction("run(3!)", "for <<1!::8>> <- 3, do: 1"),
        inFunction("run(3!)", "with <<1!::8, 2!::8>> <- 3, do: {1, 2}"),
    )
}
