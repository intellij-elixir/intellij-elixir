package org.elixir_lang.run

import com.intellij.execution.ui.CommonProgramParametersPanel
import com.intellij.execution.ui.MacroComboBoxWithBrowseButton
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.options.SettingsEditorGroup
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.LabeledComponent
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.ui.components.fields.ExtendableTextField
import com.intellij.util.ui.UIUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.distillery.configuration.editor.CodeLoadingMode
import org.elixir_lang.sdk.erlang_dependent.Asked
import org.elixir_lang.sdk.erlang_dependent.ScriptedFileChooserFactory
import org.jdom.Element
import javax.swing.JComponent
import org.elixir_lang.distillery.Configuration as DistilleryConfiguration
import org.elixir_lang.distillery.configuration.Factory as DistilleryFactory
import org.elixir_lang.elixir.Configuration as ElixirConfiguration
import org.elixir_lang.elixir.configuration.Factory as ElixirFactory
import org.elixir_lang.espec.Configuration as ESpecConfiguration
import org.elixir_lang.exunit.Configuration as ExUnitConfiguration
import org.elixir_lang.iex.Configuration as IExConfiguration
import org.elixir_lang.iex.configuration.Factory as IExFactory
import org.elixir_lang.iex.mix.Configuration as IExMixConfiguration
import org.elixir_lang.iex.mix.configuration.Factory as IExMixFactory
import org.elixir_lang.mix.Configuration as MixConfiguration
import org.elixir_lang.mix.configuration.Factory as MixFactory

/** The editors of the run configurations the plugin adds. */
class ConfigurationEditorTest : PlatformTestCase() {
    fun testElixir() = assertEditorKeepsEveryField(::elixir, {
        programParameters = "--no-halt script.exs"
        erlArguments = "-sname elixir_row"
    }) { mapOf("erl arguments" to it.erlArguments) }

    fun testIex() = assertEditorKeepsEveryField(::iex, {
        programParameters = "--dot-iex .iex.exs"
        erlArguments = "-sname iex_row"
    }) { mapOf("erl arguments" to it.erlArguments) }

    fun testIexMix() = assertEditorKeepsEveryField(::iexMix, {
        programParameters = "phx.server"
        iexArguments = "--dot-iex .iexa.exs"
        erlArguments = "-sname iex_mix_row"
    }) { mapOf("iex arguments" to it.iexArguments, "erl arguments" to it.erlArguments) }

    fun testMix() = assertEditorKeepsEveryField(::mix, {
        programParameters = "run --no-start"
        elixirArguments = "--no-halt"
        erlArguments = "-sname mix_row"
    }) { mapOf("elixir arguments" to it.elixirArguments, "erl arguments" to it.erlArguments) }

    fun testExUnit() = assertEditorKeepsEveryField(::exUnit, {
        programParameters = "--trace test/a_test.exs"
        elixirArguments = "--no-halt"
        erlArguments = "-sname ex_unit_row"
    }) { mapOf("elixir arguments" to it.elixirArguments, "erl arguments" to it.erlArguments) }

    fun testESpec() = assertEditorKeepsEveryField(::espec, {
        programParameters = "spec/a_spec.exs"
        elixirArguments = "--no-halt"
        erlArguments = "-sname espec_row"
    }) { mapOf("elixir arguments" to it.elixirArguments, "erl arguments" to it.erlArguments) }

    fun testDistillery() = assertEditorKeepsEveryField(::distillery, {
        programParameters = "console --verbose"
        releaseCLIPath = "/release/bin/app"
        erlArguments = "-sname distillery_row"
        extraArguments = "--extra"
        codeLoadingMode = CodeLoadingMode.INTERACTIVE
        logDirectory = "/release/log"
        replaceOSVars = true
        sysConfigPath = "/release/sys.config"
        releaseConfigDirectory = "/release/config"
        pipeDirectory = "/release/pipe"
        wantsPTY = true
    }) {
        mapOf(
            "release CLI path" to it.releaseCLIPath?.let(FileUtil::toSystemIndependentName),
            "erl arguments" to it.erlArguments,
            "extra arguments" to it.extraArguments,
            "code loading mode" to it.codeLoadingMode,
            "log directory" to it.logDirectory?.let(FileUtil::toSystemIndependentName),
            "replace OS vars" to it.replaceOSVars,
            "sys.config path" to it.sysConfigPath?.let(FileUtil::toSystemIndependentName),
            "release config directory" to it.releaseConfigDirectory?.let(FileUtil::toSystemIndependentName),
            "pipe directory" to it.pipeDirectory?.let(FileUtil::toSystemIndependentName),
            "wants PTY" to it.wantsPTY,
        )
    }

