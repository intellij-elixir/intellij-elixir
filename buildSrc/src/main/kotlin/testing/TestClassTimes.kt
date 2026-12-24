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

/** A test class and the whole seconds it took on CI. */
data class TestClassTime(val name: String, val seconds: Int)

/** The file of [TestClassTime]s, a `class<TAB>seconds` line for each class of a second or more, sorted by name. */
object TestClassTimes {
    fun parse(text: String): List<TestClassTime> =
        text.lines().filter(String::isNotBlank).map { line ->
            val (name, seconds) = line.split('\t')
            TestClassTime(name, seconds.toInt())
        }

    fun format(times: List<TestClassTime>): String =
        times.sortedBy { it.name }.joinToString("") { "${it.name}\t${it.seconds}\n" }
}

/**
 * Records in [times] the classes the JUnit XML under [results] reports. A class they don't report keeps its line, as a
 * pull request's results lack the classes only a full run runs, unless it is no longer among the compiled [classes].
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
        val reported = results.get().asFile.walkTopDown()
            .filter { it.name.startsWith("TEST-") && it.extension == "xml" }
            .map(::reportedTime)
            .toList()
        val earlier = if (file.isFile) TestClassTimes.parse(file.readText()) else emptyList()
        val recorded = (earlier + reported).associateBy { it.name }.values.filter { it.seconds >= 1 && isCompiled(it.name) }

        file.writeText(TestClassTimes.format(recorded))
        logger.lifecycle("Recorded ${recorded.size} classes from ${reported.size} results in $file")
    }

    private fun reportedTime(xml: File): TestClassTime = xml.inputStream().buffered().use { stream ->
        val suite = XMLInputFactory.newFactory().createXMLStreamReader(stream).apply { nextTag() }

        TestClassTime(suite.getAttributeValue(null, "name"), suite.getAttributeValue(null, "time").toDouble().toInt())
    }

    private fun isCompiled(name: String): Boolean = classes.any { File(it, "${name.replace('.', '/')}.class").isFile }
}
