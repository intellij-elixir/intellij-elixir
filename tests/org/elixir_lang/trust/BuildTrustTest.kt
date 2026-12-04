package org.elixir_lang.trust

import com.intellij.compiler.impl.ProjectCompileScope
import com.intellij.openapi.compiler.CompileScope
import com.intellij.openapi.compiler.CompilerMessageCategory
import com.intellij.openapi.compiler.DummyCompileContext
import com.intellij.pom.Navigatable
import org.elixir_lang.jps.shared.BuildTrust
import org.elixir_lang.junit.HeavyTestCase
import org.elixir_lang.junit.onPooledThread
import java.util.Collections

/** What the build process is told of the project's trust, and the question asked before a build. */
class BuildTrustTest : HeavyTestCase() {
    fun testTheBuildProcessIsToldTheProjectsTrust() {
        assertEquals(listOf("-D${BuildTrust.PROPERTY}=true"), TrustParameters(project).vmArguments)
        assertEquals(listOf("-D${BuildTrust.PROPERTY}=false"), untrusted(project) { TrustParameters(project).vmArguments })
    }

    fun testStayingInSafeModeStopsABuildOfAnElixirModule() {
        elixirModule("elixir")
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)
        val context = RecordingContext()

        val goesOn = untrusted(project) { onPooledThread(60_000) { AskBeforeBuild().execute(context) } }

        assertEquals(listOf<Any>(1, false, listOf(ProjectProcesses.REFUSAL)), listOf(question.asked, goesOn, context.errors))
    }

    fun testABuildOfNoElixirModuleAsksNothing() {
        val question = TrustQuestion(TrustQuestion.STAY, testRootDisposable)

        val goesOn = untrusted(project) { onPooledThread(60_000) { AskBeforeBuild().execute(RecordingContext()) } }

        assertEquals(listOf<Any>(0, true), listOf(question.asked, goesOn))
    }

    /** A build of the whole project, recording its error messages. */
    private inner class RecordingContext : DummyCompileContext(project) {
        val errors: MutableList<String> = Collections.synchronizedList(mutableListOf())

        override fun getCompileScope(): CompileScope = ProjectCompileScope(project)

        override fun addMessage(
            category: CompilerMessageCategory,
            message: String?,
            url: String?,
            lineNum: Int,
            columnNum: Int,
            navigatable: Navigatable?,
            moduleNames: Collection<String>?,
        ) {
            if (category == CompilerMessageCategory.ERROR) errors.add(message.orEmpty())
        }
    }
}
