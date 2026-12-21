// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

internal class CallAttempt(contact: Contact, end: Boolean) {
    private val title = "${contact.name} · ${if (end) "끊기" else "통화 시작"}"
    var route = "대기"
    var screenSeen = false
    var anchorMatched: Boolean? = null
    var buttonCount: Int? = null
    var scanComplete = true
    var result = "대기"

    fun details(): String {
        val screen = if (screenSeen) "공식 앱 화면 확인" else "공식 앱 화면 미확인"
        val anchor = when (anchorMatched) {
            true -> "일치"
            false -> "미일치"
            null -> "검사 전 또는 설정 생략"
        }
        val button = when {
            buttonCount == null -> "검사 전"
            (buttonCount ?: 0) >= 2 -> "여러 개 일치"
            !scanComplete -> "화면 검사 미완료"
            buttonCount == 1 -> "한 개 일치"
            else -> "일치 항목 없음"
        }
        return "$title\n\n열기 · $route\n화면 · $screen\n채팅 이름 · $anchor\n통화 버튼 · $button\n결과 · $result"
    }

    companion object {
        var latest: CallAttempt? = null
            private set

        fun begin(contact: Contact, end: Boolean) = CallAttempt(contact, end).also { latest = it }
    }
}
