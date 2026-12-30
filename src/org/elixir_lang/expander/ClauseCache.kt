package org.elixir_lang.expander

import java.lang.ref.SoftReference

/**
 * Values by key, within [bound]: past it, the least recently used are evicted. The last one heavier than [bound] is held
 * beside them, softly, so memory pressure lets go of it. An evicted value is read again by whoever asks for it.
 *
 * @param weigh the bytes a value retains
 */
internal class ClauseCache<K : Any, V : Any>(private val bound: Long, private val weigh: (V) -> Long) {
    private class Weighed<V>(val value: V, val weight: Long)

    private class Heavy<K, V>(val key: K, value: V) {
        val value = SoftReference(value)
    }

    private val entries = LinkedHashMap<K, Weighed<V>>(16, 0.75f, true)
    private var total = 0L
    private var heavy: Heavy<K, V>? = null

    @Synchronized
    operator fun get(key: K): V? = entries[key]?.value ?: heavy?.takeIf { it.key == key }?.value?.get()

    operator fun set(key: K, value: V) {
        val weight = weigh(value)

        synchronized(this) {
            entries.remove(key)?.let { total -= it.weight }
            if (weight > bound) {
                heavy = Heavy(key, value)
                return
            }

            if (heavy?.key == key) heavy = null
            entries[key] = Weighed(value, weight)
            total += weight

            val eldest = entries.values.iterator()
            while (total > bound && eldest.hasNext()) {
                total -= eldest.next().weight
                eldest.remove()
            }
        }
    }
}
