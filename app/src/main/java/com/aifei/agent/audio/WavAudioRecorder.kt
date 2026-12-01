package com.aifei.agent.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records 16kHz mono 16-bit PCM WAV directly in memory for Groq Whisper upload.
 */
class WavAudioRecorder {
    private val recording = AtomicBoolean(false)
    private var recorder: AudioRecord? = null
    private var workerThread: Thread? = null
    private var pcmBuffer: ByteArrayOutputStream? = null
    private var startedAtMs: Long = 0L

    @SuppressLint("MissingPermission")
    fun start() {
        if (recording.get()) return
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val audioRecord = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            throw IllegalStateException("麦克风初始化失败")
        }

        val out = ByteArrayOutputStream(SAMPLE_RATE * 2 * 5)
        pcmBuffer = out
        recorder = audioRecord
        startedAtMs = System.currentTimeMillis()
        recording.set(true)
        audioRecord.startRecording()

        workerThread = Thread({
            val chunk = ByteArray(minBuf)
            while (recording.get()) {
                val read = audioRecord.read(chunk, 0, chunk.size)
                if (read > 0) {
                    out.write(chunk, 0, read)
                }
            }
        }, "aifei-wav-rec").apply { start() }
    }

    fun stopAndBuildWav(): Pair<ByteArray, Long> {
        recording.set(false)
        try {
            workerThread?.join(500)
        } catch (_: InterruptedException) {
        }
        workerThread = null

        val ar = recorder
        recorder = null
        if (ar != null) {
            try {
                if (ar.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    ar.stop()
                }
            } catch (_: Throwable) {
            }
            ar.release()
        }

        val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val pcm = pcmBuffer?.toByteArray() ?: ByteArray(0)
        pcmBuffer = null
        if (pcm.isEmpty()) return ByteArray(0) to durationMs
        return wrapWavHeader(pcm) to durationMs
    }

    private fun wrapWavHeader(pcm: ByteArray): ByteArray {
        val totalAudioLen = pcm.size
        val totalDataLen = totalAudioLen + 36
        val channels = 1
        val bitsPerSample = 16
        val byteRate = SAMPLE_RATE * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(totalDataLen)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM chunk size
            putShort(1) // PCM format
            putShort(channels.toShort())
            putInt(SAMPLE_RATE)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(totalAudioLen)
        }.array()

        return header + pcm
    }

    companion object {
        private const val SAMPLE_RATE = 16000
    }
}
