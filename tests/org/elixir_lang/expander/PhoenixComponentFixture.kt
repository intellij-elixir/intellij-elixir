package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangMap
import com.intellij.openapi.util.io.FileUtil
import java.io.File

/** A Mix project of `Phoenix.Component` modules, and of modules that each write `~p` their own way, compiled by Mix. */
internal object PhoenixComponentFixture {
    val FIXTURE: File = File("testData/org/elixir_lang/expander/phoenix_component").absoluteFile

    /**
     * Compiled once for the JVM, since compiling LiveView takes most of a minute, and a failure kept, not compiled again
     * for each test; `null` where the leg has no lock.
     */
    private val compiling: Result<MixFixture?> by lazy { runCatching(::compile) }

    /** The fixture compiled, with its dependencies, and what Elixir's oracle script wrote. */
    val compiled: MixFixture? get() = compiling.getOrThrow()

    /** Each module of [compiled]'s `routes/`, by its file's name, with what Elixir's compile of it gave. */
    fun forms(compiled: MixFixture): List<Pair<String, OtpErlangMap>> {
        val oracle = etf(File(compiled.oracle, "routes.etf")) as OtpErlangMap

        return File(compiled.project, "routes").listFiles()!!.map { it.nameWithoutExtension }.sorted()
            .map { it to oracle.get(OtpErlangBinary(it.toByteArray())) as OtpErlangMap }
    }

    private fun compile(): MixFixture? {
        if (!hasLegLock(FIXTURE)) return null

        val fixture = MixFixture("phoenix-component-fixture", "phoenixComponentFixture", "phoenix_live_view", "phoenix_component_fixture")

        FileUtil.copyDir(FIXTURE, fixture.project)
        fixture.compile()
        fixture.runOracle("PHOENIX_COMPONENT_ORACLE")

        return fixture
    }
}
