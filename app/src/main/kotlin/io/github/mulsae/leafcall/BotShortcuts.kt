// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Bundle

internal class BotShortcuts(private val context: Context, private val avatars: BotAvatars) {
    private val manager = context.getSystemService(ShortcutManager::class.java)

    fun pin(contact: Contact): Boolean {
        val service = manager ?: return false
        return try {
            service.isRequestPinShortcutSupported && service.requestPinShortcut(shortcut(contact), null)
        } catch (_: IllegalStateException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun update(contact: Contact) {
        val service = manager ?: return
        val id = shortcutId(contact)
        try {
            if (service.pinnedShortcuts.any { it.id == id }) {
                service.updateShortcuts(listOf(shortcut(contact)))
            }
        } catch (_: IllegalStateException) {
            // The system can temporarily block updates while the user is locked.
        } catch (_: IllegalArgumentException) {
            // A Home app can remove the shortcut before this update reaches it.
        }
    }

    fun disable(contact: Contact) {
        try {
            manager?.disableShortcuts(listOf(shortcutId(contact)), "삭제한 Grok Bot 연락처예요.")
        } catch (_: IllegalStateException) {
            // The activity also checks that the contact still exists when it opens.
        }
    }

    private fun shortcut(contact: Contact): ShortcutInfo {
        val target = Intent(context, PinnedBotActivity::class.java)
            .setAction(PinnedBotActivity.OPEN_BOT).putExtra(PinnedBotActivity.BOT_KEY, contact.key)
        val face = avatars.read(contact.key)
        val icon = if (face == null) Icon.createWithResource(context, R.drawable.ic_leafcall)
            else Icon.createWithBitmap(face)
        return ShortcutInfo.Builder(context, shortcutId(contact))
            .setShortLabel(contact.name.take(28)).setLongLabel(contact.name)
            .setIcon(icon).setIntent(target).build()
    }

    private fun shortcutId(contact: Contact) = "bot-${contact.key}"
}

class PinnedBotActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (intent.action == OPEN_BOT && state == null) {
            pendingKey = intent.getStringExtra(BOT_KEY)
            startActivity(Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ))
        }
        finish()
    }

    companion object {
        internal const val OPEN_BOT = "io.github.mulsae.leafcall.OPEN_PINNED_BOT"
        internal const val BOT_KEY = "bot_key"
        private var pendingKey: String? = null

        internal fun takePendingKey(): String? = pendingKey.also { pendingKey = null }
    }
}
