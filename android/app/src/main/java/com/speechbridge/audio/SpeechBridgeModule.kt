package com.speechbridge.audio

import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.Promise
import com.facebook.react.modules.core.DeviceEventManagerModule

/**
 * SpeechBridgeModule
 * -------------------
 * The RN <-> native bridge. JS calls startPipeline()/stopPipeline(); native
 * side wires together AudioCaptureEngine -> SpeechIsolationEngine ->
 * BluetoothAudioOutput and emits periodic status events (speaking on/off,
 * running RMS level) back to JS for the UI meter.
 */
class SpeechBridgeModule(private val reactContext: ReactApplicationContext) :
    ReactContextBaseJavaModule(reactContext) {

    override fun getName() = "SpeechBridge"

    private var captureEngine: AudioCaptureEngine? = null
    private var isolationEngine: SpeechIsolationEngine? = null
    private var btOutput: BluetoothAudioOutput? = null

    @ReactMethod
    fun startPipeline(promise: Promise) {
        try {
            isolationEngine = SpeechIsolationEngine()
            btOutput = BluetoothAudioOutput(reactContext).also {
                it.connectBluetoothSco()
                it.start()
            }

            captureEngine = AudioCaptureEngine { frame ->
                val result = isolationEngine!!.processFrame(frame)
                btOutput?.writeFrame(result.samples)
                emitStatus(result.isSpeech, result.samples)
            }
            captureEngine?.start()

            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("START_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun stopPipeline(promise: Promise) {
        try {
            captureEngine?.stop()
            btOutput?.stop()
            captureEngine = null
            isolationEngine = null
            btOutput = null
            promise.resolve(true)
        } catch (e: Exception) {
            promise.reject("STOP_FAILED", e.message, e)
        }
    }

    @ReactMethod
    fun setGain(value: Double, promise: Promise) {
        btOutput?.gain = value.toFloat()
        promise.resolve(true)
    }

    private fun emitStatus(isSpeech: Boolean, samples: ShortArray) {
        var sum = 0.0
        for (s in samples) sum += (s.toDouble() * s.toDouble())
        val rms = kotlin.math.sqrt(sum / samples.size)

        val params = Arguments.createMap().apply {
            putBoolean("isSpeech", isSpeech)
            putDouble("level", rms)
        }
        reactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit("SpeechBridgeStatus", params)
    }
}
