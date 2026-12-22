// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

internal object SettingsAudioProtocol {
    const val MAX_PAYLOAD = 4096
    private const val CHUNK_SIZE = 64
    private const val HEADER_SIZE = 7
    private const val SHA256_SIZE = 32
    private const val ACK_TIMEOUT = 4500L
    private const val MAX_ATTEMPTS = 4
    private const val HELLO_ATTEMPTS = 7

    class Failure(message: String) : IOException(message)

    enum class Kind { HELLO, READY, DATA, ACK, FINISH, VERIFIED, DONE, REJECTED }

    data class Frame(val kind: Kind, val session: Int, val sequence: Int = 0, val data: ByteArray = byteArrayOf()) {
        fun encode(): ByteArray = ByteBuffer.allocate(HEADER_SIZE + data.size)
            .put(kind.ordinal.toByte()).putInt(session).putShort(sequence.toShort()).put(data).array()

        companion object {
            fun decode(bytes: ByteArray): Frame? {
                if (bytes.size !in HEADER_SIZE..HEADER_SIZE + CHUNK_SIZE) return null
                val buffer = ByteBuffer.wrap(bytes)
                val kind = Kind.entries.getOrNull(buffer.get().toInt()) ?: return null
                val session = buffer.int
                val sequence = buffer.short.toInt() and 0xffff
                val data = ByteArray(buffer.remaining()).also { buffer.get(it) }
                return Frame(kind, session, sequence, data)
            }
        }
    }

    interface Link {
        fun play(frame: Frame)
        fun listen(timeoutMs: Long, accept: (Frame) -> Boolean): Frame?
    }

    fun send(
        link: Link, data: ByteArray, canceled: AtomicBoolean, progress: (Int, Int) -> Unit,
    ) {
        if (data.size !in 1..MAX_PAYLOAD) throw Failure("설정이 소리 전송 한도를 넘었어요. 파일로 보내기를 사용해 주세요.")
        val session = Random.nextInt()
        val total = chunkCount(data.size)
        val deadline = sessionDeadline(total)
        val checksum = digest(data)
        val greeting = ByteBuffer.allocate(2).putShort(data.size.toShort()).array()
        exchange(link, Frame(Kind.HELLO, session, data = greeting), Kind.READY, deadline, canceled)
        progress(0, total)
        for (index in 0 until total) {
            val from = index * CHUNK_SIZE
            val part = data.copyOfRange(from, minOf(data.size, from + CHUNK_SIZE))
            exchange(link, Frame(Kind.DATA, session, index, part), Kind.ACK, deadline, canceled)
            progress(index + 1, total)
        }
        exchange(link, Frame(Kind.FINISH, session, total, checksum), Kind.VERIFIED, deadline, canceled)
        link.play(Frame(Kind.DONE, session, total))
        checkCanceled(canceled)
    }

