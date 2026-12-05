package threading

import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.workers.WorkAction
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Writes [inputJar] to [outputJar] entry for entry, in order, with the [checks] inserted into each class that needs them. */
@CacheableTask
abstract class InstrumentThreadingJar : InstrumentThreadingTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val inputJar: RegularFileProperty

    @get:OutputFile
    abstract val outputJar: RegularFileProperty

    @TaskAction
    fun instrument() {
        submit(InstrumentAction::class.java) {
            inputJar.set(this@InstrumentThreadingJar.inputJar)
            outputJar.set(this@InstrumentThreadingJar.outputJar)
        }
    }

    abstract class InstrumentAction : WorkAction<InstrumentAction.Parameters> {
        interface Parameters : InstrumentThreadingTask.Parameters {
            val inputJar: RegularFileProperty
            val outputJar: RegularFileProperty
        }

        override fun execute() {
            val input = parameters.inputJar.get().asFile
            val classpath = listOf(input) + parameters.compileClasspath.files

            ThreadingInstrumenter(parameters.checks.get(), parameters.jdkHome.get(), classpath).use { instrumenter ->
                ZipFile(input).use { jar ->
                    ZipOutputStream(parameters.outputJar.get().asFile.outputStream().buffered()).use { out ->
                        for (entry in jar.entries()) {
                            val bytes = jar.getInputStream(entry).use { it.readBytes() }
                            out.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                            out.write(instrumenter.instrument(entry.name, bytes))
                            out.closeEntry()
                        }
                    }
                }
            }
        }
    }
}
