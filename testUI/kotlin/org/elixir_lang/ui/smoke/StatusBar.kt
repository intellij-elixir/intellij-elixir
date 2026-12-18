package org.elixir_lang.ui.smoke

import com.intellij.driver.sdk.ui.components.common.dialogs.ideStatusBar
import com.intellij.driver.sdk.ui.components.common.ideFrame
import org.elixir_lang.ui.code_intelligence.FeatureProbes
import org.elixir_lang.ui.code_intelligence.Reading

/**
 * The status bar's Elixir SDK widget's text with [file] open, read while Settings > ... > Experimental Settings' box for
 * the widget is ticked.
 */
internal fun FeatureProbes.sdkWidgetShown(file: String): Reading = probe {
    whileTicked(listOf("Languages & Frameworks", "Elixir", "Experimental Settings"), WIDGET_BOX) {
        editor(file, "", 0)
        var shown: String? = null
        until { sdkWidget().also { shown = it } != null }
        shown ?: "no Elixir SDK widget among: ${widgets().joinToString { it.text }}"
    }
}

/** The widget's tool tip names Elixir in every state it shows. */
private fun FeatureProbes.sdkWidget(): String? = widgets().firstOrNull { "Elixir" in it.toolTipText }?.text

private fun FeatureProbes.widgets() = driver.ideFrame().ideStatusBar().widgetStatusBarPanel.widgets.list()

private const val WIDGET_BOX = "Enable Status Bar Widget showing if the Elixir SDK is correctly configured"
