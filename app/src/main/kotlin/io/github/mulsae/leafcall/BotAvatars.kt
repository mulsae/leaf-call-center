// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

internal class BotAvatars(private val context: Context) {
    private val directory = File(context.filesDir, "bot-avatars")

    fun read(key: String): Bitmap? {
        val file = file(key) ?: return null
        return if (file.isFile) BitmapFactory.decodeFile(file.path) else null
    }

    fun exists(key: String): Boolean = file(key)?.isFile == true

    fun save(key: String, uri: Uri): Boolean {
        val file = file(key) ?: return false
        return try {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, image, _ ->
                val size = image.size
                val scale = minOf(1.0, MAX_EDGE.toDouble() / maxOf(size.width, size.height))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(
                    (size.width * scale).roundToInt().coerceAtLeast(1),
                    (size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
            try {
                directory.mkdirs()
                val atomic = AtomicFile(file)
                val output = atomic.startWrite()
                try {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                        throw IOException("Could not encode avatar")
                    }
                    atomic.finishWrite(output)
                    true
                } catch (failure: IOException) {
                    atomic.failWrite(output)
                    throw failure
                }
            } finally {
                bitmap.recycle()
            }
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun remove(key: String): Boolean {
        val file = file(key) ?: return false
        return !file.exists() || file.delete()
    }

    private fun file(key: String): File? =
        if (fileKey.matches(key)) File(directory, "$key.png") else null

    companion object {
        private val fileKey = Regex("[A-Za-z0-9_-]{1,128}")
        private const val MAX_EDGE = 256
    }
}