    fun receive(link: Link, canceled: AtomicBoolean, progress: (Int, Int) -> Unit): ByteArray {
        val greeting = link.listen(60_000L) { frame ->
            frame.kind == Kind.HELLO && frame.sequence == 0 && frame.data.size == 2 &&
                ByteBuffer.wrap(frame.data).short.toInt() in 1..MAX_PAYLOAD
        }
        checkCanceled(canceled)
        if (greeting == null) throw Failure("보내는 기기의 연결 신호를 받지 못했어요.")

        val data = ByteArray(ByteBuffer.wrap(greeting.data).short.toInt())
        val total = chunkCount(data.size)
        val session = greeting.session
        val deadline = sessionDeadline(total)
        var next = 0
        link.play(Frame(Kind.READY, session))
        progress(0, total)
        while (true) {
            val remaining = remaining(deadline, canceled)
            val frame = link.listen(minOf(remaining, 18_000L)) { candidate ->
                candidate.session == session && when (candidate.kind) {
                    Kind.HELLO -> candidate.sequence == 0 && candidate.data.contentEquals(greeting.data)
                    Kind.DATA -> candidate.sequence in 0 until total && candidate.sequence in (next - 1)..next &&
                        candidate.data.size == minOf(CHUNK_SIZE, data.size - candidate.sequence * CHUNK_SIZE)
                    Kind.FINISH -> next == total && candidate.sequence == total && candidate.data.size == SHA256_SIZE
                    else -> false
                }
            }
            checkCanceled(canceled)
            if (frame == null) throw Failure("설정 수신이 중단됐어요. 두 기기를 가까이 두고 다시 시도해 주세요.")
            when (frame.kind) {
                Kind.HELLO -> link.play(Frame(Kind.READY, session))
                Kind.DATA -> {
                    val offset = frame.sequence * CHUNK_SIZE
                    if (frame.sequence == next) {
                        frame.data.copyInto(data, offset)
                        next++
                        progress(next, total)
                    }
                    if (frame.data.indices.all { frame.data[it] == data[offset + it] }) {
                        link.play(Frame(Kind.ACK, session, frame.sequence))
                    }
                }
                Kind.FINISH -> {
                    if (!MessageDigest.isEqual(digest(data), frame.data)) {
                        link.play(Frame(Kind.REJECTED, session, total))
                        throw Failure("받은 설정의 무결성 확인에 실패했어요. 다시 보내 주세요.")
                    }
                    finish(link, frame, canceled)
                    return data
                }
                else -> error("Unexpected reply")
            }
        }
    }

    private fun exchange(
        link: Link, frame: Frame, expected: Kind, deadline: Long, canceled: AtomicBoolean,
    ) {
        repeat(if (frame.kind == Kind.HELLO) HELLO_ATTEMPTS else MAX_ATTEMPTS) {
            remaining(deadline, canceled)
            link.play(frame)
            val response = link.listen(minOf(remaining(deadline, canceled), ACK_TIMEOUT)) { reply ->
                reply.session == frame.session && reply.sequence == frame.sequence && reply.data.isEmpty() &&
                    (reply.kind == expected || (frame.kind == Kind.FINISH && reply.kind == Kind.REJECTED))
            }
            if (response?.kind == Kind.REJECTED) throw Failure("받는 기기에서 전체 설정을 검증하지 못했어요.")
            if (response != null) return
        }
        checkCanceled(canceled)
        if (frame.kind == Kind.HELLO) throw Failure("받는 기기의 응답이 없어요. 소리로 받기를 먼저 켜 주세요.")
        throw Failure("받는 기기의 수신 확인이 없어요. 두 기기를 가까이 두고 다시 시도해 주세요.")
    }

    private fun finish(link: Link, finish: Frame, canceled: AtomicBoolean) {
        val deadline = now() + 16_000L
        do {
            link.play(Frame(Kind.VERIFIED, finish.session, finish.sequence))
            val left = deadline - now()
            if (left <= 0) break
            val reply = link.listen(left) {
                it.session == finish.session && it.sequence == finish.sequence &&
                    ((it.kind == Kind.FINISH && it.data.contentEquals(finish.data)) ||
                        (it.kind == Kind.DONE && it.data.isEmpty()))
            }
        } while (reply?.kind == Kind.FINISH)
        checkCanceled(canceled)
    }

    private fun chunkCount(size: Int) = (size + CHUNK_SIZE - 1) / CHUNK_SIZE
    private fun sessionDeadline(chunks: Int) = now() + 90_000L + chunks * 9_000L
    private fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    private fun now(): Long = System.nanoTime() / 1_000_000L

    private fun remaining(deadline: Long, canceled: AtomicBoolean): Long {
        checkCanceled(canceled)
        val left = deadline - now()
        if (left <= 0) throw Failure("소리 전송 시간이 다 됐어요. 다시 시도하거나 파일로 옮겨 주세요.")
        return left
    }

    private fun checkCanceled(canceled: AtomicBoolean) {
        if (canceled.get()) throw Failure("설정 전송을 취소했어요.")
    }
}
