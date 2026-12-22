// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.Locale

@Suppress("DEPRECATION") // Android 10 still uses pooled accessibility nodes.
class CallAccessibilityService : AccessibilityService() {
    internal enum class Connection(val label: String) {
        OFF("꺼짐"), WAITING("연결 대기"), READY("연결됨"),
    }

    private val handler = Handler(Looper.getMainLooper())
    private val pollTask = Runnable(::poll)
    private val observeTask = Runnable(::observeForegroundCall)
    private val store by lazy { ContactStore(this) }
    private var pending: Request? = null
    private var watched: Watch? = null
    private var nextPollAt = Long.MAX_VALUE

    override fun onServiceConnected() {
        connected = this
        val deferred = deferredCall
        deferredCall = null
        bindHandler.removeCallbacks(bindTimeout)
        deferred?.start?.invoke(this)
        onReadyChanged?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val appId = event?.packageName?.toString() ?: return
        val request = pending
        if (request != null) {
            if (appId == request.appId) {
                schedulePoll(maxOf(SystemClock.uptimeMillis() + 100L, request.lastPollAt + POLL_MS))
            }
            return
        }
        val watch = watched ?: return
        if (appId == watch.appId && !handler.hasCallbacks(observeTask)) {
            handler.postDelayed(observeTask, OBSERVE_MS)
        }
    }

    override fun onInterrupt() = clearRequest()

    override fun onUnbind(intent: Intent?): Boolean {
        disconnected()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnected()
        super.onDestroy()
    }

    private fun disconnected() {
        clearRequest()
        stopWatching()
        if (connected !== this) return
        connected = null
        onReadyChanged?.invoke()
    }

    private fun clearRequest(reason: String = "검사 중단") {
        val request = pending
        if (request?.attempt?.result == "화면 확인 중") {
            request.attempt.result = reason
        } else if (request?.attempt?.result == "버튼 누름 · 상태 확인 중") {
            request.attempt.result = "버튼 누름 · 통화 상태 미확인"
        }
        val watch = request?.watch
        if (watch != null && ((!request.end && GrokCallStatus.call?.phase == GrokCallStatus.Phase.CONNECTING)
                || (request.end && request.clicked && GrokCallStatus.call?.phase != GrokCallStatus.Phase.ENDED))
        ) {
            GrokCallStatus.uncertain(watch.key)
        }
        pending = null
        nextPollAt = Long.MAX_VALUE
        handler.removeCallbacks(pollTask)
    }

    private fun stopWatching() {
        watched?.let { GrokCallStatus.uncertain(it.key) }
        watched = null
        handler.removeCallbacks(observeTask)
    }

    private fun poll() {
        nextPollAt = Long.MAX_VALUE
        val request = pending ?: return
        request.lastPollAt = SystemClock.uptimeMillis()
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) {
            clearRequest("기기 잠김")
            return
        }

        val root = rootInActiveWindow
        val foreground = root?.packageName?.toString()
        val inTarget = foreground == request.appId
        try {
            if (root != null && inTarget) {
                request.seenTarget = true
                request.attempt?.screenSeen = true
                if (request.end && endedCall(request.watch)) {
                    finishRequest(request)
                    return
                } else if (request.clicked) {
                    val watch = checkNotNull(request.watch)
                    if (observe(root, watch, request.takeIf { it.end })) {
                        finishRequest(request)
                        return
                    }
                    if (!request.end && request.returnToDashboard &&
                        SystemClock.uptimeMillis() >= request.deadline && watch.canReturnWithoutStatus(root)
                    ) {
                        clearRequest()
                        showDashboard()
                        return
                    }
                } else if (tryControl(root, request)) {
                    val watch = request.watch
                    if (watch == null) {
                        request.attempt?.result = "버튼 누름"
                        clearRequest()
                        return
                    }
                    request.clicked = true
                    request.clickWindow = root.windowId
                    request.attempt?.result = "버튼 누름 · 상태 확인 중"
                    if (!request.end) watched = watch
                    request.deadline = SystemClock.uptimeMillis() + STATUS_WAIT_MS
                }
            } else if (request.seenTarget && foreground != null && foreground !in SYSTEM_WINDOWS) {
                clearRequest("다른 화면으로 이동")
                return
            }
        } finally {
            root?.recycle()
        }

