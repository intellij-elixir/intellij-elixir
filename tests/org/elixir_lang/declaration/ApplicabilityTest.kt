package org.elixir_lang.declaration

import org.junit.Assert.assertEquals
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
        assertEquals(Applicability.PRIVATE, remotely(declaration("f", ArityKnowledge.Exact(1), Definer.DEFP)))
    }

    @Test
    fun aRemoteUseOfAPublicDeclarationIsValid() {
        assertEquals(Applicability.VALID, remotely(declaration("f", ArityKnowledge.Exact(1))))
    }

    /** An undecided visibility may be public, so a remote use may reach it. */
    @Test
    fun aRemoteUseOfAnUndecidedDeclarationIsValid() {
        assertEquals(Applicability.VALID, remotely(declaration("f", ArityKnowledge.Exact(1)).copy(capabilities = UNDECIDED_FUNCTION)))
    }

    @Test
    fun aRemoteUseOfAPrivateDeclarationAtAWrongArityStaysWrongArity() {
        assertEquals(Applicability.WRONG_ARITY, remotely(declaration("f", ArityKnowledge.Exact(1), Definer.DEFP), arity = 2))
    }

    @Test
    fun aLocalUseOfAPrivateDeclarationIsValid() {
        assertEquals(
            Applicability.VALID,
            Applicability.of(declaration("f", ArityKnowledge.Exact(1), Definer.DEFP), "f", true, 1, emptyList(), remote = false),
        )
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

    private fun remotely(declaration: Declaration, arity: Int = 1): Applicability? =
        Applicability.of(declaration, declaration.name, true, arity, emptyList(), remote = true)
}
