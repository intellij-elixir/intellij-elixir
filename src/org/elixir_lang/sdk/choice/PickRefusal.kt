package org.elixir_lang.sdk.choice

import com.intellij.openapi.util.NlsContexts

/** Why a wizard refuses a row with no SDK. */
internal fun pickRefusal(): @NlsContexts.DialogMessage String = "An Elixir SDK must be chosen."
