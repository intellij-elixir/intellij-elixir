package testing

import org.gradle.testfixtures.ProjectBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs

/** The class times recorded from the results of several legs, and the two parts of the suite they give. */
class TestClassTimesTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `the parts are even counting the classes too short to list`() {
        val listed = (1..20).associate { "Slow${it}Test" to it.toDouble() }
        val short = (1..200).associate { "Quick${it}Test" to 0.5 }
        val recorded = record(listOf(listed + short, (listed + short).mapValues { it.value / 2 }))

        val heavy = TestPartition.heavy(recorded)
        val rest = recorded.classes - heavy.toSet()
        val difference = heavy.sumOf { it.seconds } - (rest.sumOf { it.seconds } + short.values.sum())

        assertTrue("heavy less rest: $difference s", abs(difference) < 2 * rest.maxOf { it.seconds })
    }

    @Test
    fun `a class gets its longest time, rounded`() {
        val recorded = record(listOf(mapOf("ATest" to 1.2, "BTest" to 7.4), mapOf("ATest" to 2.6, "BTest" to 3.0), mapOf("ATest" to 0.4)))

        assertEquals(listOf(TestClassTime("ATest", 3), TestClassTime("BTest", 7)), recorded.classes)
    }

    @Test
    fun `the classes too short to list are one sum, of each one's longest time, and no class`() {
        val recorded = record(
            legs = listOf(mapOf("ATest" to 5.0, "BTest" to 0.9, "CTest" to 0.2), mapOf("BTest" to 0.3, "CTest" to 0.8)),
            uncompiled = mapOf("OtherModuleTest" to 0.9),
        )

        assertEquals(2, recorded.underASecond)
        assertEquals(listOf(TestClassTime("ATest", 5)), recorded.classes)
    }

    /** What the task records from [legs], each leg's classes and seconds, and the results of [uncompiled] beside them. */
    private fun record(legs: List<Map<String, Double>>, uncompiled: Map<String, Double> = emptyMap()): TestClassTimes {
        val results = folder.newFolder("results")
        (legs + uncompiled).forEachIndexed { leg, times ->
            times.forEach { (name, seconds) ->
                File(results, "leg $leg/TEST-$name.xml").apply { parentFile.mkdirs() }
                    .writeText("""<testsuite name="$name" tests="1" time="$seconds"></testsuite>""")
            }
        }
        val compiled = folder.newFolder("classes")
        legs.flatMap { it.keys }.distinct().forEach { File(compiled, "$it.class").createNewFile() }
        val file = File(folder.root, "times.tsv")

        ProjectBuilder.builder().withProjectDir(folder.newFolder("project")).build()
            .tasks.register("record", RecordTestClassTimes::class.java) {
                this.results.set(results)
                classes.from(compiled)
                times.set(file)
            }.get().record()

        return TestClassTimes.parse(file.readText())
    }
}
