package com.speechbridge.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.max
import kotlin.math.min

/**
 * BluetoothAudioOutput
 * ---------------------
 * Task 1.2: "amplify the isolated human speech and transmit it to a
 * connected Bluetooth audio device with minimal delay."
 *
 * Design notes:
 *  - We route through Android's Bluetooth SCO (Synchronous Connection-
 *    Oriented) link, which is the standard low-latency voice-quality path
 *    Android exposes to paired Bluetooth headsets/speakers (same path phone
 *    calls use). This is the lowest-latency option available without a
 *    custom Bluetooth GATT/A2DP sink implementation.
 *  - AudioManager.startBluetoothSco() + setBluetoothScoOn(true) forces
 *    system audio routing to the connected BT device.
 *  - AudioTrack is opened in STREAM mode (not static buffer) so we can feed
 *    it processed frames continuously as they arrive from the isolation
 *    engine — this is what keeps end-to-end delay to roughly one frame
 *    (20ms) plus system audio pipeline latency.
 *  - Amplification is a simple linear gain stage with a hard clip guard to
 *    prevent distortion/overflow.
 */
class BluetoothAudioOutput(private val context: Context) {

    companion object {
        const val SAMPLE_RATE = AudioCaptureEngine.SAMPLE_RATE
        const val DEFAULT_GAIN = 4.0f // amplification factor, tunable
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var audioTrack: AudioTrack? = null
    var gain: Float = DEFAULT_GAIN

    fun connectBluetoothSco() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.startBluetoothSco()
        audioManager.isBluetoothScoOn = true
        audioManager.isSpeakerphoneOn = false
    }

    fun start() {
        val minBufSize = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        audioTrack = AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
            AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
            max(minBufSize, AudioCaptureEngine.FRAME_SIZE * 4 * 2),
            AudioTrack.MODE_STREAM,
            AudioManager.AUDIO_SESSION_ID_GENERATE
        )
        audioTrack?.play()
    }

    /** Called once per processed frame from the isolation engine. */
    fun writeFrame(samples: ShortArray) {
        val amplified = ShortArray(samples.size) { i ->
            val v = samples[i] * gain
            min(max(v, -32768f), 32767f).toInt().toShort()
        }
        audioTrack?.write(amplified, 0, amplified.size)
    }

    fun stop() {
        audioTrack?.stop()
        audioTrack?.release()
        audioTrack = null
        audioManager.isBluetoothScoOn = false
        audioManager.stopBluetoothSco()
        audioManager.mode = AudioManager.MODE_NORMAL
    }
}
