package com.speechbridge.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.util.concurrent.atomic.AtomicBoolean

/**
 * AudioCaptureEngine
 * ------------------
 * Owns the raw microphone capture loop.
 *
 * Design notes:
 *  - We use 16 kHz mono 16-bit PCM. This is the standard rate for speech
 *    processing (telephony-grade, matches WebRTC/VoIP conventions) and keeps
 *    CPU cost low enough to run VAD + spectral subtraction in real time on
 *    a mid-range phone.
 *  - Frame size is 20ms (320 samples @16kHz), which is the conventional
 *    frame size for VAD algorithms (matches WebRTC's VAD frame convention).
 *  - Capture runs on its own dedicated thread (not the RN JS thread, not the
 *    UI thread) to avoid audio glitches/underruns.
 */
class AudioCaptureEngine(private val onFrame: (ShortArray) -> Unit) {

    companion object {
        const val SAMPLE_RATE = 16000
        const val FRAME_MS = 20
        const val FRAME_SIZE = SAMPLE_RATE * FRAME_MS / 1000 // 320 samples
    }

    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null
    private val isRunning = AtomicBoolean(false)

    @SuppressLint("MissingPermission") // permission checked by caller before start()
    fun start() {
        if (isRunning.get()) return

        val minBufSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        // Buffer a few frames deep to absorb scheduling jitter without adding
        // noticeable latency (bigger buffer = safer but higher delay).
        val bufferSize = maxOf(minBufSize, FRAME_SIZE * 4 * 2) // *2 for bytes/short

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, // OS-level noise/echo hints
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )

        isRunning.set(true)
        audioRecord?.startRecording()

        captureThread = Thread {
            val frame = ShortArray(FRAME_SIZE)
            while (isRunning.get()) {
                val read = audioRecord?.read(frame, 0, FRAME_SIZE) ?: -1
                if (read == FRAME_SIZE) {
                    onFrame(frame)
                }
                // if read < FRAME_SIZE we simply skip a partial frame (rare, edge of buffer)
            }
        }.apply {
            name = "AudioCaptureThread"
            priority = Thread.MAX_PRIORITY // real-time-ish priority for low latency
            start()
        }
    }

    fun stop() {
        isRunning.set(false)
        captureThread?.join(500)
        captureThread = null
        audioRecord?.stop()
        audioRecord?.release()
        audioRecord = null
    }
}
