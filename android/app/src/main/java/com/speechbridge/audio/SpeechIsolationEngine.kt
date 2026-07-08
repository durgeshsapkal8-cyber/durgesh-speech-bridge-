package com.speechbridge.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * SpeechIsolationEngine
 * ----------------------
 * Task 1.1: "detect and extract only human speech from the captured sound."
 *
 * Approach (pure on-device DSP, no cloud/model download, so it works with
 * zero network dependency and near-zero added latency):
 *
 * 1. VOICE ACTIVITY DETECTION (VAD)
 *    Each 20ms frame is scored using two classic, cheap-to-compute signals:
 *      - Short-term energy (RMS): human speech has noticeably higher energy
 *        than ambient room noise.
 *      - Zero-crossing rate (ZCR): voiced speech has a characteristic ZCR
 *        range; steady hums/hiss/white-noise tend to sit outside it.
 *    A frame is classified "speech" only if both signals cross adaptive
 *    thresholds that are continuously updated from a running noise-floor
 *    estimate (so the system adapts to a quiet room vs a noisy street).
 *
 * 2. SPECTRAL SUBTRACTION (noise suppression on top of VAD)
 *    We keep a running estimate of the noise spectrum during non-speech
 *    frames (using FFT magnitude) and subtract that noise magnitude from
 *    every frame's spectrum before reconstructing audio. This suppresses
 *    steady-state background noise (fans, traffic hum, AC) even *during*
 *    speech frames, rather than just gating audio on/off.
 *
 * 3. GATING
 *    Non-speech frames are attenuated heavily (not fully muted, to avoid
 *    jarring artifacts) rather than passed through, which is what achieves
 *    "isolating human speech" from the rest of the captured mix.
 *
 * This is intentionally a lightweight, explainable, real-time-safe pipeline
 * (~a few hundred microseconds per 20ms frame on a modern phone CPU) rather
 * than a heavier neural separation model, which would need a bundled/trained
 * model file and a native inference runtime — out of scope for a fast,
 * dependency-free real-time pipeline.
 */
class SpeechIsolationEngine {

    private val frameSize = AudioCaptureEngine.FRAME_SIZE

    // Adaptive noise floor tracking
    private var noiseEnergyEstimate = 200.0   // seeded low; adapts quickly
    private var noiseFloorAlpha = 0.05        // smoothing factor for noise floor updates

    // Rolling spectral noise profile (magnitude), updated on non-speech frames
    private var noiseSpectrum: DoubleArray? = null
    private val fftSize = nextPowerOfTwo(frameSize)

    private var speechHangoverCounter = 0
    private val speechHangoverFrames = 6 // ~120ms hold-over so words' trailing
                                          // syllables aren't clipped

    data class FrameResult(val samples: ShortArray, val isSpeech: Boolean)

    fun processFrame(input: ShortArray): FrameResult {
        val energy = rmsEnergy(input)
        val zcr = zeroCrossingRate(input)

        val isSpeechFrame = classify(energy, zcr)

        if (isSpeechFrame) {
            speechHangoverCounter = speechHangoverFrames
        } else if (speechHangoverCounter > 0) {
            speechHangoverCounter--
        }
        val gateOpen = isSpeechFrame || speechHangoverCounter > 0

        // Update noise floor / noise spectrum only when we're confident it's silence
        if (!isSpeechFrame && speechHangoverCounter == 0) {
            noiseEnergyEstimate = (1 - noiseFloorAlpha) * noiseEnergyEstimate + noiseFloorAlpha * energy
            updateNoiseSpectrum(input)
        }

        val denoised = spectralSubtract(input)

        val output = if (gateOpen) {
            denoised
        } else {
            // Attenuate rather than hard-mute to avoid audible "gating clicks"
            ShortArray(denoised.size) { (denoised[it] * 0.05).toInt().toShort() }
        }

        return FrameResult(output, gateOpen)
    }

    private fun classify(energy: Double, zcr: Double): Boolean {
        val energyThreshold = noiseEnergyEstimate * 3.0 + 50
        val zcrInVoiceRange = zcr in 0.02..0.35
        return energy > energyThreshold && zcrInVoiceRange
    }