        if (SystemClock.uptimeMillis() >= request.deadline) {
            if (request.clicked) {
                clearRequest("제한 시간 안에 통화 상태 미확인")
                if (request.end && request.returnToDashboard && inTarget) showDashboard()
            } else {
                val reason = when {
                    !request.seenTarget -> "공식 앱 화면이 열리지 않았어요."
                    !request.buttonScreenReady && request.needsChat -> "등록한 채팅방 화면을 확인하지 못했어요."
                    request.end -> "끊기 버튼을 찾지 못했어요. 공식 앱에서 통화를 확인하세요."
                    else -> "통화 버튼을 찾지 못했어요. 공식 앱에서 직접 누르세요."
                }
                Toast.makeText(this, reason, Toast.LENGTH_LONG).show()
                clearRequest(reason)
            }
        } else {
            val interval = if (request.end || request.buttonScreenReady || request.clicked) POLL_MS else LOADING_POLL_MS
            schedulePoll(minOf(request.deadline, SystemClock.uptimeMillis() + interval))
        }
    }

    private fun schedulePoll(at: Long) {
        if (at >= nextPollAt) return
        handler.removeCallbacks(pollTask)
        nextPollAt = at
        handler.postAtTime(pollTask, at)
    }

    private fun endedCall(watch: Watch?): Boolean =
        watch != null && GrokCallStatus.call?.let { it.key == watch.key && it.phase == GrokCallStatus.Phase.ENDED } == true

    private fun finishRequest(request: Request) {
        request.attempt?.result = if (request.end) "통화 종료 확인" else "통화 연결 확인"
        clearRequest()
        if (request.returnToDashboard) showDashboard()
    }

    private fun observeForegroundCall() {
        val watch = watched ?: return
        if (pending != null) return
        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() == watch.appId &&
                (watch.anchor.isEmpty() || hasLabel(root, watch.anchor, watch.appId))
            ) {
                if (observe(root, watch) && endedCall(watch) && store.grokBotReturnEnabled) showDashboard()
            }
        } finally {
            root.recycle()
        }
    }

    private fun observe(root: AccessibilityNodeInfo, watch: Watch, endRequest: Request? = null): Boolean {
        val hangUpVisible = buttonPresence(root, watch.end, watch.appId)
        if (hangUpVisible == false && (endRequest != null || GrokCallStatus.call?.startedAt != null)) {
            val finished = buttonPresence(root, watch.start, watch.appId) == true || hasLabel(root, FINISHED, watch.appId)
            if (finished || (endRequest != null && confirmedDisappearance(root, watch, endRequest))) {
                GrokCallStatus.ended(watch.key)
                stopWatching()
                return true
            }
        } else {
            endRequest?.missingEndSince = null
        }
        if (endRequest == null && hangUpVisible == true && !hasLabel(root, DIALING, watch.appId) &&
            hasLabel(root, watch.connected, watch.appId)
        ) {
            GrokCallStatus.connected(watch.key)
            return true
        }
        return false
    }

    private fun confirmedDisappearance(root: AccessibilityNodeInfo, watch: Watch, request: Request): Boolean {
        val sameScreen = request.clickWindow >= 0 && root.windowId == request.clickWindow &&
            (watch.anchor.isEmpty() || hasLabel(root, watch.anchor, watch.appId))
        if (!sameScreen || hasLabel(root, watch.connected, watch.appId) || hasLabel(root, DIALING, watch.appId)) {
            request.missingEndSince = null
            return false
        }
        val now = SystemClock.uptimeMillis()
        val firstMissing = request.missingEndSince ?: now.also { request.missingEndSince = it }
        return now - firstMissing >= END_SETTLE_MS
    }

    private fun notificationEnded(key: String) {
        val request = pending
        val endRequest = request?.takeIf { it.end && it.watch?.key == key }
        if (request != null && endRequest == null) return
        val watch = endRequest?.watch ?: watched?.takeIf { it.key == key } ?: return
        val root = rootInActiveWindow
        val foreground = root?.packageName?.toString()
        root?.recycle()
        stopWatching()
        if (endRequest != null) {
            endRequest.attempt?.result = "통화 종료 확인"
            clearRequest()
        }
        if (foreground == watch.appId && (endRequest?.returnToDashboard ?: store.grokBotReturnEnabled)) showDashboard()
    }

    private fun showDashboard() {
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) return
        startActivity(Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
        ))
    }

    private fun tryControl(root: AccessibilityNodeInfo, request: Request): Boolean {
        val anchored = if (request.anchor.isEmpty()) {
            request.navigation.isEmpty() || request.navigated
        } else {
            hasLabel(root, request.anchor, request.appId)
        }
        if (request.anchor.isNotEmpty()) request.attempt?.anchorMatched = anchored
        if (request.needsChat && anchored != request.buttonScreenReady) {
            request.buttonScreenReady = anchored
            request.deadline = if (anchored) {
                minOf(SystemClock.uptimeMillis(), request.openDeadline) + BUTTON_WAIT_MS
            } else {
                request.openDeadline
            }
        }
        if (anchored && clickOnlyMatch(root, request.button, request.appId, request.attempt)) return true
        if (!request.navigated && request.navigation.isNotEmpty()) {
            request.navigated = clickOnlyMatch(root, request.navigation, request.appId)
        }
        return false
    }

    private inner class Watch(val appId: String, rules: GrokCallControls) {
        val key = rules.key
        val start = selectors(rules.start)
        val end = selectors(rules.end) - start
        val connected = selectors(rules.connected)
        val anchor = selectors(rules.anchor)

        fun canReturnWithoutStatus(root: AccessibilityNodeInfo) =
            buttonPresence(root, end, appId) == true && !hasLabel(root, DIALING, appId)
    }

    private fun hasLabel(root: AccessibilityNodeInfo, terms: Set<String>, appId: String): Boolean {
        if (terms.isEmpty()) return false
        return Scan(terms, appId, findButton = false).use { scan ->
            scan.visit(root)
            scan.count > 0
        }
    }

    private fun buttonPresence(root: AccessibilityNodeInfo, terms: Set<String>, appId: String): Boolean? {
        if (terms.isEmpty()) return null
        return Scan(terms, appId, findButton = true).use { scan ->
            scan.visit(root)
            when {
                scan.count > 0 -> true
                scan.complete -> false
                else -> null
            }
        }
    }

    private fun clickOnlyMatch(
        root: AccessibilityNodeInfo,
        terms: Set<String>,
        appId: String,
        attempt: CallAttempt? = null,
    ): Boolean {
        if (terms.isEmpty()) return false
        return Scan(terms, appId, findButton = true, unique = true).use { scan ->
            scan.visit(root)
            if (attempt != null) {
                attempt.buttonCount = scan.count
                attempt.scanComplete = scan.complete
            }
            scan.complete && scan.count == 1 &&
                scan.match?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
    }

    private class Scan(
        private val terms: Set<String>,
        private val appId: String,
        private val findButton: Boolean,
        private val unique: Boolean = false,
    ) : AutoCloseable {
        var complete = true
            private set
        var count = 0
            private set
        var match: AccessibilityNodeInfo? = null
            private set
        private var remaining = 1600

        fun visit(node: AccessibilityNodeInfo, depth: Int = 0) {
            if (remaining-- <= 0 || depth >= 80) {
                complete = false
                return
            }
            val eligible = !node.isPassword && !node.isEditable && node.isVisibleToUser &&
                node.packageName?.toString() == appId && (!findButton || (node.isEnabled && node.isClickable))
            if (eligible && (matches(node.text) || matches(node.contentDescription) || matches(node.viewIdResourceName))) {
                count++
                if (unique && count == 1) match = AccessibilityNodeInfo.obtain(node)
            }
            val limit = if (unique) 2 else 1
            for (index in 0 until node.childCount) {
                if (!complete || count >= limit) break
                val child = node.getChild(index) ?: continue
                try {
                    visit(child, depth + 1)
                } finally {
                    child.recycle()
                }
            }
        }

        private fun matches(text: CharSequence?): Boolean =
            text != null && normalize(text.toString()) in terms

        override fun close() {
            match?.recycle()
        }
    }

    private class Request(
        val appId: String,
        button: String,
        navigation: String,
        anchor: String,
        val end: Boolean,
        val watch: Watch?,
        val returnToDashboard: Boolean,
        val attempt: CallAttempt?,
    ) {
        val button = selectors(button)
        val navigation = selectors(navigation)
        val anchor = selectors(anchor)
        val needsChat = this.anchor.isNotEmpty() || this.navigation.isNotEmpty()
        val openDeadline = SystemClock.uptimeMillis() + if (end) BUTTON_WAIT_MS else CHAT_WAIT_MS
        var deadline = openDeadline
        var lastPollAt = 0L
        var buttonScreenReady = false
        var seenTarget = false
        var navigated = false
        var clicked = false
        var clickWindow = -1
        var missingEndSince: Long? = null
    }

    companion object {
        private class DeferredCall(val attempt: CallAttempt?, val start: (CallAccessibilityService) -> Unit)
        private val bindHandler = Handler(Looper.getMainLooper())
        private var deferredCall: DeferredCall? = null
        private val bindTimeout = Runnable {
            deferredCall?.attempt?.result = "접근성은 켜져 있지만 Android 서비스 연결 지연"
            deferredCall = null
        }
        private const val CHAT_WAIT_MS = 60_000L
        private const val BUTTON_WAIT_MS = 18_000L
        private const val STATUS_WAIT_MS = 18_000L
        private const val POLL_MS = 300L
        private const val LOADING_POLL_MS = 800L
        private const val OBSERVE_MS = 1_500L
        private const val END_SETTLE_MS = 850L
        private val SYSTEM_WINDOWS =
            setOf("com.android.systemui", "com.android.permissioncontroller", "com.google.android.permissioncontroller")
        private val DIALING = selectors("Calling | Calling… | Calling... | Connecting | Connecting… | Connecting... | 통화 연결 중 | 통화 연결 중… | 연결 중 | 연결 중…")
        private val FINISHED = selectors(
            "Voice chat failed | How was the call? | Voice chat ended | Call ended | 음성 채팅에 실패했습니다 | 통화는 어땠나요? | 통화가 종료되었습니다 | 통화가 종료됐어요",
        )
        private var connected: CallAccessibilityService? = null
        internal var onReadyChanged: (() -> Unit)? = null

        internal val ready: Boolean
            get() = connected != null

        internal fun onNotificationEnded(key: String) {
            connected?.notificationEnded(key)
        }

        internal fun connection(context: Context): Connection {
            if (ready) return Connection.READY
            val component = ComponentName(context, CallAccessibilityService::class.java)
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            return if (enabled?.split(':')?.any { ComponentName.unflattenFromString(it) == component } == true) {
                Connection.WAITING
            } else Connection.OFF
        }

        internal fun cancel() {
            deferredCall?.attempt?.result = "접근성 서비스 연결 대기 취소"
            deferredCall = null
            bindHandler.removeCallbacks(bindTimeout)
            connected?.clearRequest()
        }

        internal fun request(
            appId: String,
            button: String,
            navigation: String,
            anchor: String,
            end: Boolean,
            grok: GrokCallControls? = null,
            returnToDashboard: Boolean = false,
            attempt: CallAttempt? = null,
            waitForConnection: Boolean = false,
        ) {
            if (button.isBlank()) {
                attempt?.result = "버튼 이름을 설정해 주세요"
                return
            }
            val start: (CallAccessibilityService) -> Unit = { service ->
                service.clearRequest()
                val watch = grok?.let { service.Watch(appId, it) }
                if (watch != null && !end) {
                    service.stopWatching()
                    GrokCallStatus.connecting(watch.key)
                }
                attempt?.result = "화면 확인 중"
                service.pending = Request(appId, button, navigation, anchor, end, watch, returnToDashboard, attempt)
                service.schedulePoll(SystemClock.uptimeMillis() + POLL_MS)
            }
            val service = connected
            if (service != null) {
                start(service)
            } else if (waitForConnection) {
                deferredCall = DeferredCall(attempt, start)
                attempt?.result = "접근성 서비스 연결 대기"
                bindHandler.removeCallbacks(bindTimeout)
                bindHandler.postDelayed(bindTimeout, 12_000L)
            } else {
                attempt?.result = "접근성 서비스 연결 필요"
            }
        }

        private fun selectors(rule: String): Set<String> =
            rule.split('|').map(::normalize).filter(String::isNotEmpty).toSet()

        private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
    }
}
