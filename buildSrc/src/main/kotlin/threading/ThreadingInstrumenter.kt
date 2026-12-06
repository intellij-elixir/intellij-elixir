package threading

import com.intellij.compiler.instrumentation.InstrumentationClassFinder
import com.intellij.compiler.instrumentation.InstrumenterClassWriter
import org.gradle.api.GradleException
import org.jetbrains.jps.devkit.threadingModelHelper.TMHAssertionGenerator2
import org.jetbrains.jps.devkit.threadingModelHelper.TMHInstrumenter
import org.jetbrains.org.objectweb.asm.ClassReader
import java.io.File

/**
 * DevKit's threading-model instrumenter, choosing its checks by [checks]. Its types load only in the worker's isolated
 * class loader, so only the work actions may touch this class.
 *
 * [classpath] is what the instrumented classes compile against, with those classes themselves ahead of it, so that
 * computing a stack frame can load both sides of a merge of two plugin types.
 */
internal class ThreadingInstrumenter(checks: ThreadingChecks, jdkHome: String, classpath: Iterable<File>) : AutoCloseable {
    private val finder = InstrumentationClassFinder(
        arrayOf(InstrumentationClassFinder.createJDKPlatformUrl(jdkHome)),
        classpath.map { it.toURI().toURL() }.toTypedArray(),
    )

    private val generators = TMHAssertionGenerator2
        .generators("com/intellij/util/concurrency/ThreadingAssertions", "com/intellij/util/concurrency/annotations")
        .filterTo(mutableSetOf()) {
            it.isMyAnnotation("Lcom/intellij/util/concurrency/annotations/RequiresReadLock;") == (checks == ThreadingChecks.READ_LOCK)
        }

    private val failures = mutableListOf<String>()

    /**
     * The file at [path], with a check at the start of each method the pass claims when it is a class, otherwise
     * unchanged. A class that fails stays unchanged, and [close] reports it.
     */
    fun instrument(path: String, bytes: ByteArray): ByteArray {
        if (!path.endsWith(".class")) return bytes

        return try {
            val reader = ClassReader(bytes)
            val flags = InstrumenterClassWriter.getAsmClassWriterFlags(InstrumenterClassWriter.getClassFileVersion(reader))
            val writer = InstrumenterClassWriter(reader, flags, finder)

            if (TMHInstrumenter.instrument(reader, writer, generators, true)) writer.toByteArray() else bytes
        } catch (e: Exception) {
            failures += "$path: $e"
            bytes
        }
    }

    override fun close() {
        finder.releaseResources()

        if (failures.isNotEmpty()) {
            throw GradleException("Could not instrument ${failures.size} classes:\n${failures.joinToString("\n")}")
        }
    }
}
