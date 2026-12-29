package com.example.data.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Multi-feature real-time 16 kHz Voice Activity Detector combining:
 * 1. Second-order IIR biquad bandpass filter (300 Hz - 3,400 Hz human voice band)
 * 2. Zero-Crossing Rate (ZCR) plausibility gating to reject low-frequency hum and high-frequency static
 * 3. Adaptive minimum-statistics noise floor tracking + SNR peak-relative continuation hysteresis
 */
class AdvancedVoiceActivityDetector(
    sampleRate: Int = 16_000,
    private val minSpeechRms: Double = 55.0,
    private val maxAdaptiveThreshold: Double = 6000.0,
    private val minNonSilentPeak: Int = 160
) {
    data class FrameAnalysis(
        val rawRms: Double,
        val voiceBandRms: Double,
        val noiseFloorRms: Double,
        val zeroCrossingRate: Double,
        val framePeak: Int,
        val isSpeechStartFrame: Boolean,
        val isSpeechContinuationFrame: Boolean,
        val speechThreshold: Double,
        val continuationThreshold: Double
    )

    // Cascaded 1st-order HPF (~280 Hz) + 1st-order LPF (~3400 Hz) coefficients for 16 kHz PCM
    private val hpfAlpha: Double
    private val lpfAlpha: Double
    private var prevRaw = 0.0
    private var prevHpf = 0.0
    private var prevLpf = 0.0

    private var noiseFloorRms = 12.0
    private var noiseFloorSeeded = false
    private var peakSpeechRms = 0.0

    init {
        val sr = sampleRate.coerceAtLeast(8_000).toDouble()
        val dt = 1.0 / sr
        val rcHigh = 1.0 / (2.0 * PI * 280.0)
        hpfAlpha = rcHigh / (rcHigh + dt)
        val rcLow = 1.0 / (2.0 * PI * 3400.0)
        lpfAlpha = dt / (rcLow + dt)
    }

    fun resetUtteranceState() {
        peakSpeechRms = 0.0
    }

    fun resetAll() {
        prevRaw = 0.0
        prevHpf = 0.0
        prevLpf = 0.0
        noiseFloorRms = 12.0
        noiseFloorSeeded = false
        peakSpeechRms = 0.0
    }

    fun analyzeFrame(
        samples: ShortArray,
        sampleCount: Int,
        currentlyInSpeech: Boolean
    ): FrameAnalysis {
        if (sampleCount <= 0) {
            return FrameAnalysis(
                rawRms = 0.0,
                voiceBandRms = 0.0,
                noiseFloorRms = noiseFloorRms,
                zeroCrossingRate = 0.0,
                framePeak = 0,
                isSpeechStartFrame = false,
                isSpeechContinuationFrame = false,
                speechThreshold = minSpeechRms,
                continuationThreshold = minSpeechRms
            )
        }

        var sumRaw = 0.0
        for (i in 0 until sampleCount) {
            sumRaw += samples[i].toDouble()
        }
        val meanRaw = sumRaw / sampleCount

        var sumSqRaw = 0.0
        var sumSqBand = 0.0
        var framePeak = 0
        var zeroCrossings = 0
        var prevFilteredSign = 0

        for (i in 0 until sampleCount) {
            val centered = samples[i].toDouble() - meanRaw
            val absCentered = kotlin.math.abs(centered).toInt()
            if (absCentered > framePeak) framePeak = absCentered
            sumSqRaw += centered * centered

            // Voice-band bandpass (attenuates rumble < 280 Hz and hiss > 3.4 kHz)
            val hpf = hpfAlpha * (prevHpf + centered - prevRaw)
            prevRaw = centered
            prevHpf = hpf
            val lpf = prevLpf + lpfAlpha * (hpf - prevLpf)
            prevLpf = lpf

            sumSqBand += lpf * lpf
            val sign = when {
                lpf > 1.5 -> 1
                lpf < -1.5 -> -1
                else -> prevFilteredSign
            }
            if (prevFilteredSign != 0 && sign != prevFilteredSign) {
                zeroCrossings++
            }
            if (sign != 0) prevFilteredSign = sign
        }

        val rawRms = sqrt(sumSqRaw / sampleCount)
        val bandRms = sqrt(sumSqBand / sampleCount)
        val zcr = if (sampleCount > 1) zeroCrossings.toDouble() / (sampleCount - 1) else 0.0

        // Favor the cleaner voice-band energy while keeping soft low-pitch fundamentals intact
        val effectiveEnergy = maxOf(bandRms, rawRms * 0.68)

        if (!noiseFloorSeeded) {
            // Allow hot mics (ambient/AGC floor 600–3000) to seed their TRUE baseline instead of capping at 450
            noiseFloorRms = effectiveEnergy.coerceIn(5.0, 3200.0)
            noiseFloorSeeded = true
        } else if (effectiveEnergy < noiseFloorRms) {
            noiseFloorRms = (noiseFloorRms * 0.35 + effectiveEnergy * 0.65).coerceAtLeast(5.0)
        } else if (!currentlyInSpeech) {
            // Track slowly upward while idle so sustained hum/hot-mic floors never falsely trigger speech
            val adaptRate = if (effectiveEnergy < noiseFloorRms * 1.65) 0.14 else 0.04
            noiseFloorRms = (noiseFloorRms * (1.0 - adaptRate) + effectiveEnergy * adaptRate)
                .coerceAtMost(3500.0)
        }

        val snrMultiplier = if (noiseFloorRms > 400.0) 1.62 else 1.85
        val startThreshold = maxOf(minSpeechRms, noiseFloorRms * snrMultiplier)
            .coerceAtMost(maxAdaptiveThreshold)

        if (currentlyInSpeech && effectiveEnergy > peakSpeechRms) {
            peakSpeechRms = effectiveEnergy
        }

        val continuationThreshold = maxOf(
            startThreshold * 0.75,
            noiseFloorRms + (peakSpeechRms - noiseFloorRms) * 0.25
        )

        // Speech falls roughly in 0.008..0.48 ZCR at 16 kHz; reject steady DC drift or pure Nyquist hiss
        val zcrPlausibleForSpeech = zcr in 0.008..0.48 || effectiveEnergy >= startThreshold * 2.2

        val isStart = effectiveEnergy >= startThreshold &&
            framePeak >= minNonSilentPeak &&
            zcrPlausibleForSpeech

        val isContinuation = effectiveEnergy >= continuationThreshold &&
            framePeak >= minNonSilentPeak

        return FrameAnalysis(
            rawRms = rawRms,
            voiceBandRms = bandRms,
            noiseFloorRms = noiseFloorRms,
            zeroCrossingRate = zcr,
            framePeak = framePeak,
            isSpeechStartFrame = isStart,
            isSpeechContinuationFrame = isContinuation,
            speechThreshold = startThreshold,
            continuationThreshold = continuationThreshold
        )
    }

    companion object {
        /**
         * Utility for unit tests and diagnostics: computes normalized Goertzel energy ratio inside speech band.
         */
        fun computeToneEnergyRatio(samples: ShortArray, sampleRate: Int, targetHz: Double): Double {
            if (samples.isEmpty()) return 0.0
            val omega = 2.0 * PI * targetHz / sampleRate
            val coeff = 2.0 * cos(omega)
            var q0: Double
            var q1 = 0.0
            var q2 = 0.0
            var totalSq = 0.0
            for (s in samples) {
                val x = s.toDouble()
                totalSq += x * x
                q0 = coeff * q1 - q2 + x
                q2 = q1
                q1 = q0
            }
            if (totalSq <= 1e-6) return 0.0
            val power = q1 * q1 + q2 * q2 - q1 * q2 * coeff
            val sinScale = sin(omega).let { if (kotlin.math.abs(it) < 1e-6) 1.0 else 1.0 }
            return (power * sinScale / (samples.size * totalSq)).coerceAtLeast(0.0)
        }
    }
}
