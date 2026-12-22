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
        return if (file.isFile) BitmapFactory.decodeFile(file.path)?.let(::square) else null
    }

    fun readThumbnail(key: String, edge: Int): Bitmap? {
        val file = file(key)?.takeIf(File::isFile) ?: return null
        return try {
            square(decode(ImageDecoder.createSource(file), edge))
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun save(key: String, uri: Uri): Boolean {
        val file = file(key) ?: return false
        return try {
            val bitmap = square(decode(ImageDecoder.createSource(context.contentResolver, uri), MAX_DECODE_EDGE))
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
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun remove(key: String): Boolean {
        val file = file(key) ?: return false
        return !file.exists() || file.delete()
    }

    private fun decode(source: ImageDecoder.Source, maxEdge: Int): Bitmap =
        ImageDecoder.decodeBitmap(source) { decoder, image, _ ->
            val size = image.size
            val scale = minOf(1.0, maxEdge.toDouble() / maxOf(size.width, size.height))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            if (scale < 1.0) {
                decoder.setTargetSize(
                    (size.width * scale).roundToInt().coerceAtLeast(1),
                    (size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }

    private fun square(bitmap: Bitmap): Bitmap {
        val edge = minOf(bitmap.width, bitmap.height)
        val cropped = Bitmap.createBitmap(bitmap, (bitmap.width - edge) / 2, (bitmap.height - edge) / 2, edge, edge)
        if (cropped !== bitmap) bitmap.recycle()
        if (edge <= MAX_EDGE) return cropped
        val scaled = Bitmap.createScaledBitmap(cropped, MAX_EDGE, MAX_EDGE, true)
        cropped.recycle()
        return scaled
    }

    private fun file(key: String): File? =
        if (fileKey.matches(key)) File(directory, "$key.png") else null

    companion object {
        private val fileKey = Regex("[A-Za-z0-9_-]{1,128}")
        private const val MAX_EDGE = 256
        private const val MAX_DECODE_EDGE = 512
    }
}
