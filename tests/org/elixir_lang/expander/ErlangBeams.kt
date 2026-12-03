package org.elixir_lang.expander

import com.ericsson.otp.erlang.OtpErlangAtom
import com.ericsson.otp.erlang.OtpErlangBinary
import com.intellij.openapi.util.io.FileUtil
import junit.framework.TestCase.assertEquals
import org.elixir_lang.beam.term.inspect
import org.elixir_lang.intellij_elixir.Quoter
import kotlin.time.Duration.Companion.seconds

/**
 * Elixir that compiles the `.erl` file at [path], an Elixir expression, with its abstract code, binding `module` and
 * `binary`, and then runs [cleanup], whether or not it compiled.
 */
internal fun compileErl(path: String, cleanup: String): String =
    "{:ok, module, binary} = try do\n" +
        "  :compile.file(String.to_charlist($path), [:debug_info, :binary, :report_errors])\n" +
        "after\n" +
        "  $cleanup\n" +
        "end"

/**
 * A new directory, named from [prefix], for the quoter to write in. It is made here, where it is reserved:
 * `System.unique_integer/1` is unique on one node, and each checkout has its own quoter.
 */
internal fun quoterDirectory(prefix: String): String =
    FileUtil.toSystemIndependentName(FileUtil.createTempDirectory(prefix, null, false).path)

/** The `.beam`, with its abstract code, of the Erlang module [module] that [source] defines, compiled on the quoter's node. */
internal fun erlangBeam(module: String, source: String): ByteArray {
    val compiled = Quoter.compile(
        """
        directory = ${elixirString(quoterDirectory("erlang_beam"))}
        erl = Path.join(directory, "$module.erl")
        File.write!(erl, ${elixirString(source)})
        ${compileErl("erl", "File.rm_rf!(directory)")}
        IntellijElixir.Quoter.Probe.send(__ENV__, binary)
        """.trimIndent(),
        60.seconds,
    )
    assertEquals("compile ${compiled.diagnostics.map(::inspect)}", OtpErlangAtom("ok"), compiled.status)

    return (compiled.messages.single() as OtpErlangBinary).binaryValue()
}
