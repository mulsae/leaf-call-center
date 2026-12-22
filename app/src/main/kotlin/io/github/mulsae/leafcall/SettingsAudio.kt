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

internal class SettingsAudio(context: Context, private val canceled: AtomicBoolean) :
    SettingsAudioProtocol.Link, AutoCloseable {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val microphone = lazy(::createRecorder)
    private val speaker = lazy(::createPlayer)

    fun prepare() {
        microphone.value
        speaker.value
    }

    override fun play(frame: SettingsAudioProtocol.Frame) {
        if (canceled.get()) return
        val track = speaker.value
        val samples = SettingsTone.encode(frame.encode())
        val deadline = SystemClock.elapsedRealtime() + samples.size * 1000L / RATE + 4000
        val initialHead = track.playbackHeadPosition
        track.play()
        try {
            var offset = 0
            while (!canceled.get() && offset < samples.size) {
                val written = track.write(samples, offset, minOf(1024, samples.size - offset), AudioTrack.WRITE_NON_BLOCKING)
                if (written < 0) throw IOException("Audio output stopped")
                if (written == 0) waitForOutput(deadline)
                offset += written
            }
            while (!canceled.get() && ((track.playbackHeadPosition - initialHead).toLong() and 0xffff_ffffL) < offset) {
                waitForOutput(deadline)
            }
        } finally {
            track.pause()
            track.flush()
        }
    }

    override fun listen(timeoutMs: Long, accept: (SettingsAudioProtocol.Frame) -> Boolean): SettingsAudioProtocol.Frame? {
        if (canceled.get()) return null
        val record = microphone.value
        record.startRecording()
        try {
            val decoder = SettingsTone.Decoder()
            val buffer = ShortArray(256)
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!canceled.get() && SystemClock.elapsedRealtime() < deadline) {
                val read = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) throw IOException("Microphone unavailable")
                val frame = decoder.feed(buffer, read)?.let(SettingsAudioProtocol.Frame.Companion::decode)
                if (frame != null && accept(frame)) return frame
            }
            return null
        } finally {
            if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
        }
    }

    override fun close() {
        try {
            if (microphone.isInitialized()) microphone.value.release()
        } finally {
            if (speaker.isInitialized()) speaker.value.release()
        }
    }

    private fun waitForOutput(deadline: Long) {
        if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Audio playback stopped")
        Thread.sleep(12)
    }

    private fun createPlayer(): AudioTrack {
        val minBuffer = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, PCM)
        if (minBuffer <= 0) throw IOException("Audio output unavailable")
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(PCM).setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(minBuffer.coerceAtLeast(4096))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            throw IOException("Audio output unavailable")
        }
        manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let(track::setPreferredDevice)
        return track
    }

    private fun createRecorder(): AudioRecord {
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, PCM)
        if (minBuffer <= 0) throw IOException("Microphone unavailable")
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            PCM, minBuffer.coerceAtLeast(2048))
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IOException("Microphone unavailable")
        }
        manager?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }?.let(record::setPreferredDevice)
        return record
    }

    companion object {
        private const val RATE = SettingsTone.SAMPLE_RATE
        private const val PCM = AudioFormat.ENCODING_PCM_16BIT
    }
}
