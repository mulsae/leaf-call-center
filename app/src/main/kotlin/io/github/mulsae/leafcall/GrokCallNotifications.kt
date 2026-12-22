// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.app.Notification
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class GrokCallNotifications : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private var call: GrokCallStatus.Call? = null
    private var notificationKey: String? = null

    override fun onListenerConnected() {
        listener = this
        watch(GrokCallStatus.call)
    }

    override fun onListenerDisconnected() {
        if (listener === this) listener = null
        watch(null)
    }

    override fun onDestroy() {
        onListenerDisconnected()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val current = call ?: return
        if (listener !== this) return
        if (isCallNotification(sbn, current)) {
            notificationKey = findCallNotification(current)?.key
        } else if (sbn.key == notificationKey) {
            notificationKey = null
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        val current = call ?: return
        if (listener !== this || sbn.key != notificationKey) return
        notificationKey = null
        if (reason != REASON_APP_CANCEL && reason != REASON_APP_CANCEL_ALL) return
        handler.postDelayed({
            if (listener !== this || call != current || GrokCallStatus.call != current) return@postDelayed
            val active = getActiveNotifications() ?: return@postDelayed
            notificationKey = active.singleOrNull { isCallNotification(it, current) }?.key
            if (active.none { isCallNotification(it, current) }) {
                GrokCallStatus.ended(current.key)
                CallAccessibilityService.onNotificationEnded(current.key)
            }
        }, 1200L)
    }

    private fun watch(current: GrokCallStatus.Call?) {
        handler.removeCallbacksAndMessages(null)
        call = current?.takeIf { it.phase == GrokCallStatus.Phase.CONNECTED }
        notificationKey = call?.let(::findCallNotification)?.key
    }

    private fun findCallNotification(call: GrokCallStatus.Call): StatusBarNotification? =
        getActiveNotifications()?.singleOrNull { isCallNotification(it, call) }

    private fun isCallNotification(sbn: StatusBarNotification, call: GrokCallStatus.Call): Boolean =
        sbn.packageName == Contact.Provider.BOT.appId && sbn.user == Process.myUserHandle() &&
            sbn.isOngoing && sbn.notification.category == Notification.CATEGORY_CALL &&
            sbn.postTime >= call.requestedAt

    companion object {
        private var listener: GrokCallNotifications? = null

        internal val ready: Boolean
            get() = listener != null

        internal fun statusChanged(call: GrokCallStatus.Call?) {
            listener?.watch(call)
        }
    }
}
