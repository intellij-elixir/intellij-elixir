package org.elixir_lang.expander

/**
 * The answers a run's evaluations assumed, in a native or a macro's output, each of which Elixir may not have given: a
 * raise whose inputs aren't known taken not to happen ([raise]), which a `try` around it may have caught, or an answer
 * that holds only where what it reads stays as read ([unchanged]), which none can.
 */
internal class Assumptions {
    private var count = 0
    private var raises = 0

    fun any(): Boolean = count > 0

    fun raise() {
        count++
        raises++
    }

    fun unchanged() {
        count++
    }

    fun take(other: Assumptions) {
        count += other.count
        raises += other.raises
    }

    fun mark() = Mark(count, raises)

    /** Where the assumptions stood when it was made. */
    inner class Mark(private val countThen: Int, private val raisesThen: Int) {
        fun anySince(): Boolean = count > countThen

        fun raiseSince(): Boolean = raises > raisesThen

        /** Hands those made since on [to] another run's. */
        fun handOn(to: Assumptions) {
            to.count += count - countThen
            to.raises += raises - raisesThen
        }

        fun restore() {
            count = countThen
            raises = raisesThen
        }
    }
}
