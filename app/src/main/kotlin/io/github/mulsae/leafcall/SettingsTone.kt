// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal object SettingsTone {
    const val SAMPLE_RATE = 16_000
    const val MAX_FRAME_SIZE = 128
    private const val BIT_SAMPLES = 64
    private const val DETECTION_SAMPLES = 32
    private const val CHECKSUM_BYTES = 16
    private val magic = "BOTDIAL\u0003".toByteArray(Charsets.US_ASCII)
    private val coefficients = DoubleArray(2) { bit -> 2 * cos(2 * PI * (4 + 6 * bit) / BIT_SAMPLES) }
    private val waves = Array(2) { bit ->
        ShortArray(BIT_SAMPLES) { index ->
            (12_000 * sin(2 * PI * (4 + 6 * bit) * index / BIT_SAMPLES)).toInt().toShort()
        }
    }

    // Two 4 ms tones at 1000 and 2500 Hz. An extra stop bit leaves space between bytes.
    fun encode(payload: ByteArray): ShortArray {
        require(payload.size in 1..MAX_FRAME_SIZE)
        val packet = ByteArray(10) { 0x55 } + magic +
            byteArrayOf((payload.size shr 8).toByte(), payload.size.toByte()) + payload + checksum(payload, payload.size)
        val leader = 36
        val leadIn = SAMPLE_RATE / 2
        val tail = SAMPLE_RATE / 20
        val audio = ShortArray(leadIn + tail + (leader + packet.size * 11) * BIT_SAMPLES)
        var offset = leadIn
        fun bit(value: Int) {
            waves[value].copyInto(audio, offset)
            offset += BIT_SAMPLES
        }
        repeat(leader) { bit(1) }
        for (byte in packet) {
            bit(0)
            for (index in 0..7) bit((byte.toInt() shr index) and 1)
            bit(1)
            bit(1)
        }
        return audio
    }

    private fun checksum(bytes: ByteArray, size: Int): ByteArray =
        MessageDigest.getInstance("SHA-256").apply { update(bytes, 0, size) }.digest().copyOf(CHECKSUM_BYTES)

    class Decoder {
        private val window = ShortArray(DETECTION_SAMPLES)
        private val packet = Packet()
        private var position = 0
        private var index = 0
        private var lastTone = 0
        private var lastOne = 0
        private var sampleBitAt = 0
        private var bitIndex = 0
        private var byte = 0
        val hasSync: Boolean
            get() = packet.sawHeader

        fun feed(samples: ShortArray, length: Int = samples.size): ByteArray? {
            for (offset in 0 until length) {
                window[position] = samples[offset]
                position = (position + 1) % DETECTION_SAMPLES
                index++
                if (index < DETECTION_SAMPLES || index % 2 != 0 || index < sampleBitAt) continue
                val tone = detect(sampleBitAt != 0 && bitIndex < 8)
                if (tone >= 0) {
                    lastTone = index
                } else if (lastTone > 0 && index - lastTone > BIT_SAMPLES * 12) {
                    packet.reset()
                    lastTone = 0
                }
                if (sampleBitAt == 0) {
                    if (tone == 1) lastOne = index
                    if (tone == 0 && lastOne > 0 && index - lastOne <= BIT_SAMPLES) {
                        // The detector uses the last 32 samples. Read late enough that its window is inside the bit.
                        sampleBitAt = index + BIT_SAMPLES + BIT_SAMPLES * 7 / 16
                        bitIndex = 0
                        byte = 0
                    }
                } else if (tone < 0) {
                    sampleBitAt = 0
                    lastOne = 0
                    packet.reset()
                } else if (bitIndex < 8) {
                    byte = byte or (tone shl bitIndex++)
                    sampleBitAt += BIT_SAMPLES
                } else {
                    sampleBitAt = 0
                    lastOne = if (tone == 1) index else 0
                    if (tone == 1) packet.accept(byte)?.let { return it } else packet.reset()
                }
            }
            return null
        }

        private fun detect(dataBit: Boolean): Int {
            var energy = 0.0
            var low = 0.0
            var lowBefore = 0.0
            var high = 0.0
            var highBefore = 0.0
            var cursor = position
            repeat(DETECTION_SAMPLES) {
                val value = window[cursor].toDouble()
                cursor = (cursor + 1) % DETECTION_SAMPLES
                energy += value * value
                val nextLow = value + coefficients[0] * low - lowBefore
                lowBefore = low
                low = nextLow
                val nextHigh = value + coefficients[1] * high - highBefore
                highBefore = high
                high = nextHigh
            }
            val lowPower = low * low + lowBefore * lowBefore - coefficients[0] * low * lowBefore
            val highPower = high * high + highBefore * highBefore - coefficients[1] * high * highBefore
            val floor = maxOf(50_000.0, energy * if (dataBit) 2.0 else 3.2)
            val ratio = if (dataBit) 1.10 else 1.35
            return when {
                lowPower > floor && lowPower > ratio * highPower -> 0
                highPower > floor && highPower > ratio * lowPower -> 1
                else -> -1
            }
        }
    }

    private class Packet {
        private var prefix = 0
        private var size = 0
        private var position = 0
        private var data: ByteArray? = null
        var sawHeader = false
            private set

        fun reset() {
            prefix = 0
            size = 0
            position = 0
            data = null
        }

        fun accept(value: Int): ByteArray? {
            val bytes = data
            if (bytes != null) {
                bytes[position++] = value.toByte()
                if (position < bytes.size) return null
                val bodySize = bytes.size - CHECKSUM_BYTES
                val expected = bytes.copyOfRange(bodySize, bytes.size)
                val actual = checksum(bytes, bodySize)
                reset()
                return if (MessageDigest.isEqual(actual, expected)) bytes.copyOf(bodySize) else null
            }
            when {
                prefix < magic.size -> {
                    prefix = if (value == magic[prefix].toInt()) prefix + 1 else if (value == magic[0].toInt()) 1 else 0
                    if (prefix == magic.size) sawHeader = true
                }
                prefix == magic.size -> {
                    size = value shl 8
                    prefix++
                }
                else -> {
                    size += value
                    if (size in 1..MAX_FRAME_SIZE) data = ByteArray(size + CHECKSUM_BYTES) else reset()
                }
            }
            return null
        }
    }
}
