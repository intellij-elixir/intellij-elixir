package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangObject
import org.elixir_lang.expander.interpreter.mayBe

/**
 * Whether an evaluation gave an answer without all the code or the values it rests on: a call given up on, a read of a
 * file, a value not known told from a term by its type, a test passed over, or what another run that gave one left
 * ([take]), as a config read's table or a file's modules.
 */
internal class InPart {
    private var answered = false

    private var leftOut = false

    /** Whether each came, one of them from another run, so neither could mind the other. */
    var inDoubt = false
        private set

    /** Whether an answer may be given in part: not once [leavesOut] left something out, as only a decline keeps it in doubt. */
    fun mayAnswer(): Boolean = !leftOut

    /** An answer is given in part, where it may be ([mayAnswer]). */
    fun tryAnswer(): Boolean = mayAnswer().also { if (it) answered = true }

    /** Whether [value], not known, may be of the type of one of [terms] ([mayBe]): that it isn't is an answer in part. */
    fun mayBeOf(value: OtpErlangObject, vararg terms: OtpErlangObject): Boolean =
        terms.any { mayBe(value, it, exact = true) } || !tryAnswer()

    /** An answer was given in part that a run can't do without: one from a run still going. */
    fun answered() {
        if (leftOut) inDoubt = true
        answered = true
    }

    /** What another run left, as [kept] says, is as partial as what it rests on. */
    fun take(kept: InPart) {
        if (kept.inDoubt || kept.answered && leftOut || kept.leftOut && answered) inDoubt = true
        if (kept.answered) answered = true
        if (kept.leftOut) leftOut = true
    }

    /** As it is now, for what the run leaves to be used again. */
    fun kept(): InPart = InPart().also { it.take(this) }

    /**
     * Whether a `try` whose clauses may give [caught], where the raise they take was assumed not to happen, may have
     * ended with one of them, though its body's value is known, or the body changed something.
     */
    fun mayHaveCaught(caught: List<OtpErlangObject>): Boolean = caught.isNotEmpty() && leavesOut()

    /** Whether what else an evaluation may have come to counts, as an answer was given in part; else it is left out. */
    fun leavesOut(): Boolean {
        if (!answered) leftOut = true

        return answered
    }

    /** [ask], after which this is as it was. */
    inline fun <T> probing(ask: () -> T): T {
        val answeredBefore = answered
        val leftOutBefore = leftOut
        val inDoubtBefore = inDoubt

        try {
            return ask()
        } finally {
            answered = answeredBefore
            leftOut = leftOutBefore
            inDoubt = inDoubtBefore
        }
    }
}
