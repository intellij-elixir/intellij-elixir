package testing

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import java.io.File
import javax.xml.stream.XMLInputFactory
import kotlin.math.roundToInt

/** A test class and the whole seconds it took on CI. */
data class TestClassTime(val name: String, val seconds: Int)

/**
 * The file of class times: a `class<TAB>seconds` line for each of [classes], those of a second or more, sorted by name,
 * after one line of the seconds of all the others together, [underASecond].
 */
data class TestClassTimes(val classes: List<TestClassTime>, val underASecond: Int) {
    fun format(): String =
        (listOf(TestClassTime(UNDER_A_SECOND, underASecond)) + classes.sortedBy { it.name })
            .joinToString("") { "${it.name}\t${it.seconds}\n" }

    companion object {
        /** No class name, and sorted before any. */
        private const val UNDER_A_SECOND = "(classes under a second)"

        fun parse(text: String): TestClassTimes {
            val (short, classes) = text.lines().filter(String::isNotBlank).map { line ->
                val (name, seconds) = line.split('\t')
                TestClassTime(name, seconds.toInt())
            }.partition { it.name == UNDER_A_SECOND }

            return TestClassTimes(classes, short.sumOf { it.seconds })
        }
    }
}

/**
 * Records in [times] the classes the JUnit XML under [results] reports, each by its longest time, as one leg's machine can
 * be much faster than another's. A class they don't report keeps its line, as a pull request's results lack the classes
 * only a full run runs, unless it is no longer among the compiled [classes].
 */
abstract class RecordTestClassTimes : DefaultTask() {
    @get:InputDirectory
    abstract val results: DirectoryProperty

    @get:InputFiles
    abstract val classes: ConfigurableFileCollection

    /** Read and rewritten, so neither an input nor an output. */
    @get:Internal
    abstract val times: RegularFileProperty

    @TaskAction
    fun record() {
        val file = times.get().asFile
        val reports = results.get().asFile.walkTopDown()
            .filter { it.name.startsWith("TEST-") && it.extension == "xml" }
            .map(::reportedTime)
            .toList()
        val longest = reports.groupBy({ it.first }, { it.second }).filterKeys(::isCompiled).mapValues { it.value.max() }
        val (short, listed) = longest.entries.partition { it.value < 1 }
        val earlier = if (file.isFile) TestClassTimes.parse(file.readText()).classes else emptyList()
        val recorded = TestClassTimes(
            classes = earlier.filter { it.name !in longest && isCompiled(it.name) } +
                listed.map { (name, seconds) -> TestClassTime(name, seconds.roundToInt()) },
            underASecond = short.sumOf { it.value }.roundToInt(),
        )

        file.writeText(recorded.format())
        logger.lifecycle("Recorded ${listed.size} classes, and ${short.size} under a second, from ${reports.size} results in $file")
    }

    private fun reportedTime(xml: File): Pair<String, Double> = xml.inputStream().buffered().use { stream ->
        val suite = XMLInputFactory.newFactory().createXMLStreamReader(stream).apply { nextTag() }

        suite.getAttributeValue(null, "name") to suite.getAttributeValue(null, "time").toDouble()
    }

    private fun isCompiled(name: String): Boolean = classes.any { File(it, "${name.replace('.', '/')}.class").isFile }
}