    fun testEveryFolderChooserIsGivenTheProject() {
        val chooserFactory = ScriptedFileChooserFactory(Asked()).install(testRootDisposable)
        val configurations = mapOf(
            "elixir" to elixir(),
            "iex" to iex(),
            "iex.mix" to iexMix(),
            "mix" to mix(),
            "exunit" to exUnit(),
            "espec" to espec(),
            "distillery" to distillery(),
        )
        val choosers = mutableMapOf<String, Project?>()

        configurations.forEach { (name, configuration) ->
            val component = editor(configuration).component
            val panel = UIUtil.findComponentsOfType(component, CommonProgramParametersPanel::class.java).single()
            val pathFields = UIUtil.findComponentsOfType(component, MacroComboBoxWithBrowseButton::class.java)
            val textFields = listOf((panel.workingDirectoryAccessor as TextFieldWithBrowseButton).textField) +
                pathFields.map { it.editor.editorComponent }

            textFields.forEachIndexed { index, textField ->
                val before = chooserFactory.projects.size
                (textField as ExtendableTextField).extensions.forEach { it.actionOnClick?.run() }

                assertEquals("$name field $index opened one chooser", before + 1, chooserFactory.projects.size)
                choosers["$name field $index"] = chooserFactory.projects.last()
            }
        }

        // Working directory in all seven, and distillery's five path fields.
        assertEquals(12, choosers.size)
        assertEquals(choosers.mapValues { project }, choosers)
    }

    fun testASavedNullForReplaceOsVarsIsLeftOut() {
        assertEquals(mapOf("KEPT" to "kept"), loaded(mapOf("REPLACE_OS_VARS" to "null", "KEPT" to "kept")).envs)
    }

    fun testASavedFalseForReplaceOsVarsIsLeftOut() {
        assertEquals(mapOf("KEPT" to "kept"), loaded(mapOf("REPLACE_OS_VARS" to "false", "KEPT" to "kept")).envs)
    }

    fun testAnyOtherSavedReplaceOsVarsIsKept() {
        for (saved in listOf("true", "1")) {
            assertEquals(mapOf("REPLACE_OS_VARS" to saved), loaded(mapOf("REPLACE_OS_VARS" to saved)).envs)
        }
    }

    fun testReplaceOsVarsOffersFalseAndTrue() {
        val offered = replaceOsVars(editor(distillery()).component)
        assertEquals(listOf(false, true), (0 until offered.itemCount).map(offered::getItemAt))

        for ((choice, environment) in listOf(false to emptyMap(), true to mapOf("REPLACE_OS_VARS" to "true"))) {
            val holdingOtherChoice = { distillery().apply { replaceOSVars = !choice } }
            val editor = editor(distillery())
            editor.resetFrom(holdingOtherChoice())
            replaceOsVars(editor.component).selectedItem = choice
            val applied = holdingOtherChoice()
            editor.applyTo(applied)

            assertEquals(environment, applied.envs)

            val reopened = editor(distillery())
            reopened.resetFrom(holdingOtherChoice())
            reopened.resetFrom(applied)
            assertEquals(choice, replaceOsVars(reopened.component).selectedItem)
        }
    }

    private fun replaceOsVars(component: JComponent): ComboBox<*> =
        UIUtil.findComponentsOfType(component, LabeledComponent::class.java)
            .single { it.text == "Replace OS vars" }
            .component as ComboBox<*>

    /** A distillery configuration as it loads when [environment] was saved with it. */
    private fun loaded(environment: Map<String, String>): DistilleryConfiguration {
        val saved = Element("configuration")
        distillery().apply { envs = environment }.writeExternal(saved)

        return distillery().apply { readExternal(saved) }
    }

    private fun <C : Configuration> assertEditorKeepsEveryField(
        newConfiguration: () -> C,
        fill: C.() -> Unit,
        ownFields: (C) -> Map<String, Any?>,
    ) {
        val fields = { configuration: C ->
            mapOf(
                "program parameters" to configuration.programParameters,
                "working directory" to configuration.workingDirectory?.let(FileUtil::toSystemIndependentName),
                "environment" to configuration.envs.toMap(),
                "pass parent environment" to configuration.isPassParentEnvs,
                "module" to configuration.configurationModule.module,
            ) + ownFields(configuration)
        }

        for (passParentEnvironment in listOf(true, false)) {
            val written = newConfiguration().apply {
                workingDirectory = myFixture.tempDirPath
                envs = mapOf("MIX_ENV" to "dev")
                isPassParentEnvs = passParentEnvironment
                configurationModule.module = myFixture.module
                fill()
            }
            val applied = newConfiguration()
            // So that an editor that applies nothing can't leave the expected value behind.
            applied.isPassParentEnvs = !passParentEnvironment
            val editor = editor(written)

            editor.resetFrom(written)
            editor.applyTo(applied)

            assertEquals(fields(written), fields(applied))
        }
    }

    /** The first editor of [configuration]'s group, which has no component of its own. */
    private fun <C : Configuration> editor(configuration: C): SettingsEditor<C> {
        @Suppress("UNCHECKED_CAST")
        val group = configuration.configurationEditor as SettingsEditorGroup<C>
        Disposer.register(testRootDisposable, group)

        return group.editors.first().second
    }

    private fun elixir() = ElixirFactory.createTemplateConfiguration(project) as ElixirConfiguration

    private fun iex() = IExFactory.createTemplateConfiguration(project) as IExConfiguration

    private fun iexMix() = IExMixFactory.createTemplateConfiguration(project) as IExMixConfiguration

    private fun mix() = MixFactory.createTemplateConfiguration(project) as MixConfiguration

    private fun exUnit() = ExUnitConfiguration("ExUnit", project)

    private fun espec() = ESpecConfiguration("ESpec", project)

    private fun distillery() = DistilleryFactory.createTemplateConfiguration(project) as DistilleryConfiguration
}
