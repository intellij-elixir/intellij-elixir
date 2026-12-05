package org.elixir_lang.create_module

import com.intellij.ide.fileTemplates.InternalTemplateBean
import org.elixir_lang.junit.LightTestCase
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

class InternalFileTemplateTest : LightTestCase() {
    /** Settings > Editor > File and Code Templates lists only registered internal templates. */
    fun testEveryInternalTemplateIsRegistered() {
        // `ExUnit.Case.exs.ft` is the template `ExUnit.Case`.
        val shipped = Path.of("resources/fileTemplates/internal")
            .listDirectoryEntries("*.ft")
            .map { it.name.removeSuffix(".ft").substringBeforeLast('.') }
        val registered = InternalTemplateBean.EP_NAME.extensionList.map { it.name }.toSet()

        assertFalse("the plugin ships templates", shipped.isEmpty())
        assertEquals(emptyList<String>(), shipped.filterNot { it in registered }.sorted())
    }
}
