// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import java.net.URI

internal object SharedBotLink {
    private val urls = Regex("""(?:https://|grokbot://)[^\s<>"\u200B]+""")
    private val botSections = setOf("bot", "grok-bot", "sand", "bots")
    private val otherSections = setOf("plugin", "plugins", "template", "templates", "invite")

    fun botId(text: CharSequence): String? {
        if (text.length > 8_192) return null
        var result: String? = null
        for (match in urls.findAll(text)) {
            val link = match.value.trimEnd('.', ',', ')', ']', '}', '!', '?', ';', '。', '，')
            val parsed = try {
                val uri = URI.create(link)
                if (uri.scheme == "https") {
                    val parts = uri.rawPath.orEmpty().split('/').filter(String::isNotEmpty)
                    if (parts.firstOrNull() !in botSections || parts.any { it in otherSections }) continue
                }
                Contact.parseBotId(link)
            } catch (_: IllegalArgumentException) {
                continue
            }
            if (result != null && result != parsed) return null
            result = parsed
        }
        return result
    }
}
