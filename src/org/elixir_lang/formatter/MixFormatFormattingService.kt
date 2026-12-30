package org.elixir_lang.formatter

import com.intellij.application.options.CodeStyle
import com.intellij.execution.ExecutionException
import com.intellij.execution.process.CapturingProcessAdapter
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessOutput
import com.intellij.formatting.service.AsyncDocumentFormattingService
import com.intellij.formatting.service.AsyncFormattingRequest
import com.intellij.formatting.service.FormattingService.Feature
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiFile
import com.intellij.psi.codeStyle.CodeStyleManager
import org.elixir_lang.Mix
import org.elixir_lang.annotator.offset
import org.elixir_lang.code_style.CodeStyleSettings
import org.elixir_lang.mix.Project as MixProject
import org.elixir_lang.mix.mixMessage
import org.elixir_lang.psi.ElixirFile
import org.elixir_lang.sdk.condition.SdkCondition
import org.elixir_lang.sdk.condition.SdkConditions
import org.elixir_lang.takeIfValidRoot
import org.elixir_lang.trust.ProjectProcesses
import java.io.FileNotFoundException
import java.nio.charset.StandardCharsets
import java.util.concurrent.Callable

internal class MixFormatFormattingService : AsyncDocumentFormattingService() {

    override fun canFormat(file: PsiFile): Boolean =
        file is ElixirFile &&
            CodeStyle.getCustomSettings(file, CodeStyleSettings::class.java).MIX_FORMAT

    override fun getFeatures(): Set<Feature> = emptySet()

    override fun getNotificationGroupId(): String = "Elixir"

    override fun getName(): String = "mix format"

    override fun createFormattingTask(request: AsyncFormattingRequest): FormattingTask? {
        val formattingContext = request.context
        val psiFile = formattingContext.containingFile
        val project = formattingContext.project

        val workingDirectory = workingDirectory(psiFile) ?: return null
        val sdk = ReadAction.nonBlocking(Callable { (SdkConditions.of(psiFile) as? SdkCondition.Runs)?.elixir }).executeSynchronously()
            ?: return null

        if (!ProjectProcesses.mayStart(project)) {
            // This runs inside the reformat's write command, so the question waits for the command to end.
            ApplicationManager.getApplication().invokeLater({ askThenReformat(psiFile) }, project.disposed)
            return null
        }

        // Build the command line in createFormattingTask() (must be fast and EDT-safe;
        // in sync/headless mode may still run on caller thread). Defer OSProcessHandler
        // creation to run() to avoid runBlockingMaybeCancellable EDT errors in WSL/Eel contexts.
        val commandLine = try {
            Mix.commandLine(emptyMap(), workingDirectory, sdk, ansiEnabled = false, project = project).apply {
                addParameter("format")
                addParameter("-")   // stdin/stdout mode
            }
        } catch (e: FileNotFoundException) {
            LOGGER.info(e)
            return null
        } catch (e: ExecutionException) {
            LOGGER.info(e)
            return null
        }

        return object : FormattingTask {
            @Volatile
            private var handler: OSProcessHandler? = null

            override fun run() {
                // Read here: in sync mode the EDT holds the write lock until the process ends, so a listener can't.
                val text = request.documentText
                val h = try {
                    OSProcessHandler(commandLine.withCharset(StandardCharsets.UTF_8))
                } catch (e: ExecutionException) {
                    request.onError("Mix format", (e.message ?: e.toString()).toNotificationHtml())
                    return
                }
                handler = h

                h.addProcessListener(object : CapturingProcessAdapter() {
                    override fun processTerminated(event: ProcessEvent) {
                        super.processTerminated(event)
                        if (event.exitCode == 0) {
                            request.onTextReady(output.stdout)
                        } else {
                            val error = extractFormatError(output, psiFile.name)
                            val htmlMessage = error.message.toNotificationHtml()
                            if (error.line != null) {
                                // onError(title, message, offset) calls reportErrorAndNavigate -
                                // the platform shows the balloon and moves the caret.
                                val offset = offset(text, error.line, error.column ?: 1)
                                request.onError("Mix format", htmlMessage, offset)
                            } else {
                                request.onError("Mix format", htmlMessage)
                            }
                        }
                    }
                })
                h.startNotify()

                // Write the document text to stdin after starting the process
                h.processInput.use { stdin ->
                    stdin.write(text.toByteArray(StandardCharsets.UTF_8))
                    stdin.flush()
                }

                // Block until the process exits. In normal async mode, run() executes on
                // a background thread; in forced sync/headless mode it runs on the caller
                // formatting thread. Timeout is still enforced via DEFAULT_TIMEOUT.
                h.waitFor()
            }

            override fun cancel(): Boolean {
                handler?.destroyProcess()
                return true
            }

            override fun isRunUnderProgress(): Boolean = true
        }
    }

