package com.aifei.agent.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCodecTest {
    @Test
    fun `ima adpcm decodes nibbles high first`() {
        val frame = byteArrayOf(0, 0, 0, 0, 0x07)
        assertArrayEquals(shortArrayOf(0, 11), AdpcmDecoder.decode(frame))
        assertEquals(0, AdpcmDecoder.decode(ByteArray(3)).size)
    }

    @Test
    fun `ima adpcm decodes signed predictor and negative nibbles`() {
        assertArrayEquals(shortArrayOf(11, -19), AdpcmDecoder.decode(byteArrayOf(0, 0, 0, 0, 0x7f)))
        assertArrayEquals(shortArrayOf(-2, -2), AdpcmDecoder.decode(byteArrayOf(-2, -1, 0, 0, 0)))
    }

    @Test
    fun `wav header carries 16k mono 16bit pcm geometry`() {
        val wav = WavEncoder.encode(VoiceCapture(byteArrayOf(1, 2, 3, 4)))
        assertEquals("RIFF", ascii(wav, 0, 4))
        assertEquals("WAVE", ascii(wav, 8, 4))
        assertEquals("fmt ", ascii(wav, 12, 4))
        assertEquals("data", ascii(wav, 36, 4))
        assertEquals(1, le16(wav, 20))
        assertEquals(1, le16(wav, 22))
        assertEquals(16_000, le32(wav, 24))
        assertEquals(32_000, le32(wav, 28))
        assertEquals(2, le16(wav, 32))
        assertEquals(16, le16(wav, 34))
        assertEquals(4, le32(wav, 40))
        assertEquals(48, wav.size)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), wav.copyOfRange(44, 48))
    }

    @Test
    fun `assembler accepts consecutive frames and builds capture`() {
        val assembler = VoiceStreamAssembler()
        assembler.start()
        val frame = byteArrayOf(0, 0, 0, 0, 0x07)
        assertEquals(FrameAcceptance.ACCEPTED, assembler.onFrame(AudioFrame(10, frame)))
        assertEquals(FrameAcceptance.ACCEPTED, assembler.onFrame(AudioFrame(11, frame)))
        val capture = assembler.finish()
        assertEquals(16_000, capture?.sampleRate)
        assertEquals(8, capture?.pcm16le?.size)
    }

    @Test
    fun `assembler drops out of order empty and overflow frames`() {
        val assembler = VoiceStreamAssembler(maxSamples = 2)
        assembler.start()
        val frame = byteArrayOf(0, 0, 0, 0, 0x07)
        assertEquals(FrameAcceptance.ACCEPTED, assembler.onFrame(AudioFrame(1, frame)))
        assertEquals(FrameAcceptance.DROPPED_OUT_OF_ORDER, assembler.onFrame(AudioFrame(3, frame)))
        assertEquals(FrameAcceptance.DROPPED_EMPTY, assembler.onFrame(AudioFrame(2, ByteArray(0))))
        assertEquals(FrameAcceptance.DROPPED_OVERFLOW, assembler.onFrame(AudioFrame(2, frame)))
        assertNull("Overflow must discard the whole session", assembler.finish())
    }

    @Test
    fun `timeout discard resets so next session can start`() {
        val assembler = VoiceStreamAssembler()
        assembler.start()
        assertEquals(
            FrameAcceptance.ACCEPTED,
            assembler.onFrame(AudioFrame(1, byteArrayOf(0, 0, 0, 0, 0x07)))
        )
        assembler.discard()
        assertNull(assembler.finish())
        assembler.start()
        assertEquals(
            FrameAcceptance.ACCEPTED,
            assembler.onFrame(AudioFrame(100, byteArrayOf(0, 0, 0, 0, 0x07)))
        )
        assertTrue(assembler.finish()?.pcm16le?.isNotEmpty() == true)
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int) =
        String(bytes, offset, length, Charsets.US_ASCII)

    private fun le16(bytes: ByteArray, offset: Int) =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun le32(bytes: ByteArray, offset: Int) =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)
}
