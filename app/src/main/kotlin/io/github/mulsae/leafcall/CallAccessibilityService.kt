// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.util.Locale

@Suppress("DEPRECATION") // Android 10 still uses pooled accessibility nodes.
class CallAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val pollTask = Runnable(::poll)
    private var pending: Request? = null

    override fun onServiceConnected() {
        connected = this
        onReadyChanged?.invoke()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Inspection happens on a bounded timer after an explicit tap.
    }

    override fun onInterrupt() = clearRequest()

    override fun onDestroy() {
        clearRequest()
        if (connected === this) {
            connected = null
            onReadyChanged?.invoke()
        }
        super.onDestroy()
    }

    private fun clearRequest() {
        pending = null
        handler.removeCallbacks(pollTask)
    }

    private fun poll() {
        val request = pending ?: return
        if (getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != false) {
            clearRequest()
            return
        }

        val root = rootInActiveWindow
        val foreground = root?.packageName?.toString()
        val inTarget = foreground == request.appId
        try {
            if (root != null && inTarget) {
                request.seenTarget = true
                if (request.clicked) {
                    if (withUniqueButton(root, request.returnWhen, request.appId) { true }) {
                        clearRequest()
                        startActivity(Intent(this, MainActivity::class.java).addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
                        ))
                        return
                    }
                } else if (tryControl(root, request)) {
                    if (request.returnWhen.isEmpty()) {
                        clearRequest()
                        return
                    }
                    request.clicked = true
                    request.deadline = SystemClock.uptimeMillis() + WAIT_MS
                }
            } else if (request.seenTarget && foreground != null) {
                clearRequest()
                return
            }
        } finally {
            root?.recycle()
        }

        if (SystemClock.uptimeMillis() >= request.deadline) {
            if (inTarget && !request.clicked) {
                val message = if (request.end) {
                    "끊기 버튼을 찾지 못했어요. 공식 앱에서 통화를 확인하세요."
                } else {
                    "통화 버튼을 찾지 못했어요. 공식 앱에서 직접 누르세요."
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
            clearRequest()
        } else {
            handler.postDelayed(pollTask, POLL_MS)
        }
    }

    private fun tryControl(root: AccessibilityNodeInfo, request: Request): Boolean {
        val anchored = if (request.anchor.isEmpty()) {
            request.navigation.isEmpty() || request.navigated
        } else {
            Scan(request.anchor, request.appId, findButton = false).use { scan ->
                scan.visit(root)
                scan.count > 0
            }
        }
        if (anchored && clickOnlyMatch(root, request.button, request.appId)) return true
        if (!request.navigated && request.navigation.isNotEmpty()) {
            request.navigated = clickOnlyMatch(root, request.navigation, request.appId)
        }
        return false
    }

    private fun clickOnlyMatch(root: AccessibilityNodeInfo, terms: Set<String>, appId: String): Boolean {
        return withUniqueButton(root, terms, appId) { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
    }

    private fun withUniqueButton(
        root: AccessibilityNodeInfo,
        terms: Set<String>,
        appId: String,
        action: (AccessibilityNodeInfo) -> Boolean,
    ): Boolean {
        if (terms.isEmpty()) return false
        return Scan(terms, appId, findButton = true).use { scan ->
            scan.visit(root)
            scan.complete && scan.count == 1 && scan.match?.let(action) == true
        }
    }

    private class Scan(
        private val terms: Set<String>,
        private val appId: String,
        private val findButton: Boolean,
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
                if (findButton && count == 1) match = AccessibilityNodeInfo.obtain(node)
            }
            val limit = if (findButton) 2 else 1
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
        returnWhen: String,
    ) {
        val button = selectors(button)
        val navigation = selectors(navigation)
        val anchor = selectors(anchor)
        val returnWhen = selectors(returnWhen) - this.button
        var deadline = SystemClock.uptimeMillis() + WAIT_MS
        var seenTarget = false
        var navigated = false
        var clicked = false
    }

    companion object {
        private const val WAIT_MS = 9_000L
        private const val POLL_MS = 300L
        private var connected: CallAccessibilityService? = null
        internal var onReadyChanged: (() -> Unit)? = null

        internal val ready: Boolean
            get() = connected != null

        internal fun cancel() {
            connected?.clearRequest()
        }

        internal fun request(
            appId: String, button: String, navigation: String, anchor: String, end: Boolean, returnWhen: String,
        ) {
            val service = connected ?: return
            if (button.isBlank()) return
            service.clearRequest()
            service.pending = Request(appId, button, navigation, anchor, end, returnWhen)
            service.handler.postDelayed(service.pollTask, POLL_MS)
        }

        private fun selectors(rule: String): Set<String> =
            rule.split('|').map(::normalize).filter(String::isNotEmpty).toSet()

        private fun normalize(value: String): String = value.trim().lowercase(Locale.ROOT)
    }
}
