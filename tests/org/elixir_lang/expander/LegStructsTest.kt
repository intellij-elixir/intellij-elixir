package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangList
import org.elixir_lang.language_level.ElixirLanguageFeature.DEFSTRUCT_BIND_QUOTED
import org.junit.Assert.assertEquals
import org.junit.Test

/** [legStructs] read from the leg's beams, whose struct metadata takes the shape the leg's Elixir writes. */
class LegStructsTest {
    @Test
    fun `a struct with enforced keys`() {
        val version = legStructs.of("Elixir.Version")

        assertEquals(
            ModuleStruct.Present(
                setOf("major", "minor", "patch", "pre", "build"),
                Enforced.Known(setOf("major", "minor", "patch")),
                VERSION_DEFAULTS,
            ),
            version
        )
        assertEquals(VERSION_DEFAULTS, (version as ModuleStruct.Present).defaults)
        if (RECORDS_ORDER) assertEquals(VERSION_DEFAULTS.keys.toList(), version.fields.toList())
    }

    @Test
    fun `a struct without enforced keys`() {
        val uri = legStructs.of("Elixir.URI") as ModuleStruct.Present

        assertEquals(Enforced.Known(emptySet()), uri.enforced)
        assertEquals(true, "host" in uri.fields)
        assertEquals(false, "__struct__" in uri.fields)
        assertEquals(uri.fields.associateWith { NIL }, uri.defaults)
        if (RECORDS_ORDER) {
            assertEquals(listOf("scheme", "authority", "userinfo", "host", "port", "path", "query", "fragment"), uri.fields.toList())
        }
    }

    @Test
    fun `a module without a struct`() {
        assertEquals(ModuleStruct.Absent, legStructs.of("Elixir.Enum"))
        assertEquals(ModuleStruct.Absent, legStructs.of("lists"))
        assertEquals(ModuleStruct.Absent, legStructs.of("Elixir.NoSuchModule"))
    }

    private companion object {
        val NIL = OtpErlangAtom("nil")
        val VERSION_DEFAULTS = mapOf("major" to NIL, "minor" to NIL, "patch" to NIL, "pre" to OtpErlangList(), "build" to NIL)

        /** Up to 1.13 a struct's fields are recorded as a map, which keeps no order. */
        val RECORDS_ORDER = DEFSTRUCT_BIND_QUOTED.isSufficient(legLevel())
    }
}
