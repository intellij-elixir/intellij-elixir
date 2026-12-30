package org.elixir_lang.formatter

import com.intellij.application.options.CodeStyle
import com.intellij.execution.process.ProcessOutput
import com.intellij.formatting.FormattingContext
import com.intellij.formatting.service.FormattingNotificationService
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiManager
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.VfsTestUtil
import com.intellij.testFramework.replaceService
import org.elixir_lang.code_style.CodeStyleSettings
import org.elixir_lang.expander.LegSdk
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.mix.project._import.mixExs
import org.elixir_lang.sdk.SdkVersionsFiller

/** What Reformat Code says when `mix format` fails: Mix's error, about the user's file and at its place in it. */
class MixFormatFailureTest : HeavyTestCase() {
    fun testASyntaxErrorBeforeElixir114() = assertEquals(
        FormatError(
            """
            ** (SyntaxError) app.ex:3:8: unexpected token: "\" (column 8, code point U+005C)
                |
              3 |   blah \+ 123
                |        ^
            """.trimIndent(),
            3,
            8,
        ),
        formatError(SYNTAX_1_13),
    )

    fun testASyntaxErrorSinceElixir114() = assertEquals(SYNTAX_ERROR, formatError(SYNTAX_1_20))

    fun testASyntaxErrorInColour() = assertEquals(SYNTAX_ERROR, formatError(SYNTAX_1_20_COLOURED))

    fun testAnErrorOfMixsOwnInColour() = assertEquals(
        FormatError(
            "** (Mix) Unknown dependency :nope given to :import_deps in the formatter configuration. " +
                "Make sure the dependency is listed in your mix.exs for environment :dev and you have run \"mix deps.get\"",
            null,
            null,
        ),
        formatError(UNKNOWN_DEPENDENCY_COLOURED),
    )

    fun testASyntaxErrorWithNoColumnBeforeElixir114() {
        val (message, line, column) = formatError(LINE_ONLY_1_13)

        assertEquals(3 to null, line to column)
        assertTrue(message, message.startsWith("** (SyntaxError) app.ex:3: unexpected comma."))
    }

    fun testAFailureThatPrintsNothingGivesTheExitCode() =
        assertEquals(FormatError("mix format exited with code 3.", null, null), formatError("", exitCode = 3))

    /** On the leg's own Elixir, as what Mix calls the text it is given has changed between versions. */
    fun testReformatCodeSaysItAboutTheUsersFileAndGoesToTheError() {
        val (message, offset) = reformatError(BROKEN)

        assertEquals(message, BROKEN.indexOf('\\'), offset)
        assertTrue(message, "app.ex:3:8" in message)
        assertFalse(message, "stdin" in message || ESC in message)
    }

    /** Mix gives some syntax errors a line only. */
    fun testReformatCodeGoesToTheLineOfAnErrorWithNoColumn() {
        val (message, offset) = reformatError(LINE_ONLY)

        assertEquals(message, LINE_ONLY.indexOf("  def b"), offset)
        assertTrue(message, "app.ex:3" in message)
        assertFalse(message, "stdin" in message)
    }

    /** Mix counts an emoji as one column, and the editor as two characters. */
    fun testReformatCodeGoesToAnErrorAfterAnEmoji() {
        val text = "defmodule A do\n  f(\"😀😀\") \\+ 1\nend\n"
        val (message, offset) = reformatError(text)

        assertEquals(message, text.indexOf('\\'), offset)
    }

    fun testReformatCodeGivesTheExitCodeOfARunThatPrintsNothing() {
        val (message) = reformatError(":ok\n") { VfsTestUtil.createFile(it, ".formatter.exs", "System.halt(3)\n") }

        assertEquals("<pre>mix format exited with code 3.</pre>", message)
    }

    /** A notification is HTML, which would show the folder's name as `<app`. */
    fun testReformatCodeSaysWhyMixCantStartAsItWasWritten() {
        val (message) = reformatError(":ok\n", rootName = "&lt;app") { NioFiles.deleteRecursively(it.toNioPath()) }

        assertTrue(message, "&amp;lt;app" in message)
    }

    /** What Reformat Code says of a file holding [text] once [change] has run on its root, and where in it it goes. */
    private fun reformatError(text: String, rootName: String = "app", change: (VirtualFile) -> Unit = {}): Pair<String, Int?> {
        val sdk = LegSdk.heldUntil(module, testRootDisposable)
        SdkVersionsFiller.fillIfUnreadBlocking(sdk.homePath!!, heldBy = testRootDisposable)
        val root = tempDir.createVirtualDir(rootName)
        mixExs(root, "app")
        VfsTestUtil.createFile(root, "config/config.exs", "import Config\nconfig :elixir, ansi_enabled: true\n")
        val source = VfsTestUtil.createFile(root, "app.ex", text)
        PsiTestUtil.addContentRoot(module, root)
        val errors = mutableListOf<Pair<String, Int?>>()
        project.replaceService(FormattingNotificationService::class.java, Recorder(errors), testRootDisposable)

        CodeStyle.doWithTemporarySettings(project, CodeStyle.getSettings(project)) { settings ->
            settings.getCustomSettings(CodeStyleSettings::class.java).MIX_FORMAT = true
            val file = PsiManager.getInstance(project).findFile(source)!!
            change(root)
            WriteCommandAction.runWriteCommandAction(project) { CodeStyleManager.getInstance(project).reformat(file) }
        }

        return errors.single()
    }

    private fun formatError(stderr: String, exitCode: Int = 1): FormatError =
        extractFormatError(ProcessOutput("", stderr, exitCode, false, false), "app.ex")

