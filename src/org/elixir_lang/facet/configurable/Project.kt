package org.elixir_lang.facet.configurable

import com.intellij.application.options.ModuleAwareProjectConfigurable
import com.intellij.facet.FacetManager
import com.intellij.ide.DataManager
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.options.ConfigurationException
import com.intellij.openapi.options.ex.Settings
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.platform.eel.provider.getEelDescriptor
import com.intellij.platform.ide.progress.ModalTaskOwner
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.HyperlinkLabel
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import org.elixir_lang.Facet
import org.elixir_lang.facet.CapturedSdkModel
import org.elixir_lang.facet.Configurable
import org.elixir_lang.facet.SdksService
import org.elixir_lang.help.HelpTopic
import org.elixir_lang.sdk.choice.RowPick
import org.elixir_lang.sdk.choice.SdkRowsAnswer
import org.elixir_lang.sdk.choice.writeAnswer
import org.elixir_lang.sdk.condition.byName
import org.elixir_lang.sdk.elixir.ElixirSdkAssignment
import org.elixir_lang.sdk.elixir.SdkPickRefusal
import org.elixir_lang.settings.SettingsPageId
import java.awt.BorderLayout
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.BoxLayout
import javax.swing.JComponent
import javax.swing.JPanel

class Project(project: Project) :
    ModuleAwareProjectConfigurable<Configurable>(project, "Elixir", HelpTopic.SMALL_IDES.id) {
    /** Each umbrella app, to its root, which has the entry the app's SDK is picked in; read as the page is made. */
    private var roots: Map<Module, Module> = emptyMap()

    /** The panels Settings has shown, each made as its module is selected. */
    private val panels = mutableListOf<Configurable>()

    override fun isSuitableForModule(module: Module): Boolean =
        ElixirSdkAssignment.target(module) == ElixirSdkAssignment.Target.FACET && module !in roots

    override fun createComponent(): JComponent {
        // Settings makes a page inside a read action, where the chooser's modal progress can't run.
        roots = ReadAction.computeBlocking<Map<Module, Module>, Throwable> {
            ElixirSdkAssignment.appRoots(ModuleManager.getInstance(project).modules.asList())
        }
        val base = super.createComponent()
        return JPanel(BorderLayout()).apply {
            add(createHeaderPanel(), BorderLayout.NORTH)
            base?.let { add(it, BorderLayout.CENTER) }
        }
    }

    /**
     * Guidance shown at the top of the Elixir settings page: each Mix project's SDK is picked or added here, and SDKs
     * are edited on the child pages. The links navigate to those child pages.
     */
    private fun createHeaderPanel(): JComponent {
        val intro = JBLabel(
            "<html>Pick an Elixir SDK for each Mix project, or add one from disk or from the installs found on this machine. " +
                "Elixir and Erlang SDKs are edited on the pages below.</html>"
        ).apply { alignmentX = Component.LEFT_ALIGNMENT }

        val linksRow = JPanel(FlowLayout(FlowLayout.LEFT, 12, 0)).apply {
            alignmentX = Component.LEFT_ALIGNMENT
            add(settingsLink("Manage Elixir SDKs", SettingsPageId.ELIXIR_SDKS.id))
            add(settingsLink("Manage Internal Erlang SDKs", SettingsPageId.ERLANG_SDKS.id))
        }

        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = JBUI.Borders.empty(8, 8, 12, 8)
            add(intro)
            add(linksRow)
        }
    }

    /** A hyperlink that navigates to the child configurable with [configurableId] within Settings. */
    private fun settingsLink(text: String, configurableId: String): HyperlinkLabel =
        HyperlinkLabel(text).apply {
            addHyperlinkListener {
                val settings = Settings.KEY.getData(DataManager.getInstance().getDataContext(this))
                settings?.find(configurableId)?.let { settings.select(it) }
            }
        }

    @Suppress("UnstableApiUsage") // Project.getEelDescriptor is experimental.
    override fun createModuleConfigurable(module: Module): Configurable {
        val panel = object : Configurable(module, project.getEelDescriptor(), roots.filterValues(module::equals).keys.sortedWith(byName { it.name })) {
            override fun applySdk(sdk: Sdk?) {
                WriteAction.run<Throwable> {
                    if (sdk == null) FacetManager.getInstance(module).getFacetByType(Facet.ID)?.sdk = null
                    val picks = sdk?.let { mapOf(module to RowPick.Own(it)) }.orEmpty()
                    writeAnswer(project, SdkRowsAnswer(null, picks, null, mapOf(module to apps)))
                }
            }
        }
        panels += panel
        return panel
    }

    /** Each panel writes as it is applied, so a refused one stops the page before the first. */
    override fun apply() {
        SdksService.getInstance()!!.followNow()
        refusal()?.let { throw ConfigurationException(it) }
        super.apply()
    }

    /** Why a panel's change can't be applied, null when each can. */
    private fun refusal(): String? {
        val changed = panels.filter(Configurable::isModified)
        changed.firstNotNullOfOrNull(Configurable::clearingRefusal)?.let { return it }
        val picks = changed.mapNotNull(Configurable::selected)
        if (picks.isEmpty()) return null
        val sdksModel = SdksService.getInstance()!!.modelFor(project)
        val sdkModel = CapturedSdkModel(sdksModel, sdksModel.sdks)
        return runWithModalProgressBlocking(ModalTaskOwner.project(project), "Checking Elixir SDKs...", TaskCancellation.nonCancellable()) {
            readAction { picks.firstNotNullOfOrNull { SdkPickRefusal.ofBroken(it, sdkModel) } }
        }
    }

    override fun disposeUIResources() {
        super.disposeUIResources()
        panels.clear()
    }
}
