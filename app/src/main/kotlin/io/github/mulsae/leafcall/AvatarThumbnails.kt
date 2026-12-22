// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

internal class AvatarThumbnails(private val avatars: BotAvatars, private val edge: Int) {
    class Target(val key: String, val display: (Bitmap?) -> Unit)

    private data class Entry(val bitmap: Bitmap?)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Entry>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Entry): Int = value.bitmap?.allocationByteCount ?: 1024
    }
    private val visible = mutableMapOf<Target, Boolean>()
    private var loading = false
    private var revision = 0
    private var closed = false

    fun show(targets: Set<Target>) {
        val iterator = visible.iterator()
        while (iterator.hasNext()) {
            val (target, _) = iterator.next()
            if (target !in targets) {
                target.display(null)
                iterator.remove()
            }
        }
        for (target in targets) visible.putIfAbsent(target, false)
        loadVisible()
    }

    fun invalidate(key: String) {
        revision++
        cache.remove(key)
        visible.replaceAll { target, loaded ->
            if (target.key == key) {
                target.display(null)
                false
            } else loaded
        }
        loadVisible()
    }

    fun trim() {
        revision++
        cache.evictAll()
    }

    fun close() {
        closed = true
        show(emptySet())
        cache.evictAll()
        worker.shutdownNow()
        main.removeCallbacksAndMessages(null)
    }

    private fun loadVisible() {
        var missing: String? = null
        visible.replaceAll { target, loaded ->
            if (loaded) {
                true
            } else {
                val entry = cache.get(target.key)
                if (entry != null) {
                    target.display(entry.bitmap)
                    true
                } else {
                    if (missing == null) missing = target.key
                    false
                }
            }
        }
        val key = missing ?: return
        if (loading || closed) return
        loading = true
        val version = revision
        worker.execute {
            val photo = avatars.readThumbnail(key, edge)
            main.post {
                if (closed) return@post
                loading = false
                if (version == revision) cache.put(key, Entry(photo))
                loadVisible()
            }
        }
    }
}
