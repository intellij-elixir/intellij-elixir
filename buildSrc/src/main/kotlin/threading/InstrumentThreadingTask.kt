package threading

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.workers.WorkAction
import org.gradle.workers.WorkParameters
import org.gradle.workers.WorkerExecutor
import javax.inject.Inject

/** Inserts the [checks] into classes, through the platform's instrumenter loaded from [instrumenterClasspath]. */
abstract class InstrumentThreadingTask : DefaultTask() {
    @get:Input
    abstract val checks: Property<ThreadingChecks>

    @get:Classpath
    abstract val compileClasspath: ConfigurableFileCollection

    @get:Classpath
    abstract val instrumenterClasspath: ConfigurableFileCollection

    /** The JDK the classes compile against. */
    @get:Input
    abstract val jdkHome: Property<String>

    @get:Inject
    abstract val workerExecutor: WorkerExecutor

    interface Parameters : WorkParameters {
        val checks: Property<ThreadingChecks>
        val compileClasspath: ConfigurableFileCollection
        val jdkHome: Property<String>
    }

    protected fun <P : Parameters> submit(action: Class<out WorkAction<P>>, configure: P.() -> Unit) {
        workerExecutor.classLoaderIsolation { classpath.from(instrumenterClasspath) }.submit(action) {
            checks.set(this@InstrumentThreadingTask.checks)
            compileClasspath.from(this@InstrumentThreadingTask.compileClasspath)
            jdkHome.set(this@InstrumentThreadingTask.jdkHome)
            configure()
        }
    }
}
