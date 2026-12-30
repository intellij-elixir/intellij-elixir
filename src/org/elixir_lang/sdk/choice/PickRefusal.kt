package org.elixir_lang.sdk.choice

import com.intellij.ide.JavaUiBundle
import com.intellij.openapi.util.NlsContexts

/** Why a wizard refuses a row with no SDK, in the Java plugin's words. */
internal fun pickRefusal(): @NlsContexts.DialogMessage String = JavaUiBundle.message("title.no.jdk.specified")
