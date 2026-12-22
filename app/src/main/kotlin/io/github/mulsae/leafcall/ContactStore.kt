// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class ContactStore(context: Context) {
    private val prefs = context.getSharedPreferences("contacts", Context.MODE_PRIVATE)
    private var cachedBots: String? = null
    private var cachedContacts: List<Contact> = emptyList()

    var grokBotReturnEnabled: Boolean
        get() = prefs.getBoolean("BOT.return", false)
        set(value) { prefs.edit().putBoolean("BOT.return", value).apply() }

    fun contacts(): List<Contact> {
        val saved = prefs.getString("bots", "[]") ?: "[]"
        if (saved != cachedBots) {
            cachedContacts = readContacts(saved)
            cachedBots = saved
        }
        return cachedContacts
    }

    private fun readContacts(serialized: String): List<Contact> = buildList {
        add(Contact("primary", Contact.Provider.BOT, "Grok Bot"))
        try {
            val saved = JSONArray(serialized)
            for (index in 0 until saved.length()) {
                val row = saved.optJSONObject(index) ?: continue
                val key = row.optString("key")
                val name = row.optString("name")
                val id = row.optString("id")
                if (key.isNotEmpty() && name.isNotEmpty() && id.isNotEmpty()) {
                    add(Contact(key, Contact.Provider.BOT, name, id, row.optString("anchor")))
                }
            }
        } catch (_: JSONException) {
            // Built-in entries remain available if the local data cannot be read.
        }
        for (provider in Contact.Provider.entries) {
            if (provider != Contact.Provider.BOT) {
                add(Contact(provider.name, provider, provider.title))
            }
        }
    }

    fun saveBot(replacement: Contact?, key: String) {
        val bots = contacts().filter { it.botId.isNotEmpty() }.toMutableList()
        val index = bots.indexOfFirst { it.key == key }
        if (index >= 0) {
            if (replacement == null) bots.removeAt(index) else bots[index] = replacement
        } else if (replacement != null) {
            bots.add(replacement)
        }
        val saved = JSONArray()
        for (bot in bots) {
            saved.put(JSONObject().put("key", bot.key).put("name", bot.name)
                .put("id", bot.botId).put("anchor", bot.anchor))
        }
        prefs.edit().putString("bots", saved.toString()).apply()
    }

    fun recent(): Contact? {
        val key = prefs.getString("recent", "")
        return contacts().firstOrNull { it.key == key }
    }

    fun setRecent(contact: Contact) {
        prefs.edit().putString("recent", contact.key).apply()
    }

    fun rule(provider: Contact.Provider, field: String, fallback: String): String =
        prefs.getString(ruleKey(provider, field), fallback) ?: fallback

    fun saveRules(
        provider: Contact.Provider, start: String, end: String, navigation: String, anchor: String, connected: String?,
    ) {
        val edit = prefs.edit()
            .putString(ruleKey(provider, "start"), start)
            .putString(ruleKey(provider, "end"), end)
            .putString(ruleKey(provider, "nav"), navigation)
            .putString(ruleKey(provider, "anchor"), anchor)
        if (connected != null) edit.putString(ruleKey(provider, "connected"), connected)
        edit.apply()
    }

    private fun ruleKey(provider: Contact.Provider, field: String) = "${provider.name}.$field"
}
