package org.elixir_lang.sdk.elixir

import com.intellij.openapi.module.Module
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.read
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Inherited
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment.Entry.Named
import org.elixir_lang.sdk.elixir.UmbrellaSdkChanges.Answer

/**
 * What Apply does with the umbrella `hub` and its app `alpha`, for each SDK either had and would have.
 *
 * An SDK is `-` the project's; `X` or `Y` one of its own; `?` one of its own that isn't found, missing all along or removed
 * in the dialog; `B` a broken one. `XY` is a change from `X` to `Y`. A module added in the dialog had `-`.
 *
 * An answer is the SDK `alpha` ends on, or a refusal: `n`, no SDK to give it; `c`, change it on `hub`; `b`, a broken SDK.
 */
class UmbrellaSdkChangesTest : HeavyTestCase() {
    private lateinit var hub: Module
    private lateinit var alpha: Module
    private lateinit var web: Module

    override fun setUp() {
        super.setUp()
        hub = elixirModule("hub")
        alpha = elixirModule("alpha")
        web = elixirModule("web")
    }

    fun testEveryChangeOfAnUmbrellaAndItsApp() {
        val wrong = listOf(
            wrongIn(
                "an app already, no project SDK", from = hub, projectSdk = '-', """
                       -- X- Y- ?-  -X XX YX ?X  -Y XY YY ?Y  -? X? Y? ??
                   --  -  -  -  -   c  c  c  c   c  c  c  c   c  c  c  c
                   X-  -  -  -  -   n  -  n  n   n  n  n  n   -  -  -  -
                   Y-  -  -  -  -   n  n  n  n   n  n  -  n   -  -  -  -
                   ?-  -  -  -  -   n  n  n  n   n  n  n  n   -  -  -  -
                   -X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   XX  c  c  c  c   X  X  X  X   c  c  c  c   c  c  c  c
                   YX  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   ?X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   -Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   XY  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   YY  c  c  c  c   c  c  c  c   Y  Y  Y  Y   c  c  c  c
                   ?Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   -?  ?  ?  ?  ?   n  n  n  n   n  n  n  n   ?  ?  ?  ?
                   X?  ?  ?  ?  ?   n  ?  n  n   n  n  n  n   ?  ?  ?  ?
                   Y?  ?  ?  ?  ?   n  n  n  n   n  n  ?  n   ?  ?  ?  ?
                   ??  c  c  c  c   c  c  c  c   c  c  c  c   ?  ?  ?  ?
                """,
            ),
            wrongIn(
                "an app already, a project SDK", from = hub, projectSdk = 'P', """
                       -- X- Y- ?-  -X XX YX ?X  -Y XY YY ?Y  -? X? Y? ??
                   --  -  -  -  -   c  c  c  c   c  c  c  c   c  c  c  c
                   X-  -  -  -  -   -  -  -  -   -  -  -  -   -  -  -  -
                   Y-  -  -  -  -   -  -  -  -   -  -  -  -   -  -  -  -
                   ?-  -  -  -  -   -  -  -  -   -  -  -  -   -  -  -  -
                   -X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   XX  c  c  c  c   X  X  X  X   c  c  c  c   c  c  c  c
                   YX  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   ?X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   -Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   XY  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   YY  c  c  c  c   c  c  c  c   Y  Y  Y  Y   c  c  c  c
                   ?Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   -?  ?  n  n  n   n  n  n  n   n  n  n  n   ?  ?  ?  ?
                   X?  n  n  n  n   n  ?  n  n   n  n  n  n   ?  ?  ?  ?
                   Y?  n  n  n  n   n  n  n  n   n  n  ?  n   ?  ?  ?  ?
                   ??  c  c  c  c   c  c  c  c   c  c  c  c   ?  ?  ?  ?
                """,
            ),
            wrongIn(
                "comes under hub from no umbrella, no project SDK", from = null, projectSdk = '-', """
                       -- X- Y- ?-  -X XX YX ?X  -Y XY YY ?Y  -? X? Y? ??
                   --  -  -  -  -   c  c  c  c   c  c  c  c   c  c  c  c
                   X-  -  -  -  -   n  -  n  n   n  n  n  n   -  -  -  -
                   Y-  -  -  -  -   n  n  n  n   n  n  -  n   -  -  -  -
                   ?-  -  -  -  -   n  n  n  n   n  n  n  n   -  -  -  -
                   -X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   XX  X  X  X  X   X  X  X  X   c  c  c  c   c  c  c  c
                   YX  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   ?X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   -Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   XY  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   YY  Y  Y  Y  Y   c  c  c  c   Y  Y  Y  Y   c  c  c  c
                   ?Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   -?  ?  ?  ?  ?   n  n  n  n   n  n  n  n   ?  ?  ?  ?
                   X?  ?  ?  ?  ?   n  ?  n  n   n  n  n  n   ?  ?  ?  ?
                   Y?  ?  ?  ?  ?   n  n  n  n   n  n  ?  n   ?  ?  ?  ?
                   ??  ?  ?  ?  ?   c  c  c  c   c  c  c  c   ?  ?  ?  ?
                """,
            ),
            wrongIn(
                "comes under hub from the umbrella web, a project SDK", from = web, projectSdk = 'P', """
                       -- X- Y- ?-  -X XX YX ?X  -Y XY YY ?Y  -? X? Y? ??
                   --  -  -  -  -   c  c  c  c   c  c  c  c   c  c  c  c
                   X-  -  -  -  -   -  -  -  -   -  -  -  -   -  -  -  -
                   Y-  -  -  -  -   -  -  -  -   -  -  -  -   -  -  -  -
                   ?-  -  -  -  -   -  -  -  -   -  -  -  -   -  -  -  -
                   -X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   XX  X  X  X  X   X  X  X  X   c  c  c  c   c  c  c  c
                   YX  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   ?X  X  X  X  X   X  X  X  X   X  X  X  X   X  X  X  X
                   -Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   XY  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   YY  Y  Y  Y  Y   c  c  c  c   Y  Y  Y  Y   c  c  c  c
                   ?Y  Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y   Y  Y  Y  Y
                   -?  ?  ?  ?  ?   n  n  n  n   n  n  n  n   ?  ?  ?  ?
                   X?  ?  ?  ?  ?   n  ?  n  n   n  n  n  n   ?  ?  ?  ?
                   Y?  ?  ?  ?  ?   n  n  n  n   n  n  ?  n   ?  ?  ?  ?
                   ??  ?  ?  ?  ?   c  c  c  c   c  c  c  c   ?  ?  ?  ?
                """,
            ),
        ).flatten()

        assertTrue("${wrong.size} wrong:\n${wrong.joinToString("\n")}", wrong.isEmpty())
    }

