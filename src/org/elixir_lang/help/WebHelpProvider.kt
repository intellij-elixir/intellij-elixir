package org.elixir_lang.help

import com.intellij.openapi.help.WebHelpProvider as PlatformWebHelpProvider

internal class WebHelpProvider : PlatformWebHelpProvider() {
    override fun getHelpPageUrl(helpTopicId: String): String? = HelpTopic.byId(helpTopicId)?.url
}
