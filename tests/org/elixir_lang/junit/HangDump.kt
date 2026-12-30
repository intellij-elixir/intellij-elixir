package org.elixir_lang.junit

import com.intellij.diagnostic.ThreadDumper
import com.intellij.diagnostic.dumpCoroutines
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long a test waits for something that must happen. Only a failing test waits this long. */
val HANG_LIMIT: Duration = 60.seconds

/**
 * Holds the calling thread until this latch is released, for longer than [HANG_LIMIT]. A hold that ended by itself while
 * the test waits for something else would pass code that wrongly waited for the held thread, or fail a slow run. Answers
 * whether it was released.
 */
fun CountDownLatch.hold(): Boolean = await(2 * HANG_LIMIT.inWholeSeconds, TimeUnit.SECONDS)

/** What a test that gave up waiting reports: the JVM's coroutines and threads. */
fun hangDump(): String =
    "Coroutines:\n${dumpCoroutines() ?: "(coroutine debug probes are not installed)"}\n\n" +
        "Threads:\n${ThreadDumper.dumpThreadsToString()}"
