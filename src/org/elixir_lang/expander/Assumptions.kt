package org.elixir_lang.expander

/**
 * The answers a run's evaluations assumed, in a native or a macro's output, each of which Elixir may not have given: a
 * raise whose inputs aren't known taken not to happen ([raise]), which a `try` around it may have caught, or an answer
 * that holds only where what it reads stays as read, which none can: the default build's config ([defaultBuild]), or
 * anything else ([unchanged]).
 */
internal class Assumptions {
    private var count = 0
    private var raises = 0
    private var ofBuild = 0

    fun any(): Boolean = count > 0

    /** Whether any is of anything but the default build's config. */
    fun anyBeyondBuild(): Boolean = count > ofBuild

    fun raise() {
        count++
        raises++
    }

    fun unchanged() {
        count++
    }

    fun defaultBuild() {
        count++
        ofBuild++
    }

    fun take(other: Assumptions) {
        count += other.count
        raises += other.raises
        ofBuild += other.ofBuild
    }

    fun mark() = Mark(count, raises, ofBuild)

    /** Where the assumptions stood when it was made. */
    inner class Mark(private val countThen: Int, private val raisesThen: Int, private val ofBuildThen: Int) {
        fun anySince(): Boolean = count > countThen

        fun raiseSince(): Boolean = raises > raisesThen

        /** Hands those made since on [to] another run's. */
        fun handOn(to: Assumptions) {
            to.count += count - countThen
            to.raises += raises - raisesThen
            to.ofBuild += ofBuild - ofBuildThen
        }

        fun restore() {
            count = countThen
            raises = raisesThen
            ofBuild = ofBuildThen
        }
    }
}
