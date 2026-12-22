// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal class BotBackup(context: Context) {
    private val resolver = context.contentResolver
    private val store = ContactStore(context)

    data class Settings(
        val bots: List<Contact>, val rules: JSONObject, val autoReturn: Boolean, val showPrimary: Boolean?,
        val keepScreenOn: Boolean?,
    )

    private fun snapshot(): ByteArray =
        JSONObject().put("version", 1).put("bots", ContactStore.encodeBots(store.bots()))
            .put("rules", store.backupRules()).put("autoReturn", store.grokBotReturnEnabled)
            .put("showPrimary", store.showPrimaryGrokBot)
            .put("keepScreenOn", store.keepScreenOn)
            .toString().toByteArray(Charsets.UTF_8).also { require(it.size <= MAX_BYTES) }

    fun export(uri: Uri) {
        val data = snapshot()
        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Could not open settings file")
        output.use { it.write(data) }
    }

    fun read(uri: Uri): Settings {
        val input = resolver.openInputStream(uri) ?: throw IOException("Could not open settings file")
        return input.use { parse(JSONObject(validateJson(readLimited(it)))) }
    }

    fun forSound(): ByteArray {
        val bots = JSONArray()
        for (bot in store.bots()) {
            bots.put(JSONArray().put(bot.key).put(bot.name).put(bot.botId).put(bot.anchor).put(bot.favorite))
        }
        val compact = JSONArray().put(1).put(store.grokBotReturnEnabled).put(store.showPrimaryGrokBot)
            .put(store.keepScreenOn).put(bots).put(store.backupRules()).toString().toByteArray(Charsets.UTF_8)
        require(compact.size <= MAX_BYTES)
        val bytes = ByteArrayOutputStream()
        val gzip = object : GZIPOutputStream(bytes) {
            init { def.setLevel(Deflater.BEST_COMPRESSION) }
        }
        gzip.use { it.write(compact) }
        return bytes.toByteArray()
    }

    fun fromSound(data: ByteArray): Settings {
        val compact = GZIPInputStream(ByteArrayInputStream(data)).use { JSONArray(validateJson(readLimited(it))) }
        require(compact.getInt(0) == 1)
        val rows = compact.getJSONArray(4)
        val bots = JSONArray()
        for (index in 0 until rows.length()) {
            val row = rows.getJSONArray(index)
            bots.put(JSONObject().put("key", row.getString(0)).put("name", row.getString(1))
                .put("id", row.getString(2)).put("anchor", row.getString(3)).put("favorite", row.getBoolean(4)))
        }
        return parse(JSONObject().put("version", 1).put("bots", bots).put("rules", compact.getJSONObject(5))
            .put("autoReturn", compact.getBoolean(1)).put("showPrimary", compact.getBoolean(2))
            .put("keepScreenOn", compact.getBoolean(3)))
    }

    fun restore(settings: Settings): Int {
        val existing = store.bots()
        val merged = existing.associateByTo(linkedMapOf()) { it.key }
        for (bot in settings.bots) {
            val current = merged[bot.key]
            val key = if (current == null || current.botId == bot.botId) bot.key else UUID.randomUUID().toString()
            merged.putIfAbsent(key, bot.copy(key = key))
        }
        if (!store.restore(merged.values.toList(), settings.rules, settings.autoReturn, settings.showPrimary, settings.keepScreenOn)) {
            throw IOException("Could not save restored settings")
        }
        return merged.size - existing.size
    }

    private fun validateJson(data: ByteArray): String {
        val json = data.toString(Charsets.UTF_8)
        var depth = 0
        var quoted = false
        var escaped = false
        for (char in json) {
            when {
                escaped -> escaped = false
                quoted && char == '\\' -> escaped = true
                char == '"' -> quoted = !quoted
                quoted -> Unit
                char == '[' || char == '{' -> require(++depth <= 12)
                char == ']' || char == '}' -> require(--depth >= 0)
            }
        }
        require(depth == 0 && !quoted)
        return json
    }

    private fun parse(metadata: JSONObject): Settings {
        require(metadata.getInt("version") == 1)
        val entries = metadata.getJSONArray("bots")
        val usedKeys = Contact.Provider.entries.mapTo(mutableSetOf(ContactStore.PRIMARY_BOT)) { it.name }
        val bots = List(entries.length()) { index ->
            val item = entries.getJSONObject(index)
            val key = item.getString("key")
            val name = item.getString("name").trim()
            val id = item.getString("id")
            val anchor = item.getString("anchor")
            require(KEY.matches(key) && usedKeys.add(key))
            require(name.length in 1..45 && KEY.matches(id) && anchor.length <= 120)
            Contact(key, Contact.Provider.BOT, name, id, anchor, item.optBoolean("favorite"))
        }
        return Settings(bots, metadata.getJSONObject("rules"), metadata.getBoolean("autoReturn"),
            metadata.opt("showPrimary") as? Boolean, metadata.opt("keepScreenOn") as? Boolean)
    }

    private fun readLimited(input: InputStream): ByteArray {
        val data = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val length = input.read(buffer)
            if (length < 0) return data.toByteArray()
            require(data.size() + length <= MAX_BYTES)
            data.write(buffer, 0, length)
        }
    }

    companion object {
        private const val MAX_BYTES = 1024 * 1024
        private val KEY = Regex("[A-Za-z0-9_-]{1,128}")
    }
}
