package org.elixir_lang.expander

import com.intellij.lang.injection.InjectedLanguageManager
import com.intellij.openapi.project.DumbService
import com.intellij.psi.PsiElement
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.stubs.StubIndex
import com.intellij.util.indexing.FileBasedIndex
import org.elixir_lang.parser_definition.ParsingTestCase
import org.mockito.Mockito

/**
 * [LexicalAliases.protocolSettledBy] where nothing but the `defimpl`'s file is there to read, as in a stub build: this
 * project has no index, no resolve cache and no other file, so a rule that asked for one would throw.
 */
class SettledProtocolRowsTest : ParsingTestCase() {
    override fun setUp() {
        super.setUp()
        val injected = Mockito.mock(InjectedLanguageManager::class.java) { call ->
            when (call.method.name) {
                "getInjectionHost" -> null
                "getTopLevelFile" -> call.getArgument<PsiElement>(0).containingFile
                else -> error("asked ${call.method}")
            }
        }
        project.registerService(InjectedLanguageManager::class.java, injected)
        // As while a file is indexed.
        val dumb = Mockito.mock(DumbService::class.java) { call -> if (call.method.name == "isDumb") true else error("asked ${call.method}") }
        project.registerService(DumbService::class.java, dumb)
    }

    fun testNothingElseIsThere() {
        assertNull(runCatching { StubIndex.getInstance() }.getOrNull())
        assertNull(runCatching { FileBasedIndex.getInstance() }.getOrNull())
        assertNull(runCatching { ResolveCache.getInstance(project) }.getOrNull())
    }

    /** A protocol the text settles is the one Elixir gives, and each row not marked `?` is settled. */
    fun testRows() {
        val rows = SettledProtocolFiles.rows()
        assertEquals(SettledProtocolFiles.elixir.keys, rows.map { it.name }.toSet())

        val settled = rows.associateWith { row ->
            LexicalAliases.protocolSettledBy(SettledProtocolFiles.rowsDefimpl(createPsiFile("row", row.text)))?.removePrefix("Elixir.")
        }

        assertEquals(
            settled.map { (row, module) -> "${row.name}: ${if (module == null && row.mayBeUnsettled) null else SettledProtocolFiles.elixir[row.name]}" }
                .joinToString("\n"),
            settled.map { (row, module) -> "${row.name}: $module" }.joinToString("\n")
        )
    }

    fun testElixirsOwnFilesAskForNothingElse() {
        val settled = SettledProtocolFiles.elixirsOwn().values.flatMap { text ->
            SettledProtocolFiles.defimpls(createPsiFile("elixir", text)).map(LexicalAliases::protocolSettledBy)
        }

        assertTrue("$settled", settled.count { it != null } > settled.size / 2)
    }
}
