// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.SystemClock
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class SettingsAudio(
    context: Context,
    private val canceled: AtomicBoolean,
    private val onListening: () -> Unit = {},
    private val onSignal: () -> Unit = {},
) : SettingsAudioProtocol.Link, AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val microphone = lazy(::createRecorder)
    private var reportedListening = false
    private var reportedSignal = false

    fun prepare() {
        microphone.value
    }

    override fun play(frame: SettingsAudioProtocol.Frame) {
        if (canceled.get()) return
        val samples = SettingsTone.encode(frame.encode())
        for (rate in RATES) {
            if (canceled.get()) return
            if (AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, PCM) <= 0) continue
            if (playAtRate(samples, rate)) return
        }
        throw IOException("Audio output unavailable")
    }

    private fun playAtRate(samples: ShortArray, rate: Int): Boolean {
        val signal: ShortArray
        val length: Int
        if (rate == RATE) {
            signal = samples
            length = signal.size
        } else {
            val resampler = PcmResampler(RATE, rate)
            signal = ShortArray(resampler.capacity(samples.size))
            length = resampler.convert(samples, samples.size, signal)
        }
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(PCM).setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(length * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        } catch (_: IllegalArgumentException) {
            return false
        } catch (_: UnsupportedOperationException) {
            return false
        }
        try {
            manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let(track::setPreferredDevice)
            if (track.write(signal, 0, length) != length || track.state != AudioTrack.STATE_INITIALIZED) return false
            if (canceled.get()) return true
            track.play()
            val deadline = SystemClock.elapsedRealtime() + length * 1000L / rate + 4000
            while (!canceled.get() && track.playbackHeadPosition < length) {
                if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Audio playback stopped")
                Thread.sleep(15)
            }
            return true
        } finally {
            track.release()
        }
    }

    override fun listen(timeoutMs: Long, accept: (SettingsAudioProtocol.Frame) -> Boolean): SettingsAudioProtocol.Frame? {
        if (canceled.get()) return null
        val record = microphone.value
        val decoder = SettingsTone.Decoder()
        val resampler = record.sampleRate.takeIf { it != RATE }?.let { PcmResampler(it, RATE) }
        val buffer = ShortArray((record.sampleRate / 50).coerceAtLeast(256))
        val signal = resampler?.let { ShortArray(it.capacity(buffer.size)) } ?: buffer
        record.startRecording()
        try {
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("Microphone unavailable")
            if (!reportedListening) {
                reportedListening = true
                onListening()
            }
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!canceled.get() && SystemClock.elapsedRealtime() < deadline) {
                val read = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) throw IOException("Microphone unavailable")
                val length = resampler?.convert(buffer, read, signal) ?: read
                val frame = decoder.feed(signal, length)?.let(SettingsAudioProtocol.Frame.Companion::decode)
                if (!reportedSignal && decoder.hasSync) {
                    reportedSignal = true
                    onSignal()
                }
                if (frame != null && accept(frame)) return frame
            }
            return null
        } finally {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
        }
    }

    override fun close() {
        if (microphone.isInitialized()) microphone.value.release()
    }

    private fun createRecorder(): AudioRecord {
        for (rate in RATES) {
            val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, PCM)
            if (minBuffer <= 0) continue
            for (source in listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
                val record = try {
                    AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, PCM, minBuffer.coerceAtLeast(2048))
                } catch (_: IllegalArgumentException) {
                    continue
                }
                if (record.state == AudioRecord.STATE_INITIALIZED) return record
                record.release()
            }
        }
        throw IOException("Microphone unavailable")
    }

    companion object {
        private const val RATE = SettingsTone.SAMPLE_RATE
        private const val PCM = AudioFormat.ENCODING_PCM_16BIT
        private val RATES = intArrayOf(RATE, 44_100, 48_000)
    }
}
