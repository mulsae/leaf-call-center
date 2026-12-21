// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

internal class AppLinks(private val context: Context) {
    fun installed(provider: Contact.Provider): Boolean = launchIntent(provider) != null

    fun openNative(contact: Contact, routeToBot: Boolean): Boolean {
        if (routeToBot && contact.botId.isNotEmpty()) {
            val link = Uri.Builder().scheme("grokbot").authority("app")
                .appendPath("v1").appendPath("agent").appendQueryParameter("id", contact.botId).build()
            return open(Intent(Intent.ACTION_VIEW, link).setPackage(contact.provider.appId))
        }
        return open(launchIntent(contact.provider))
    }

    fun openWeb(provider: Contact.Provider): Boolean =
        provider.web.isNotEmpty() && open(Intent(Intent.ACTION_VIEW, Uri.parse(provider.web)))

    fun store(provider: Contact.Provider): Boolean =
        open(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${provider.appId}"))
            .setPackage("com.android.vending")) ||
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=${provider.appId}")))

    private fun launchIntent(provider: Contact.Provider) =
        context.packageManager.getLaunchIntentForPackage(provider.appId)

    private fun open(intent: Intent?): Boolean {
        intent ?: return false
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
