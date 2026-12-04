package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.ericsson.otp.erlang.OtpErlangList
import com.ericsson.otp.erlang.OtpErlangMap
import com.ericsson.otp.erlang.OtpErlangObject
import com.intellij.openapi.progress.ProgressManager
import org.elixir_lang.expander.interpreter.smallInt
import org.elixir_lang.psi.Import.Term

/** The attribute ExUnit accumulates a module's tests in. */
internal const val EX_UNIT_TESTS_ATTRIBUTE = "ex_unit_tests"

/** A test of `@ex_unit_tests`, by its `file`, `line` and `describe_line` tags. */
internal data class RegisteredTest(val file: String, val line: Int, val describeLine: Int?)

/** The lines of these tests. */
internal fun List<RegisteredTest>.lines(): Set<Int> = mapTo(LinkedHashSet()) { it.line }

/** Each test [attribute], a module's `@ex_unit_tests`, holds; `null` where one's `file` or `line` can't be read. */
internal fun registeredTests(attribute: AttributeValue): List<RegisteredTest>? =
    when (attribute) {
        // A test is a struct, which only a held value can be.
        is AttributeValue.Known -> if (attribute.term == Term.List(emptyList())) emptyList() else null
        is AttributeValue.Held ->
            (attribute.value as? OtpErlangList)?.elements()?.map {
                ProgressManager.checkCanceled()

                registeredTest(it) ?: return null
            }
        AttributeValue.Unknown -> null
    }

private fun registeredTest(test: OtpErlangObject): RegisteredTest? {
    val tags = (test as? OtpErlangMap)?.get(TAGS) as? OtpErlangMap ?: return null
    val file = (tags.get(FILE) as? OtpErlangBinary)?.let { decodeUtf8(it.binaryValue()) } ?: return null
    val line = tags.get(LINE)?.let(::smallInt) ?: return null
    val describeLine = tags.get(DESCRIBE_LINE)?.let(::smallInt)

    return RegisteredTest(file, line, describeLine)
}

private val TAGS = OtpErlangAtom("tags")
private val FILE = OtpErlangAtom("file")
private val LINE = OtpErlangAtom("line")
private val DESCRIBE_LINE = OtpErlangAtom("describe_line")
