package org.elixir_lang.model.psi.words

import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import com.intellij.util.indexing.DataIndexer
import com.intellij.util.indexing.FileContent
import com.intellij.util.indexing.FileContentImpl

/** A module whose `render` returns a heredoc sigil named [name] holding [body]. */
internal fun sigil(body: String, name: String = "H") =
    "defmodule C do\n  def render(assigns) do\n    ~$name\"\"\"\n    $body\n    \"\"\"\n  end\nend\n"

/** The keys [indexer] gives a file holding [text]. */
internal fun CodeInsightTestFixture.indexKeys(indexer: DataIndexer<String, Void, FileContent>, text: String): Set<String> {
    configureByText("index.ex", text)

    return runReadActionBlocking { indexer.map(FileContentImpl.createByFile(file.virtualFile, project)).keys }
}
