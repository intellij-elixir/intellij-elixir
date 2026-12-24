package testing

import org.gradle.api.GradleException
import org.gradle.api.provider.Provider
import org.gradle.api.provider.ProviderFactory
import org.gradle.api.tasks.testing.Test

/** The part of the suite a CI job runs: the two parts of a leg take about as long, and together run every class once. */
enum class TestPart {
    /** Only the slowest classes, [TestPartition.heavy]. */
    HEAVY,

    /** Everything else, so also a class no time is recorded for. */
    REST;

    companion object {
        fun parse(value: String): TestPart =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
                ?: throw GradleException("testPart must be one of ${entries.joinToString { it.name.lowercase() }}, not '$value'")
    }
}

object TestPartition {
    /** The first of [times], longest first, up to the one that would take their sum past half of the total. */
    fun heavy(times: List<TestClassTime>): List<TestClassTime> {
        val total = times.sumOf { it.seconds }
        var sum = 0

        return times.takeWhile { sum += it.seconds; sum * 2 <= total }
    }

    /** Whether [pattern] names the class [name], as `Test.filter` reads it: `*` stands for any characters. */
    fun matches(pattern: String, name: String): Boolean =
        pattern.split('*').joinToString(".*", transform = Regex::escape).toRegex().matches(name)

    /**
     * Classes whose value is exhaustiveness over a case table, not a behaviour they pin: CI runs them only in a full
     * run, never on a pull request or a push.
     */
    val EXHAUSTIVE: List<String> = listOf(
        "org.elixir_lang.code_insight.completion.code_fragment.CodeFragmentOracleShard*Test",
        "org.elixir_lang.expander.MacroOutputDepthSweepTest",
        "org.elixir_lang.injection.markdown.DocumentationMarkdownDifferentialShard*Test",
        "org.elixir_lang.snapshot.CompilerCorpusJoinShard*Test",
    )

    /**
     * Classes whose result cannot differ by the Elixir/OTP the leg runs: no quoter, no SDK in the project, no
     * environment read, and a language level that is a literal or the SDK-less fallback. CI runs them only on the
     * legs of the baseline pair. A class reading anything the leg provides does not belong here.
     */
    val VERSION_INDEPENDENT: List<String> = listOf(
        "org.elixir_lang.FindUsagesTest",
        "org.elixir_lang.FormattingTest",
        "org.elixir_lang.annotator.HeredocErrorTest",
        "org.elixir_lang.annotator.InvalidConstructTest",
        "org.elixir_lang.annotator.InvalidTokenTest",
        "org.elixir_lang.annotator.VersionedSyntaxTest",
        "org.elixir_lang.injection.markdown.DocumentationMarkdownDifferentialShard*Test",
        "org.elixir_lang.injection.markdown.ExpressionDocInjectorTest",
        "org.elixir_lang.mix.sync.MixDepsSyncServiceTest",
        "org.elixir_lang.model.psi.function.DelegationRenameTest",
        "org.elixir_lang.model.psi.rename.RenameMatrixTest",
        "org.elixir_lang.model.psi.variable.VariableOracleCorpusShard*Test",
        "org.elixir_lang.psi.scope.callable_table.ParityTest",
    )
}

/**
 * Narrows the run to `-PtestPart=heavy|rest`, by the [recorded] times ([TestClassTimes]), and leaves out
 * [TestPartition.VERSION_INDEPENDENT] when `-PtestVersionIndependent` is false and [TestPartition.EXHAUSTIVE] when
 * `-PtestExhaustive` is false. With none set every class runs. Returns the times of the classes the run is left with,
 * longest first.
 */
fun Test.partition(properties: ProviderFactory, recorded: Provider<String>): List<TestClassTime> {
    val part = properties.gradleProperty("testPart").orNull?.let(TestPart::parse)
    val leftOut = buildList {
        if (!properties.flag("testVersionIndependent")) addAll(TestPartition.VERSION_INDEPENDENT)
        if (!properties.flag("testExhaustive")) addAll(TestPartition.EXHAUSTIVE)
    }
    leftOut.forEach(filter::excludeTestsMatching)

    val times = TestClassTimes.parse(recorded.getOrElse(""))
        .filter { time -> leftOut.none { TestPartition.matches(it, time.name) } }
        .sortedWith(compareByDescending(TestClassTime::seconds).thenBy(TestClassTime::name))
    if (part == null) return times

    val heavy = TestPartition.heavy(times)
    // With nothing to include, the heavy part would run every class.
    if (heavy.isEmpty()) throw GradleException("testPart needs the recorded test class times, which name too few classes to split")

    return when (part) {
        TestPart.HEAVY -> heavy.onEach { filter.includeTestsMatching(it.name) }
        TestPart.REST -> times.drop(heavy.size).also { heavy.forEach { filter.excludeTestsMatching(it.name) } }
    }
}

/** The Gradle property [name] as a boolean, true when it is not set. */
private fun ProviderFactory.flag(name: String): Boolean = gradleProperty(name).orNull?.let {
    it.toBooleanStrictOrNull() ?: throw GradleException("$name must be true or false, not '$it'")
} ?: true