    companion object {
        private val LOGGER = Logger.getInstance(MixFormatFormattingService::class.java)
    }
}

/** Asks whether [psiFile]'s untrusted project may run `mix format`, once per trust state, and reformats it on Trust. */
private fun askThenReformat(psiFile: PsiFile) {
    val project = psiFile.project
    if (ProjectProcesses.askOncePerTrust(project) && psiFile.isValid) {
        WriteCommandAction.runWriteCommandAction(project) { CodeStyleManager.getInstance(project).reformat(psiFile) }
    }
}

private fun workingDirectory(psiFile: PsiFile): String? =
    ReadAction.nonBlocking(Callable {
        psiFile
            .virtualFile
            ?.let { virtualFile ->
                ProjectRootManager
                    .getInstance(psiFile.project)
                    .fileIndex
                    .getContentRootForFile(virtualFile)
                    ?.takeIfValidRoot()
            }
            ?.takeIf { contentRoot ->
                contentRoot.findChild(MixProject.MIX_EXS) != null
            }
            ?.path
    }).executeSynchronously()

/**
 * Wraps a plain-text error message in HTML suitable for an IntelliJ notification balloon.
 *
 * IntelliJ's [com.intellij.notification.Notification] renders its content as HTML.
 * [StringUtil.escapeXmlEntities] handles `&`, `<`, `>` escaping; `<pre>` preserves
 * both whitespace and newlines in Swing's HTMLEditorKit so the source-context caret
 * lines (`|` blocks) are rendered with correct indentation.
 */
private fun String.toNotificationHtml(): String =
    "<pre>${StringUtil.escapeXmlEntities(this)}</pre>"

/**
 * What a failed `mix format` said.
 *
 * @param message  Human-readable error: the exception line + source snippet, with
 *                 "stdin" replaced by the real filename. Stack frames are stripped.
 * @param line     1-based line number of the error, or null if not parseable.
 * @param column   1-based column number of the error, or null if Mix gave none.
 */
internal data class FormatError(val message: String, val line: Int?, val column: Int?)

// Stack frames look like: "    (module version) path/file.ex:123: Module.function/2"
private val STACK_FRAME_REGEX = Regex("""^\s+\(\S+ \S+\) .+""")
// Location encoded by mix format when reading from stdin: "stdin:line:col", since Elixir 1.14 "stdin.exs:line:col".
// Some syntax errors have no column.
private val STDIN_LOCATION_REGEX = Regex("""stdin(?:\.exs)?(:(\d+)(?::(\d+))?)""")

/**
 * Extracts the actionable error from what a failed `mix format` said.
 *
 * For a syntax error that is:
 *  1. Zero or more deprecation/warning lines
 *  2. "mix format failed for stdin" header
 *  3. The Elixir exception: `** (ErrorType) message` with source-context snippet
 *  4. The OTP/Elixir stack trace (`    (module version) file:line: ...`)
 *
 * We anchor on `** (`, replace `stdin` with `<fileName>`, and drop everything after
 * the first stack-frame line.
 *
 * Example message after extraction (fileName = "my_module.ex"):
 * ```
 * ** (SyntaxError) my_module.ex:16:10: unexpected token: "\"
 *     |
 *  16 |     blah \+ 123
 *     |          ^
 * ```
 */
internal fun extractFormatError(output: ProcessOutput, fileName: String): FormatError {
    val said = output.mixMessage() ?: "mix format exited with code ${output.exitCode}."
    val exceptionIndex = said.indexOf("** (")
    val errorSection = if (exceptionIndex != -1) said.substring(exceptionIndex) else said

    val locationMatch = STDIN_LOCATION_REGEX.find(errorSection)
    val line = locationMatch?.groupValues?.get(2)?.toIntOrNull()
    val column = locationMatch?.groupValues?.get(3)?.toIntOrNull()

    val message = errorSection
        .lines()
        .takeWhile { !STACK_FRAME_REGEX.matches(it) }
        .joinToString("\n")
        .replace(STDIN_LOCATION_REGEX) { fileName + it.groupValues[1] }
        .trim()

    return FormatError(message, line, column)
}
