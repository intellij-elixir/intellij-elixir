package org.elixir_lang.expander.interpreter

import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.expander.InPart

/**
 * The calls running, any of which the evaluator may give up on ([Evaluation.unfinished]): what the code each ran has
 * changed by now, and whether the code it didn't run may change anything.
 */
internal class UnfinishedCalls(private val inPart: InPart) {
    private val calls = ArrayList<Call>()

    /** The functions running, innermost last, each as whether the whole of its code changes nothing. */
    private val running = ArrayList<Lazy<Boolean>>()

    /** The functions that stopped short of their end, by a decline or the end of the thread's stack, as [running] has them. */
    private val stopped = ArrayList<Lazy<Boolean>>()

    /** How many times code that ran may have changed something. */
    private var effects = 0L
    private var probing = false

    /**
     * A call given [args], running. [changesNothing] is whether nothing it was given, or runs itself, may change anything;
     * [restsOnMore] is false for a native whose value rests on its row and [args] alone, so giving it up answers nothing
     * in part.
     */
    inner class Call(args: List<OtpErlangObject>, restsOnMore: () -> Boolean, changesNothing: () -> Boolean) {
        private val effectsBefore = effects
        private val runningBefore = running.size
        private val stoppedBefore = stopped.size
        private val restsOnMore by lazy(LazyThreadSafetyMode.NONE, restsOnMore)
        private val changesNothing by lazy(LazyThreadSafetyMode.NONE, changesNothing)

        val index = calls.size
        val givenUnknown by lazy(LazyThreadSafetyMode.NONE) { anyHeld(args, visit = ::isUnknown) }

        /** Whether what comes after the call reads the same though it isn't finished, but for its value. */
        fun mayBeGivenUp(): Boolean = givenUnknown && changedNothing() && (!restsOnMore || inPart.mayAnswer())

        /** The call is given up, where it may be ([mayBeGivenUp]). */
        fun tryGivingUp(): Boolean = mayBeGivenUp() && (!restsOnMore || inPart.tryAnswer())

        /**
         * Whether the call has changed nothing, and nothing in the code it hasn't run, all of each function it stopped
         * in, would. Where that isn't known the call counts as having changed something, for the calls it is in.
         */
        fun changedNothing(): Boolean {
            val changedNothing = effects == effectsBefore && changesNothingUnread() && changesNothing

            if (!changedNothing) effects++
            return changedNothing
        }

        private fun changesNothingUnread(): Boolean {
            // As they are now: reading one may run code.
            val unread = stopped.drop(stoppedBefore) + listOfNotNull(running.lastOrNull().takeIf { running.size > runningBefore })

            return unread.all { it.value }
        }
    }

    fun enter(args: List<OtpErlangObject>, restsOnMore: () -> Boolean, changesNothing: () -> Boolean): Call =
        Call(args, restsOnMore, changesNothing).also(calls::add)

    fun leave(call: Call) {
        calls.dropTo(call.index)
        if (calls.isEmpty()) stopped.clear()
    }

    /** Code that may have changed something is about to run, or may have run. */
    fun changing() {
        effects++
    }

    fun mark(): Mark = Mark(effects)

    /** A point in the run. */
    inner class Mark(private val effectsBefore: Long) {
        /** Whether code that ran since may have changed something. */
        fun changedSince(): Boolean = effects != effectsBefore
    }

    /**
     * Whether code the evaluator goes on past, having declined in it, changed nothing: read of the innermost call given a
     * value not known, which gives a value if the decline reaches it.
     */
    fun changedNothing(): Boolean = probing || givenUnknown?.mayBeGivenUp() == true

    /** The evaluator goes on past code it declined in, for good, where that changed nothing ([changedNothing]). */
    fun tryGoingPast(): Boolean = probing || givenUnknown?.tryGivingUp() == true

    private val givenUnknown: Call?
        get() = calls.lastOrNull { it.givenUnknown }

    /** [code], a function's, the whole of which [changesNothing] or may not. */
    inline fun <T> running(noinline changesNothing: () -> Boolean, code: () -> T): T {
        if (calls.isEmpty()) return code()

        val function = lazy(LazyThreadSafetyMode.NONE, changesNothing)
        val before = running.size
        running.add(function)

        try {
            return code()
        } catch (declined: Declined) {
            stopped.add(function)
            throw declined
        } catch (deep: StackOverflowError) {
            stopped.add(function)
            throw deep
        } finally {
            running.dropTo(before)
        }
    }

    /** [ask], which runs code only to learn whether it answers: nothing it does counts. */
    inline fun <T> probing(ask: () -> T): T {
        val outer = probing
        val effectsBefore = effects
        val stoppedBefore = stopped.size
        probing = true

        try {
            return ask()
        } finally {
            probing = outer
            effects = effectsBefore
            stopped.dropTo(stoppedBefore)
        }
    }

    private fun ArrayList<*>.dropTo(size: Int) {
        while (this.size > size) removeAt(lastIndex)
    }
}
