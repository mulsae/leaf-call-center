// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.os.SystemClock

internal object GrokCallStatus {
    enum class Phase { CONNECTING, CONNECTED, UNCONFIRMED, ENDED }

    data class Call(
        val key: String,
        val phase: Phase,
        val startedAt: Long? = null,
        val stoppedAt: Long? = null,
        val requestedAt: Long = System.currentTimeMillis(),
    ) {
        fun elapsedSeconds(): Long? = startedAt?.let {
            ((stoppedAt ?: SystemClock.elapsedRealtime()) - it).coerceAtLeast(0) / 1_000
        }
    }

    var onChanged: (() -> Unit)? = null

    var call: Call? = null
        private set(value) {
            if (field == value) return
            field = value
            GrokCallNotifications.statusChanged(value)
            onChanged?.invoke()
        }

    fun connecting(key: String) {
        call = Call(key, Phase.CONNECTING)
    }

    fun connected(key: String) {
        val current = call?.takeIf { it.key == key } ?: return
        if (current.phase != Phase.ENDED) {
            call = current.copy(phase = Phase.CONNECTED, startedAt = current.startedAt ?: SystemClock.elapsedRealtime(), stoppedAt = null)
        }
    }

    fun uncertain(key: String) {
        val current = call?.takeIf { it.key == key } ?: return
        if (current.phase != Phase.ENDED) {
            call = current.copy(phase = Phase.UNCONFIRMED, stoppedAt = current.stoppedAt ?: SystemClock.elapsedRealtime())
        }
    }

    fun ended(key: String) {
        val current = call?.takeIf { it.key == key }
        call = current?.copy(phase = Phase.ENDED, stoppedAt = SystemClock.elapsedRealtime())
            ?: Call(key, Phase.ENDED, stoppedAt = SystemClock.elapsedRealtime())
    }
}

internal data class GrokCallControls(
    val key: String,
    val start: String,
    val end: String,
    val connected: String,
    val anchor: String,
)
