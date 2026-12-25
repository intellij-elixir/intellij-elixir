package org.elixir_lang.facet

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.projectRoots.Sdk
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.roots.ui.configuration.SdkComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.UIUtil
import org.elixir_lang.sdk.SdkFixtures
import org.elixir_lang.sdk.choice.items
import org.elixir_lang.sdk.choice.text
import javax.swing.JComponent

/** The one SDK field in [this] page or panel. */
internal fun JComponent.sdkField(): SdkComboBox = UIUtil.findComponentsOfType(this, SdkComboBox::class.java).single()

/** What [this] field shows: an SDK's name, "invalid" and the name of one it doesn't have, or "<None>". */
internal val SdkComboBox.shown: String get() = text(selectedItem)

/** Each row of [this] field, as [shown] says it. */
internal val SdkComboBox.rows: List<String> get() = items().map(::text)

/** Makes [sdk] [project]'s SDK until [disposable] is disposed. */
internal fun projectSdkUntil(project: Project, sdk: Sdk, disposable: Disposable) {
    val before = ProjectRootManager.getInstance(project).projectSdk
    Disposer.register(disposable) { SdkFixtures.setProjectSdk(project, before) }
    SdkFixtures.setProjectSdk(project, sdk)
}
