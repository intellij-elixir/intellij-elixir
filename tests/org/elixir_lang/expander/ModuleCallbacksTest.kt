package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangTuple
import org.elixir_lang.expander.ModuleExports.Behaviour
import org.elixir_lang.expander.ModuleExports.OptionalCallbacks

/**
 * The callbacks and the optional callbacks the leg's [Exports] gives for each module in its Elixir and OTP ebins, against
 * what `behaviour_info/1` returns when the leg loads it, in its order. A module the leg reads as having none must have no
 * `behaviour_info/1`; one it can't read is left out, as is one the node can't load, which the failure lists.
 */
class ModuleCallbacksTest : ProbeTestCase() {
    fun testEveryBehaviourTheLegReadsGivesTheCallbacksElixirDoes() {
        val (read, probed, unloaded) = compared()

        assertEquals("behaviours compared (the node loads no $unloaded)", emptyList<String>(), mismatches(read, probed))
        assertTrue("Elixir's and OTP's behaviours are compared: ${read.keys}", "Elixir.Access" in read && "gen_server" in read)
    }

    fun testALostCallbackIsAMismatch() {
        val (read, probed) = compared()
        val module = read.entries.first { it.value.callbacks.size > 1 }
        val lost = module.value.copy(callbacks = module.value.callbacks.dropLast(1))

        assertEquals(listOf(module.key), mismatches(read + (module.key to lost), probed).map { it.substringBefore(":") })
    }

    fun testABehaviourOnlyOneSideHasIsAMismatch() {
        val (read, probed) = compared()
        val module = read.keys.first()

        assertEquals(
            listOf("$module: read null, Elixir gives ${probed[module]}"),
            mismatches(read - module, probed),
        )
        assertEquals(
            listOf("$module: read ${read[module]}, Elixir gives null"),
            mismatches(read, probed - module),
        )
    }

    /** An Elixir module always keeps its `@callback`s; an Erlang one whose `behaviour_info/1` is written out has none. */
    fun testOnlyAnErlangBehaviourIsUnreadable() {
        val unreadable = modules().filter { behaviour(it) == Behaviour.Unreadable }

        assertEquals("unreadable Elixir behaviours", emptyList<String>(), unreadable.filter { it.startsWith("Elixir.") })
    }

    /** What the leg read and the node probed, for each module the leg reads and the node loads. */
    private data class Compared(
        val read: Map<String, Behaviour.Callbacks>,
        val probed: Map<String, Behaviour.Callbacks>,
        val unloaded: Set<String>,
    )

    /**
     * The callbacks read, and those probed, for every readable module. A module the leg can't read is not compared, and
     * one the node can't load is [Compared.unloaded].
     */
    private fun compared(): Compared {
        val present = modules()
        val unreadable = present.filter { behaviour(it) == Behaviour.Unreadable }.toSet()
        val (probed, unloaded) = probed(present)

        return Compared(
            readCallbacks().filterKeys { it !in unloaded },
            probed.filterKeys { it !in unreadable },
            unloaded,
        )
    }

    private fun modules(): List<String> = legModules().sorted().filter { legExports.of(it) is ModuleExports.Present }

    private fun behaviour(module: String) = (legExports.of(module) as ModuleExports.Present).behaviour

    /** Each readable behaviour. */
    private fun readCallbacks(): Map<String, Behaviour.Callbacks> =
        modules().mapNotNull { module -> (behaviour(module) as? Behaviour.Callbacks)?.let { module to it } }.toMap()

    /**
     * Each of [modules] the quoter's node loads that has `behaviour_info/1`, with what that gives, and those it doesn't
     * load: an OTP application off the node's code path isn't loaded.
     */
    private fun probed(modules: List<String>): Pair<Map<String, Behaviour.Callbacks>, Set<String>> {
        // Names are binaries made atoms at run time: a quoted atom per module makes the compiler warn once for each.
        val list = modules.sorted().joinToString(", ") { "\"$it\"" }
        val compiled = harness.compileSource(
            """
            for name <- [$list] do
              m = String.to_atom(name)

              cond do
                not Code.ensure_loaded?(m) -> IntellijElixir.Quoter.Probe.send(__ENV__, {m, :unloaded})
                function_exported?(m, :behaviour_info, 1) ->
                  IntellijElixir.Quoter.Probe.send(__ENV__, {m, {m.behaviour_info(:callbacks), m.behaviour_info(:optional_callbacks)}})
                true -> :ok
              end
            end
            """.trimIndent(),
        )

        assertEquals("probe compile status", OtpErlangAtom("ok"), compiled.status)

        val answers = compiled.messages.map { message ->
            val (module, callbacks) = (message as OtpErlangTuple).elements()

            (module as OtpErlangAtom).atomValue() to callbacks
        }
        val unloaded = answers.filter { it.second is OtpErlangAtom }.map { it.first }.toSet()
        val probed = answers.filter { it.second is OtpErlangTuple }.associate { (module, answer) ->
            val (callbacks, optional) = (answer as OtpErlangTuple).elements().map(::nameArities)

            module to Behaviour.Callbacks(callbacks, OptionalCallbacks.Known(optional))
        }

        return probed to unloaded
    }

    /** The modules whose [read] behaviour differs from the [probed] one. */
    private fun mismatches(read: Map<String, Behaviour.Callbacks>, probed: Map<String, Behaviour.Callbacks>): List<String> =
        (read.keys + probed.keys).sorted().mapNotNull { module ->
            val ours = read[module]
            val theirs = probed[module]

            if (ours == theirs) null else "$module: read $ours, Elixir gives $theirs"
        }
}
