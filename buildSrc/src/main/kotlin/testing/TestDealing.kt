package testing

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.testing.Test
import java.io.File
import java.nio.file.Files

/**
 * Deals the classes of [times], longest first, each to the one of [forks] with the least so far.
 *
 * Gradle deals classes to the forks in strict rotation, in the order it finds them: root by root, sorted by path in each,
 * a class found twice at its first place. So each class is linked into a root of its own, ahead of the compiled ones,
 * and a fork with fewer classes than another takes its spare turns with compiled classes that hold no test. [roots] is an
 * empty collection for them all, as a task has none to create once it runs.
 */
internal fun Test.dealLongestFirst(times: List<TestClassTime>, forks: Int, roots: ConfigurableFileCollection) {
    val compiled = sortedMapOf<String, File>()
    candidateClassFiles.visit { if (!isDirectory) compiled.putIfAbsent(relativePath.pathString, file) }
    val known = times.map { "${it.name.replace('.', '/')}.class" to it.seconds }.filter { (path, _) -> path in compiled }
    if (known.isEmpty()) return

    // The classes of files' own functions.
    val testless = compiled.keys.filter { it.endsWith("Kt.class") }
    val seconds = IntArray(forks)
    val dealt = List(forks) { mutableListOf<String>() }
    known.forEachIndexed { index, (path, time) ->
        val most = dealt.maxOf { it.size }
        val fork = dealt.indices
            .filter { maxOf(most, dealt[it].size + 1) * forks - (index + 1) <= testless.size }
            .minBy { seconds[it] }
        seconds[fork] += time
        dealt[fork] += path
    }

    val rounds = dealt.maxOf { it.size }
    val spare = testless.iterator()
    dealt.forEach { paths ->
        while (paths.size < rounds) {
            val path = spare.next()
            paths += path
            // By its own name: a pattern that starts with a wildcard would let every class through to the forks.
            if (filter.includePatterns.isNotEmpty()) filter.includeTestsMatching(path.removeSuffix(".class").replace('/', '.'))
        }
    }

    val dir = File(temporaryDir, "dealt").apply { deleteRecursively() }
    val links = (0 until rounds).flatMap { round -> dealt.map { it[round] } }.mapIndexed { turn, path ->
        File(dir, "%05d".format(turn)).also { root ->
            val link = File(root, path).apply { parentFile.mkdirs() }
            Files.createLink(link.toPath(), compiled.getValue(path).toPath())
        }
    }
    testClassesDirs = roots.from(links, testClassesDirs)
    logger.lifecycle("Dealt ${known.size} classes longest first, for ${seconds.joinToString("/")} seconds a fork")
}
