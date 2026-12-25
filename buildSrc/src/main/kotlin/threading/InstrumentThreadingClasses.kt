package threading

import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileType
import org.gradle.api.provider.MapProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.ChangeType
import org.gradle.work.Incremental
import org.gradle.work.InputChanges
import org.gradle.workers.WorkAction
import java.io.File

/**
 * Copies every file of [classesDirs] to [outputDirectory], with the [checks] inserted into each class that needs them,
 * except a class compiled from a `.java` source in [uncheckedSourceDirs].
 */
@CacheableTask
abstract class InstrumentThreadingClasses : InstrumentThreadingTask() {
    @get:Incremental
    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val classesDirs: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val uncheckedSourceDirs: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun instrument(inputChanges: InputChanges) {
        val output = outputDirectory.get().asFile
        if (!inputChanges.isIncremental) output.deleteRecursively()
        output.mkdirs()

        val changed = mutableMapOf<String, File>()
        inputChanges.getFileChanges(classesDirs).filter { it.fileType == FileType.FILE }.forEach { change ->
            val relativePath = change.normalizedPath
            if (change.changeType == ChangeType.REMOVED) File(output, relativePath).delete() else changed[relativePath] = change.file
        }

        submit(InstrumentAction::class.java) {
            classesDirs.from(this@InstrumentThreadingClasses.classesDirs)
            uncheckedSourceDirs.from(this@InstrumentThreadingClasses.uncheckedSourceDirs)
            outputDirectory.set(this@InstrumentThreadingClasses.outputDirectory)
            changedFiles.set(changed)
        }
    }

    abstract class InstrumentAction : WorkAction<InstrumentAction.Parameters> {
        interface Parameters : InstrumentThreadingTask.Parameters {
            val classesDirs: ConfigurableFileCollection
            val uncheckedSourceDirs: ConfigurableFileCollection
            val outputDirectory: DirectoryProperty

            /** Each changed file, by its path relative to the class directory holding it. */
            val changedFiles: MapProperty<String, File>
        }

        override fun execute() {
            val roots = parameters.classesDirs.files.toList()
            val output = parameters.outputDirectory.get().asFile
            val classpath = roots + parameters.compileClasspath.files
            val uncheckedSourceDirs = parameters.uncheckedSourceDirs.files

            ThreadingInstrumenter(parameters.checks.get(), parameters.jdkHome.get(), classpath).use { instrumenter ->
                for ((relativePath, file) in parameters.changedFiles.get()) {
                    val target = File(output, relativePath).apply { parentFile.mkdirs() }
                    val source = relativePath.removeSuffix(".class").substringBefore('$') + ".java"
                    if (uncheckedSourceDirs.any { File(it, source).isFile }) {
                        file.copyTo(target, overwrite = true)
                    } else {
                        target.writeBytes(instrumenter.instrument(relativePath, file.readBytes()))
                    }
                }
            }
        }
    }
}
