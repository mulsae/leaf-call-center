// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import java.net.URI
import java.util.Locale

internal data class Contact(
    val key: String,
    val provider: Provider,
    val name: String,
    val botId: String = "",
    val anchor: String = "",
) {
    enum class Provider(
        val appId: String,
        val web: String,
        val title: String,
        val mark: String,
        val start: String = "",
        val end: String = "",
    ) {
        BOT("ai.x.grok.bot", "", "Grok Bot", "G",
            "Start voice chat | 음성 채팅 시작 | 음성 대화 시작", "Hang up | 통화 끊기 | 통화 종료"),
        DOT("com.openai.chatgpt", "", "ChatGPT Dot", "D",
            "Call your dot | Call dot | 닷에 전화 | 닷 통화", "End call | Hang up | 통화 종료 | 통화 끊기"),
        DUET("com.anthropic.aibo", "https://claude.ai/duet", "Claude Duet", "C"),
        CHATGPT("com.openai.chatgpt", "https://chatgpt.com/", "ChatGPT", "O",
            "Start voice mode | Voice mode | Start voice conversation | 음성 모드 | 음성 대화 시작",
            "End voice conversation | End voice mode | 음성 대화 종료 | 음성 모드 종료"),
        GROK("ai.x.grok", "https://grok.com/", "Grok", "G",
            "Start voice mode | Voice mode | 음성 모드 | 음성 모드 시작",
            "End voice mode | End voice session | End call | 음성 모드 종료 | 통화 종료"),
        CLAUDE("com.anthropic.claude", "https://claude.ai/", "Claude", "C",
            "Start voice mode | Voice mode | 음성 모드 | 음성 대화 시작",
            "End voice mode | End voice conversation | 음성 모드 종료 | 음성 대화 종료"),
    }

    companion object {
        private val idPattern = Regex("[a-zA-Z0-9_-]{1,128}")
        private val webPath = Regex("/(?:[^/]+/)+[a-zA-Z0-9_-]{1,128}/?")
        private val botLinkHosts = setOf("x.ai", "grok.com", "grok.bot", "www.grok.com", "www.x.ai")

        fun parseBotId(input: String): String {
            val value = input.trim()
            if (idPattern.matches(value)) return value

            val uri = URI.create(value)
            val host = uri.host?.lowercase(Locale.ROOT)
            if (uri.scheme == "grokbot" && host == "app" &&
                (uri.path == "/v1/agent" || uri.path == "/v1/prompt")
            ) {
                val id = uri.rawQuery?.split('&')?.firstOrNull {
                    it.startsWith("id=") && idPattern.matches(it.substring(3))
                }
                if (id != null) return id.substring(3)
            }

            val path = uri.rawPath
            if (uri.scheme == "https" && host in botLinkHosts && uri.userInfo == null &&
                path != null && webPath.matches(path)
            ) {
                return path.removeSuffix("/").substringAfterLast('/')
            }
            throw IllegalArgumentException("Grok Bot ID 또는 공식 봇 링크를 입력하세요.")
        }
    }
}
