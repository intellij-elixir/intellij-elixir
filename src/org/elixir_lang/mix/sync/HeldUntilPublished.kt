package org.elixir_lang.mix.sync

import java.util.concurrent.atomic.AtomicReference

/**
 * What a VFS listener heard before the SDK conditions scan first published what it matches against, for that scan to
 * match. Held with no lock, as a listener runs under the write lock.
 */
internal class HeldUntilPublished<T : Any> {
    private class Held<T>(val value: T?, val next: Held<T>?)

    /** The values [hold] keeps, newest first; [taken] once [take] took them. */
    private val held = AtomicReference<Held<T>?>(null)
    private val taken = Held<T>(null, null)

    /** Holds [value], and whether it did: not once [take] has run. */
    fun hold(value: T): Boolean = held.updateAndGet { held -> if (held === taken) held else Held(value, held) } !== taken

    /** What was held, oldest first, the first time; null after that. */
    fun take(): List<T>? {
        val held = held.getAndSet(taken)
        if (held === taken) return null
        return generateSequence(held) { it.next }.mapTo(ArrayList()) { it.value!! }.asReversed()
    }
}
