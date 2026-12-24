package quoter.tasks

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject

/**
 * Fetches a test fixture's dependencies and compiles them into [buildDir]. One task does both, as `mix deps.compile` also
 * writes into the dependencies: apart, each compile would leave the fetch out of date.
 */
abstract class GetFixtureDepsTask : GetQuoterDepsTask() {
    /** The project's `_build`. Beside [depsDir], as in a project, since Mix links each dependency's `priv` to it relatively. */
    @get:OutputDirectory
    abstract val buildDir: DirectoryProperty

    /** The [FixtureDigest] of the project, which decides what is fetched and how it compiles. */
    @get:Input
    abstract val digest: Property<String>

    @get:Inject
    abstract val fileOps: FileSystemOperations

    init {
        outputs.doNotCacheIf("it doesn't store Mix's links into `deps`, nor a git dependency's `.git`") { true }
    }

    @TaskAction
    override fun getDeps() {
        super.getDeps()

        // CI restores the newest cache of the Elixir/OTP pair where it has none for this digest.
        val build = buildDir.get().asFile
        val compiled = File(build, "fixture-digest")
        if (compiled.isFile && compiled.readText() == digest.get()) return

        // Not `deleteRecursively`, which follows Mix's links into `deps` and empties the dependencies there.
        fileOps.delete { delete(build) }
        mix("deps.compile", extraEnvironment = mapOf("MIX_BUILD_PATH" to File(build, mixEnv.get()).absolutePath))
        compiled.writeText(digest.get())
    }
}

/** The SHA-256 of the files of the Mix project at `project` that decide its dependencies and how they compile. */
abstract class FixtureDigest : ValueSource<String, FixtureDigest.Parameters> {
    interface Parameters : ValueSourceParameters {
        val project: DirectoryProperty
    }

    override fun obtain(): String {
        val project = parameters.project.get().asFile
        val digest = MessageDigest.getInstance("SHA-256")

        KEY_FILES.flatMap { File(project, it).walkTopDown().filter(File::isFile) }
            .associateBy { it.relativeTo(project).invariantSeparatorsPath }
            .toSortedMap()
            .forEach { (path, file) ->
                val bytes = file.readBytes()
                digest.update("$path ${bytes.size}\n".toByteArray())
                digest.update(bytes)
            }

        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        /** `CACHE_INPUTS` in `.github/scripts/merged-head-jobs.js` names them too. */
        val KEY_FILES = listOf("mix.exs", "mix.lock", "locks", "elixir-version", "config")
    }
}
