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

internal object SettingsAudio {
    private const val RATE = SettingsTone.SAMPLE_RATE
    private const val PCM = AudioFormat.ENCODING_PCM_16BIT

    fun send(context: Context, payload: ByteArray, canceled: AtomicBoolean) {
        val samples = SettingsTone.encode(payload)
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
        try {
            val speaker = context.getSystemService(AudioManager::class.java)
                ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null) track.setPreferredDevice(speaker)
            if (track.state != AudioTrack.STATE_INITIALIZED) throw IOException("Audio output unavailable")
            track.play()
            var offset = 0
            while (!canceled.get() && offset < samples.size) {
                val written = track.write(samples, offset, minOf(1024, samples.size - offset), AudioTrack.WRITE_BLOCKING)
                if (written <= 0) throw IOException("Audio output stopped")
                offset += written
            }
            val deadline = SystemClock.elapsedRealtime() + 3000
            while (!canceled.get() && track.playbackHeadPosition < offset) {
                if (SystemClock.elapsedRealtime() >= deadline) throw IOException("Audio playback stopped")
                Thread.sleep(25)
            }
        } finally {
            track.release()
        }
    }

    fun receive(canceled: AtomicBoolean): ByteArray? {
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, PCM)
        if (minBuffer <= 0) throw IOException("Microphone unavailable")
        val record = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO,
            PCM, minBuffer.coerceAtLeast(2048))
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) throw IOException("Microphone unavailable")
            record.startRecording()
            val decoder = SettingsTone.Decoder()
            val buffer = ShortArray(512)
            val deadline = SystemClock.elapsedRealtime() + 70_000L
            while (!canceled.get() && SystemClock.elapsedRealtime() < deadline) {
                val read = record.read(buffer, 0, buffer.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) throw IOException("Microphone unavailable")
                decoder.feed(buffer, read)?.let { return it }
            }
            return null
        } finally {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) record.stop()
            } finally {
                record.release()
            }
        }
    }
}