    private class Recorder(private val errors: MutableList<Pair<String, Int?>>) : FormattingNotificationService {
        override fun reportError(groupId: String, displayId: String?, title: String, message: String, vararg actions: AnAction) {
            errors.add(message to null)
        }

        override fun reportErrorAndNavigate(
            groupId: String, displayId: String?, title: String, message: String, context: FormattingContext, offset: Int
        ) {
            errors.add(message to offset)
        }
    }

    /** The outputs are each as `mix format -` wrote them, a syntax error's for [BROKEN] or [LINE_ONLY] in the Elixir of its name. */
    private companion object {
        const val ESC = "\u001B"
        const val BROKEN = "defmodule A do\n  def a, do: :ok\n  blah \\+ 123\nend\n"
        const val LINE_ONLY = "defmodule A do\n  def a, do: :ok\n  def b(x), do: [max x, 2]\nend\n"

        val SYNTAX_ERROR = FormatError(
            """
            ** (SyntaxError) invalid syntax found on app.ex:3:8:
                error: unexpected token: "\" (column 8, code point U+005C)
                │
              3 │   blah \+ 123
                │        ^
                │
                └─ app.ex:3:8
            """.trimIndent(),
            3,
            8,
        )

        val SYNTAX_1_13 = """
            warning: the archive phx_new-1.8.13 requires Elixir "~> 1.17" but you are running on v1.13.4
            mix format failed for stdin
            ** (SyntaxError) stdin:3:8: unexpected token: "\" (column 8, code point U+005C)
                |
              3 |   blah \+ 123
                |        ^
                (elixir 1.13.4) lib/code.ex:737: Code.format_string!/2
                (mix 1.13.4) lib/mix/tasks/format.ex:548: Mix.Tasks.Format.elixir_format/2
                (mix 1.13.4) lib/mix/tasks/format.ex:564: Mix.Tasks.Format.format_file/2
                (elixir 1.13.4) lib/task/supervised.ex:89: Task.Supervised.invoke_mfa/2
                (elixir 1.13.4) lib/task/supervised.ex:34: Task.Supervised.reply/4
                (stdlib 4.3.1.6) proc_lib.erl:240: :proc_lib.init_p_do_apply/3
        """.trimIndent()

        val LINE_ONLY_1_13 = """
            mix format failed for stdin
            ** (SyntaxError) stdin:3: unexpected comma. Parentheses are required to solve ambiguity inside containers.

            This error may happen when you forget a comma in a list or other container:

                [a, b c, d]

            Or when you have ambiguous calls:

                [one, two three, four, five]

            In the example above, we don't know if the parameters "four" and "five" belongs to the list or the function "two". You can solve this by explicitly adding parentheses:

                [one, two(three, four), five]

            Elixir cannot compile otherwise. Syntax error before: ','
                (elixir 1.13.4) lib/code.ex:737: Code.format_string!/2
                (mix 1.13.4) lib/mix/tasks/format.ex:548: Mix.Tasks.Format.elixir_format/2
                (mix 1.13.4) lib/mix/tasks/format.ex:564: Mix.Tasks.Format.format_file/2
                (elixir 1.13.4) lib/task/supervised.ex:89: Task.Supervised.invoke_mfa/2
                (elixir 1.13.4) lib/task/supervised.ex:34: Task.Supervised.reply/4
                (stdlib 4.3.1.6) proc_lib.erl:240: :proc_lib.init_p_do_apply/3
        """.trimIndent()

        val SYNTAX_1_20 = """
            mix format failed for stdin
            ** (SyntaxError) invalid syntax found on stdin.exs:3:8:
                error: unexpected token: "\" (column 8, code point U+005C)
                │
              3 │   blah \+ 123
                │        ^
                │
                └─ stdin.exs:3:8
                (elixir 1.20.4) lib/code.ex:1123: Code.format_string!/2
                (mix 1.20.4) lib/mix/tasks/format.ex:743: Mix.Tasks.Format.elixir_format/2
                (mix 1.20.4) lib/mix/tasks/format.ex:764: Mix.Tasks.Format.format_file/2
                (elixir 1.20.4) lib/task/supervised.ex:105: Task.Supervised.invoke_mfa/2
                (elixir 1.20.4) lib/task/supervised.ex:40: Task.Supervised.reply/4
        """.trimIndent()

        val SYNTAX_1_20_COLOURED = """
            ${ESC}[31m${ESC}[1mmix format failed for stdin${ESC}[0m
            ** (SyntaxError) invalid syntax found on stdin.exs:3:8:
                ${ESC}[31merror:${ESC}[0m unexpected token: "\" (column 8, code point U+005C)
                │
              3 │   blah \+ 123
                │ ${ESC}[31m       ^${ESC}[0m
                │
                └─ stdin.exs:3:8
                (elixir 1.20.4) lib/code.ex:1123: Code.format_string!/2
                (mix 1.20.4) lib/mix/tasks/format.ex:743: Mix.Tasks.Format.elixir_format/2
                (mix 1.20.4) lib/mix/tasks/format.ex:764: Mix.Tasks.Format.format_file/2
                (elixir 1.20.4) lib/task/supervised.ex:105: Task.Supervised.invoke_mfa/2
                (elixir 1.20.4) lib/task/supervised.ex:40: Task.Supervised.reply/4
        """.trimIndent()

        const val UNKNOWN_DEPENDENCY_COLOURED =
            "${ESC}[31m${ESC}[1m** (Mix) Unknown dependency :nope given to :import_deps in the formatter configuration. " +
                "Make sure the dependency is listed in your mix.exs for environment :dev and you have run \"mix deps.get\"${ESC}[0m\n"
    }
}
