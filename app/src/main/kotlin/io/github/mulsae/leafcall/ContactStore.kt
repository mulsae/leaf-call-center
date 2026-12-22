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

    var showPrimaryGrokBot: Boolean
        get() = prefs.getBoolean("BOT.showPrimary", true)
        set(value) { prefs.edit().putBoolean("BOT.showPrimary", value).apply() }

    var keepScreenOn: Boolean
        get() = prefs.getBoolean("screen.keepOn", false)
        set(value) { prefs.edit().putBoolean("screen.keepOn", value).apply() }

    fun contacts(): List<Contact> {
        val saved = prefs.getString("bots", "[]") ?: "[]"
        if (saved != cachedBots) {
            cachedContacts = readContacts(saved)
            cachedBots = saved
        }
        return cachedContacts
    }

    private fun readContacts(serialized: String): List<Contact> = buildList {
        add(Contact(PRIMARY_BOT, Contact.Provider.BOT, "Grok Bot"))
        try {
            val saved = JSONArray(serialized)
            for (index in 0 until saved.length()) {
                val row = saved.optJSONObject(index) ?: continue
                val key = row.optString("key")
                val name = row.optString("name")
                val id = row.optString("id")
                if (key.isNotEmpty() && name.isNotEmpty() && id.isNotEmpty()) {
                    add(Contact(key, Contact.Provider.BOT, name, id, row.optString("anchor"), row.optBoolean("favorite")))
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
        val bots = bots().toMutableList()
        val index = bots.indexOfFirst { it.key == key }
        if (index >= 0) {
            if (replacement == null) bots.removeAt(index) else bots[index] = replacement
        } else if (replacement != null) {
            bots.add(replacement)
        }
        prefs.edit().putString("bots", encodeBots(bots).toString()).apply()
    }

    fun bots(): List<Contact> = contacts().filter { it.botId.isNotEmpty() }

    fun moveBot(key: String, direction: Int) {
        val ordered = bots().toMutableList()
        val index = ordered.indexOfFirst { it.key == key }
        val selected = ordered.getOrNull(index) ?: return
        val group = ordered.indices.filter { ordered[it].favorite == selected.favorite }
        val other = group.getOrNull(group.indexOf(index) + direction) ?: return
        ordered[index] = ordered[other]
        ordered[other] = selected
        prefs.edit().putString("bots", encodeBots(ordered).toString()).apply()
    }

    fun backupRules(): JSONObject = JSONObject().apply {
        for ((key, limit) in backupRuleLimits) {
            prefs.getString(key, null)?.let { put(key, it.take(limit)) }
        }
    }

    fun restore(
        bots: List<Contact>, rules: JSONObject, autoReturn: Boolean, showPrimary: Boolean?, keepOn: Boolean?,
    ): Boolean {
        val edit = prefs.edit().putString("bots", encodeBots(bots).toString())
            .putBoolean("BOT.return", autoReturn)
        if (showPrimary != null) edit.putBoolean("BOT.showPrimary", showPrimary)
        if (keepOn != null) edit.putBoolean("screen.keepOn", keepOn)
        for ((key, limit) in backupRuleLimits) {
            edit.remove(key)
            (rules.opt(key) as? String)?.let { edit.putString(key, it.take(limit)) }
        }
        return edit.commit()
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

    companion object {
        const val PRIMARY_BOT = "primary"
        private val backupRuleLimits = buildMap {
            for (provider in Contact.Provider.entries) {
                for ((field, size) in mapOf("start" to 400, "end" to 400, "nav" to 120, "anchor" to 120)) {
                    put("${provider.name}.$field", size)
                }
            }
            put("BOT.connected", 400)
        }

        fun encodeBots(bots: List<Contact>): JSONArray = JSONArray().apply {
            for (bot in bots) {
                put(JSONObject().put("key", bot.key).put("name", bot.name)
                    .put("id", bot.botId).put("anchor", bot.anchor).put("favorite", bot.favorite))
            }
        }
    }
}
