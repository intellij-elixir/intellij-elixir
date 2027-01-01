package org.elixir_lang.declaration

import org.elixir_lang.psi.ArityInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ApplicabilityTest {
    @Test
    fun validIsTheWalksFlag() {
        assertEquals(Applicability.VALID, Applicability.of(declaration("f", ArityKnowledge.Exact(1)), "f", true))
    }

    @Test
    fun validEvenUnderAnotherName() {
        assertEquals(Applicability.VALID, Applicability.of(declaration("bar", ArityKnowledge.Exact(1)), "foo", true))
    }

    @Test
    fun validEvenWhenTheAritiesAreUnknown() {
        assertEquals(Applicability.VALID, Applicability.of(declaration("f", ArityKnowledge.Unknown), "f", true))
    }

    @Test
    fun invalidAtTheUsesNameIsWrongArity() {
        for (arity in listOf(ArityKnowledge.Exact(2), ArityKnowledge.Range(2, 3), ArityKnowledge.Open(2))) {
            assertEquals(
                arity.toString(),
                Applicability.WRONG_ARITY,
                Applicability.of(declaration("f", arity), "f", false)
            )
        }
    }

    @Test
    fun invalidWithUnknownAritiesIsOpaque() {
        assertEquals(Applicability.OPAQUE, Applicability.of(declaration("f", ArityKnowledge.Unknown), "f", false))
    }

    @Test
    fun aPrivateDeclarationIsNeverPrivateToAUseNotKnownRemote() {
        assertEquals(
            listOf(Applicability.VALID, Applicability.WRONG_ARITY),
            listOf(true, false).map {
                Applicability.of(declaration("f", ArityKnowledge.Exact(1), Definer.DEFP), "f", it)
            }
        )
    }

    @Test
    fun aNameTheUseOnlyStartsIsNoCandidate() {
        for (arity in listOf(ArityKnowledge.Exact(1), ArityKnowledge.Unknown)) {
            assertNull(arity.toString(), Applicability.of(declaration("fun", arity), "f", false))
        }
    }

    @Test
    fun aRemoteUseOfAPrivateDeclarationIsPrivate() {
        assertEquals(Applicability.PRIVATE, used(Definer.DEFP.capabilities))
    }

    @Test
    fun aRemoteUseOfAPublicDeclarationIsValid() {
        assertEquals(Applicability.VALID, used())
    }

    /** An undecided visibility may be public, so a remote use may reach it. */
    @Test
    fun aRemoteUseOfAnUndecidedDeclarationIsValid() {
        assertEquals(Applicability.VALID, used(UNDECIDED_FUNCTION))
    }

    @Test
    fun aRemoteUseOfAPrivateDeclarationAtAWrongArityStaysWrongArity() {
        assertEquals(Applicability.WRONG_ARITY, used(Definer.DEFP.capabilities, arity = 2))
    }

    @Test
    fun aLocalUseOfAPrivateDeclarationIsValid() {
        assertEquals(Applicability.VALID, used(Definer.DEFP.capabilities, remote = false))
    }

    @Test
    fun anUnrequiredUseOfAMacroIsUnrequired() {
        assertEquals(Applicability.UNREQUIRED, used(Definer.DEFMACRO.capabilities, unrequired = true))
    }

    @Test
    fun anUnrequiredUseOfAFunctionIsValid() {
        assertEquals(Applicability.VALID, used(unrequired = true))
    }

    @Test
    fun anUnrequiredUseOfAPrivateMacroIsPrivate() {
        assertEquals(Applicability.PRIVATE, used(Definer.DEFMACROP.capabilities, unrequired = true))
    }

    @Test
    fun anUnrequiredUseOfAMacroAtAWrongArityStaysWrongArity() {
        assertEquals(Applicability.WRONG_ARITY, used(Definer.DEFMACRO.capabilities, arity = 2, unrequired = true))
    }

    @Test
    fun anUnrequiredMacroIsNotAdmitted() {
        assertFalse(Applicability.UNREQUIRED.admitted)
    }

    @Test
    fun remotelyCallableIsEverythingButPrivate() {
        val expected = mapOf(
            Definer.DEF.capabilities to true,
            Definer.DEFP.capabilities to false,
            UNDECIDED_FUNCTION to true,
            Definer.DEFMACRO.capabilities to true,
            Definer.DEFMACROP.capabilities to false,
        )

        assertEquals(expected, expected.keys.associateWith(Applicability::remotelyCallable))
    }

    @Test
    fun aUseOfAnyNameAtAnyArityMayReachEveryArity() {
        for (arity in listOf(ArityKnowledge.Exact(2), ArityKnowledge.Range(0, 1), ArityKnowledge.Unknown)) {
            assertEquals(arity.toString(), Applicability.OPAQUE, ofAnyName(arity))
        }
    }

    @Test
    fun aUseOfAnyNameAtAnyArityReachesNothingAnImportLeavesOut() {
        assertEquals(Applicability.WRONG_ARITY, ofAnyName(ArityKnowledge.Exact(1), admitted = false))
    }

    @Test
    fun aUseOfAnyNameAtAnyArityReachesWhatADelegationPassesOn() {
        assertEquals(
            listOf(Applicability.OPAQUE, Applicability.WRONG_ARITY),
            listOf(1, 2).map { ofAnyName(ArityKnowledge.Exact(1), crossed = listOf(ArityKnowledge.Exact(it))) },
        )
    }

    @Test
    fun aUseOfTwoArgumentsOrMoreReachesWhatTakesSome() {
        val undecidedOfTwo = mapOf(
            ArityKnowledge.Exact(1) to false,
            ArityKnowledge.Exact(2) to true,
            ArityKnowledge.Exact(3) to true,
            ArityKnowledge.Range(0, 1) to false,
            ArityKnowledge.Range(1, 2) to true,
            ArityKnowledge.Unknown to true,
        )

        for ((declared, undecided) in undecidedOfTwo) {
            val expected = if (undecided) Applicability.OPAQUE else Applicability.WRONG_ARITY
            val named = Applicability.of(declaration("f", declared), "f", true, TWO_OR_MORE, emptyList(), remote = true)

            assertEquals(declared.toString(), expected, named)
            assertEquals(declared.toString(), expected, ofAnyName(declared, arity = TWO_OR_MORE))
        }
    }

    @Test
    fun aUseOfTwoArgumentsOrMoreReachesWhatADelegationThatTakesSomePassesOn() {
        val applicabilityByCrossed = listOf(1 to 1, 2 to 2, 2 to 1).map { (head, declared) ->
            ofAnyName(ArityKnowledge.Exact(declared), arity = TWO_OR_MORE, crossed = listOf(ArityKnowledge.Exact(head)))
        }

        assertEquals(listOf(Applicability.WRONG_ARITY, Applicability.OPAQUE, Applicability.WRONG_ARITY), applicabilityByCrossed)
    }

    @Test
    fun aUseOfAnyArityReachesNothingAnImportLeavesOut() {
        for (arity in listOf(ArityInterval.ANY, TWO_OR_MORE)) {
            val applicability = Applicability.of(declaration("f", ArityKnowledge.Exact(2)), "f", false, arity, emptyList(), remote = false)

            assertEquals(arity.toString(), Applicability.WRONG_ARITY, applicability)
        }
    }

    @Test
    fun aUseOfAnyArityReachesNoDeclarationOfAnotherName() =
        assertNull(Applicability.of(declaration("g", ArityKnowledge.Exact(2)), "f", false, TWO_OR_MORE, emptyList(), remote = false))

    @Test
    fun aPrivateDeclarationIsPrivateToAUseFromOutsideWhoseArityOrItsOwnIsUnknown() {
        for ((declared, arity) in listOf(ArityKnowledge.Exact(2) to TWO_OR_MORE, ArityKnowledge.Unknown to ArityInterval.exactly(1))) {
            val hidden = declaration("f", declared, Definer.DEFP)

            assertEquals(
                listOf(Applicability.PRIVATE, Applicability.OPAQUE),
                listOf(true, false).map { Applicability.of(hidden, "f", true, arity, emptyList(), remote = it) },
            )
        }
    }

    private fun ofAnyName(
        declared: ArityKnowledge,
        admitted: Boolean = true,
        arity: ArityInterval = ArityInterval.ANY,
        crossed: List<ArityKnowledge> = emptyList(),
    ): Applicability? = Applicability.ofAnyName(declaration("f", declared), searched = null, admitted, arity, crossed)

    /** A use of `f/1`, declared with [capabilities], at [arity] arguments. */
    private fun used(
        capabilities: Capabilities = Definer.DEF.capabilities,
        arity: Int = 1,
        remote: Boolean = true,
        unrequired: Boolean = false,
    ): Applicability? {
        val declaration = declaration("f", ArityKnowledge.Exact(1)).copy(capabilities = capabilities)

        return Applicability.of(declaration, "f", true, ArityInterval.exactly(arity), emptyList(), remote, unrequired)
    }

    private companion object {
        val TWO_OR_MORE = ArityInterval(2)
    }
}
