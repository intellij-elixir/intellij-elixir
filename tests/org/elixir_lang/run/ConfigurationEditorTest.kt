package org.elixir_lang.run

import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.options.SettingsEditorGroup
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import org.elixir_lang.PlatformTestCase
import org.elixir_lang.distillery.configuration.editor.CodeLoadingMode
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