    private fun rmsEnergy(frame: ShortArray): Double {
        var sum = 0.0
        for (s in frame) sum += (s.toDouble() * s.toDouble())
        return sqrt(sum / frame.size)
    }

    private fun zeroCrossingRate(frame: ShortArray): Double {
        var crossings = 0
        for (i in 1 until frame.size) {
            if ((frame[i - 1] >= 0) != (frame[i] >= 0)) crossings++
        }
        return crossings.toDouble() / frame.size
    }

    private fun updateNoiseSpectrum(frame: ShortArray) {
        val mag = magnitudeSpectrum(frame)
        val current = noiseSpectrum
        noiseSpectrum = if (current == null) {
            mag
        } else {
            DoubleArray(mag.size) { i -> (1 - noiseFloorAlpha) * current[i] + noiseFloorAlpha * mag[i] }
        }
    }

    /** Simplified spectral subtraction: FFT -> subtract noise magnitude -> inverse FFT. */
    private fun spectralSubtract(frame: ShortArray): ShortArray {
        val ns = noiseSpectrum ?: return frame // no noise profile learned yet
        val (re, im) = fft(frame)
        for (i in re.indices) {
            val mag = sqrt(re[i] * re[i] + im[i] * im[i])
            val phase = kotlin.math.atan2(im[i], re[i])
            val noiseMag = if (i < ns.size) ns[i] else 0.0
            // Over-subtraction factor of 1.5 gives more aggressive noise removal;
            // floor at 10% of original magnitude to avoid "musical noise" artifacts.
            val newMag = max(mag - 1.5 * noiseMag, 0.1 * mag)
            re[i] = newMag * kotlin.math.cos(phase)
            im[i] = newMag * kotlin.math.sin(phase)
        }
        val timeDomain = ifft(re, im)
        return ShortArray(frame.size) { i ->
            val v = timeDomain.getOrElse(i) { 0.0 }
            v.coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
    }

    private fun magnitudeSpectrum(frame: ShortArray): DoubleArray {
        val (re, im) = fft(frame)
        return DoubleArray(re.size) { i -> sqrt(re[i] * re[i] + im[i] * im[i]) }
    }

    // --- Minimal iterative in-place radix-2 FFT (zero-padded to next pow2) ---
    private fun fft(frame: ShortArray): Pair<DoubleArray, DoubleArray> {
        val re = DoubleArray(fftSize)
        val im = DoubleArray(fftSize)
        for (i in frame.indices) re[i] = frame[i].toDouble()
        fftInPlace(re, im, invert = false)
        return Pair(re, im)
    }

    private fun ifft(re: DoubleArray, im: DoubleArray): DoubleArray {
        val reCopy = re.copyOf()
        val imCopy = im.copyOf()
        fftInPlace(reCopy, imCopy, invert = true)
        return reCopy
    }

    private fun fftInPlace(re: DoubleArray, im: DoubleArray, invert: Boolean) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                var tmp = re[i]; re[i] = re[j]; re[j] = tmp
                tmp = im[i]; im[i] = im[j]; im[j] = tmp
            }
        }
        var len = 2
        while (len <= n) {
            val ang = 2 * Math.PI / len * (if (invert) -1 else 1)
            val wr = kotlin.math.cos(ang)
            val wi = kotlin.math.sin(ang)
            var i = 0
            while (i < n) {
                var curWr = 1.0
                var curWi = 0.0
                for (k in 0 until len / 2) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val vRe = re[i + k + len / 2] * curWr - im[i + k + len / 2] * curWi
                    val vIm = re[i + k + len / 2] * curWi + im[i + k + len / 2] * curWr
                    re[i + k] = uRe + vRe
                    im[i + k] = uIm + vIm
                    re[i + k + len / 2] = uRe - vRe
                    im[i + k + len / 2] = uIm - vIm
                    val nextWr = curWr * wr - curWi * wi
                    val nextWi = curWr * wi + curWi * wr
                    curWr = nextWr
                    curWi = nextWi
                }
                i += len
            }
            len = len shl 1
        }
        if (invert) {
            for (i in 0 until n) {
                re[i] = re[i] / n
                im[i] = im[i] / n
            }
        }
    }

    private fun nextPowerOfTwo(n: Int): Int {
        var p = 1
        while (p < n) p = p shl 1
        return p
    }
}
