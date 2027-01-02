package org.elixir_lang.new_project_wizard

import com.intellij.openapi.observable.properties.PropertyGraph
import com.intellij.openapi.observable.util.not
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.BottomGap
import com.intellij.ui.dsl.builder.Cell
import com.intellij.ui.dsl.builder.Panel
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText

/** What a page's [mixNewOptions] hold, as properties of [graph]. */
internal class MixNewData(graph: PropertyGraph = PropertyGraph()) : Data {
    override val mixNewAppProperty = graph.property("")
    override val mixNewModuleProperty = graph.property("")
    override val mixNewSupProperty = graph.property(false)
    override val mixNewUmbrellaProperty = graph.property(false)

    override var mixNewApp by mixNewAppProperty
    override var mixNewModule by mixNewModuleProperty
    override var mixNewSup by mixNewSupProperty
    override var mixNewUmbrella by mixNewUmbrellaProperty
}

/** The app `mix new` makes in a folder called [folderName]: `--app`, or when it is blank the folder's name. */
internal fun Data.otpAppName(folderName: String): String = mixNewApp.ifBlank { folderName }

/**
 * The group of `mix new`'s options, held in [data], for a project in the folder [folderName] names then. Gives the `--app`
 * field, which refuses a name no app can have when the page is applied.
 */
internal fun Panel.mixNewOptions(data: Data, folderName: () -> String): Cell<JBTextField> {
    lateinit var app: Cell<JBTextField>
    @Suppress("DialogTitleCapitalization")
    collapsibleGroup("mix new Options") {
        row("--app") {
            app = textField()
                .bindText(data.mixNewAppProperty)
                .align(AlignX.FILL)
                .validationOnApply { appNameRefusal(data, folderName())?.let(::error) }
        }.bottomGap(BottomGap.SMALL)
        row("--module") {
            textField()
                .bindText(data.mixNewModuleProperty)
                .align(AlignX.FILL)
        }.bottomGap(BottomGap.SMALL)
        row {
            checkBox("--sup")
                .bindSelected(data.mixNewSupProperty)
                .enabledIf(!data.mixNewUmbrellaProperty)
                .comment("Not available for umbrella projects: an umbrella root has no application to supervise.")
        }.bottomGap(BottomGap.SMALL)
        row {
            checkBox("--umbrella")
                .bindSelected(data.mixNewUmbrellaProperty)
        }
    }
    return app
}

private fun appNameRefusal(data: Data, folderName: String): String? {
    val name = data.otpAppName(folderName)
    val rule = "Application name must start with a lowercase ASCII letter, followed by lowercase ASCII letters, numbers, or underscores"
    return when {
        name.matches(APPLICATION_NAME_REGEX) -> null
        data.mixNewApp.isBlank() ->
            "$rule, got: \"$name\". The application name is inferred from the path, if you'd like to explicitly name the application set --app"
        else -> "$rule."
    }
}

private val APPLICATION_NAME_REGEX: Regex = Regex("[a-z]([a-z0-9_])*")