    /** Only a changed module that takes no umbrella's SDK is refused a broken one, and only where the umbrella isn't split. */
    fun testABrokenPick() {
        val rows = listOf(
            Row("hub picks it", hub = "XB", alpha = "XX", expected = 'b'),
            Row("web, in no umbrella, picks it", web = "XB", expected = 'b'),
            Row("web changes to a broken project SDK", web = "X-", projectSdk = 'B', expected = 'b'),
            Row("alpha picks it, and hub another", hub = "XY", alpha = "XB", expected = 'Y'),
            Row("alpha picks it", hub = "XX", alpha = "XB", expected = 'c'),
            Row("alpha comes under hub from a broken project SDK", from = null, hub = "XX", alpha = "--", projectSdk = 'B', expected = 'X'),
            Row("alpha comes under a hub that already had it", from = null, hub = "BB", alpha = "--", expected = 'B'),
        )

        val wrong = rows.mapNotNull { it.wrong() }

        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    /** Each cell of [table], `hub`'s changes down and `alpha`'s across, that isn't the answer. */
    private fun wrongIn(title: String, from: Module?, projectSdk: Char, table: String): List<String> {
        val lines = table.trimIndent().lines().map { it.trim().split(Regex(" +")) }.filter { it != listOf("") }
        val alphas = lines.first()
        assertEquals("the changes of alpha", CHANGES.toSet(), alphas.toSet())
        assertEquals("the changes of hub", CHANGES.toSet(), lines.drop(1).map { it.first() }.toSet())
        return lines.drop(1).flatMap { line ->
            assertEquals("the answers for hub ${line.first()}", alphas.size, line.size - 1)
            alphas.zip(line.drop(1)).mapNotNull { (alpha, expected) ->
                Row(title, from, hub = line.first(), alpha = alpha, projectSdk = projectSdk, expected = expected.single()).wrong()
            }
        }
    }

    private inner class Row(
        private val title: String,
        private val from: Module? = this@UmbrellaSdkChangesTest.hub,
        private val hub: String = "--",
        private val alpha: String = "--",
        private val web: String = "--",
        private val projectSdk: Char = '-',
        private val expected: Char,
    ) {
        fun wrong(): String? {
            val actual = answer()
            return if (actual == expected.toString()) null else "$title: hub $hub, alpha $alpha, web $web: expected $expected, was $actual"
        }

        private fun answer(): String {
            val umbrella = this@UmbrellaSdkChangesTest
            val changes = mapOf(umbrella.hub to hub, umbrella.alpha to alpha, umbrella.web to web)
            val sdks = changes.mapValues { (_, change) -> change[1].let { if (it == '-') projectSdk else it } }
            val roots = mapOf(umbrella.alpha to umbrella.hub)
            val answer = read {
                UmbrellaSdkChanges(changes.mapValues { entry(it.value[0]) }, changes.mapValues { entry(it.value[1]) }).answer(
                    savedRoots = listOfNotNull(from).associateBy { umbrella.alpha },
                    roots = roots,
                    withSdk = sdks.filterValues { it !in "-?" }.keys,
                    broken = sdks.filter { (module, sdk) -> sdk == 'B' && changes.getValue(module).let { it[0] != it[1] } }.mapValues { BROKEN },
                    name = Module::getName,
                )
            }
            return when (answer) {
                is Answer.Refused -> REFUSALS[answer.sentence] ?: answer.sentence
                is Answer.Given -> when (val entry = answer.entries[umbrella.alpha] ?: entry(alpha[1])) {
                    is Named -> entry.name
                    else -> "-"
                }
            }
        }
    }

    private fun entry(sdk: Char): Entry = if (sdk == '-') Inherited else Named(sdk.toString())

    private companion object {
        val CHANGES = "-XY?".flatMap { after -> "-XY?".map { before -> "$before$after" } }
        const val BROKEN = "a broken SDK"
        val REFUSALS = mapOf(
            "No Elixir SDK to give alpha." to "n",
            "alpha is an app of the umbrella hub, which builds with one Elixir SDK. Change it on hub." to "c",
            BROKEN to "b",
        )
    }
}
