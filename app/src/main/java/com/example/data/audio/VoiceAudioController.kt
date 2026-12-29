package com.example.data.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt

private const val TAG = "VoiceAudioController"
private const val RECORD_SAMPLE_RATE = 16_000
private const val DEFAULT_TTS_SAMPLE_RATE = 24_000
private const val MIN_SPEECH_RMS = 55.0
private const val MAX_ADAPTIVE_THRESHOLD = 6000.0
private const val SILENCE_TIMEOUT_MS = 700L
private const val MIN_RECORD_BEFORE_SILENCE_STOP_MS = 360L
private const val MAX_RECORD_DURATION_MS = 9_000L
private const val MAX_LIVE_UTTERANCE_DURATION_MS = 9_000L
private const val NO_SPEECH_IDLE_TIMEOUT_MS = 6_000L
private const val MIN_NON_SILENT_PEAK = 160
private const val MIN_UTTERANCE_BYTES = 16_000 * 2 * 300 / 1000
private const val LIVE_MIN_FLUSH_SAMPLES = 1280
private const val LIVE_FLUSH_MAX_AGE_MS = 95L
private const val LIVE_LOCAL_SILENCE_END_MS = 850L
private const val MAX_LIVE_UTTERANCE_BYTES = 16_000 * 2 * 22
private const val PRE_ROLL_MAX_BYTES = 16_000 * 2 * 600 / 1000

/**
 * Handles continuous low-latency duplex PCM streaming for the Gemini Live API,
 * resilient hands-free Auto-VAD recording as fallback, and loud `USAGE_MEDIA`
 * AudioTrack playback that strictly waits for hardware buffer drain before stopping.
 */
class VoiceAudioController(
    private val appContext: Context
) {
    private val audioManager: AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _micAmplitude = MutableStateFlow(0f)
    val micAmplitude: StateFlow<Float> = _micAmplitude.asStateFlow()

    private val _speakingAmplitude = MutableStateFlow(0f)
    val speakingAmplitude: StateFlow<Float> = _speakingAmplitude.asStateFlow()

    private val _micSignalMissing = MutableStateFlow(false)
    val micSignalMissing: StateFlow<Boolean> = _micSignalMissing.asStateFlow()

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inputMutex = Mutex()
    private val trackLock = Any()
    private val activeTrackRef = AtomicReference<AudioTrack?>(null)
    private val activeLoudnessEnhancerRef = AtomicReference<LoudnessEnhancer?>(null)

    @Volatile
    private var isRecordingActive = false
    @Volatile
    private var forceFlushRequested = false
    @Volatile
    private var recordingJob: Job? = null
    private var currentPcmBuffer: ByteArrayOutputStream? = null

    private var speechRecognizer: SpeechRecognizer? = null
    @Volatile
    private var sttUserStopped = false

    @Volatile
    private var activeTrackSampleRate: Int = DEFAULT_TTS_SAMPLE_RATE

    @Volatile
    private var totalFramesWritten: Long = 0L

    @Volatile
    private var lastAudioWriteAtMs: Long = 0L

    @Volatile
    private var ttsEngine: TextToSpeech? = null
    private var ttsReadyDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var maxPeakSampleRecorded = 0

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun isSpeechRecognitionAvailable(): Boolean = try {
        SpeechRecognizer.isRecognitionAvailable(appContext)
    } catch (_: Exception) {
        false
    }

    /**
     * Streams continuous 16kHz 16-bit mono PCM chunks in real time for Gemini Live WebSocket.
     * All AudioRecord initialization runs off the Main Thread to eliminate ANR risk.
     */
    @SuppressLint("MissingPermission")
    fun startLivePcmStreaming(
        scope: CoroutineScope,
        isMutedProvider: () -> Boolean,
        isPausedProvider: () -> Boolean = { false },
        onPcmChunk: suspend (ByteArray) -> Unit,
        onLocalUtteranceEnded: ((ByteArray) -> Unit)? = null,
        onStartFailed: (String) -> Unit
    ) {
        val previousJob = cancelActiveRecordingRef()
        _micSignalMissing.value = false
        if (!hasRecordAudioPermission()) {
            onStartFailed("የማይክሮፎን ፈቃድ አልተሰጠም (Microphone permission needed).")
            return
        }

        isRecordingActive = true
        forceFlushRequested = false
        recordingJob = scope.launch(Dispatchers.IO) {
            if (previousJob != null) {
                previousJob.cancel()
                withTimeoutOrNull(500L) { previousJob.join() }
            }
            inputMutex.withLock {
                if (!isActive || !isRecordingActive) return@withLock

                val minBuf = AudioRecord.getMinBufferSize(
                    RECORD_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(RECORD_SAMPLE_RATE / 2)

                var sourceIdx = 0
                var (recorder, activeIdx) = createBestAudioRecordFromIndex(minBuf * 2, sourceIdx)
                if (recorder == null) {
                    isRecordingActive = false
                    _micSignalMissing.value = true
                    withContext(Dispatchers.Main) {
                        onStartFailed("ይህ መሣሪያ ቀጥታ ማይክሮፎን አላገኘም፤ ከታች በጽሑፍ መጠየቅ ይችላሉ።")
                    }
                    return@withLock
                }
                sourceIdx = activeIdx

                var echoCanceler = attachAec(recorder)
                var noiseSuppressor = attachNs(recorder)
                var hasHardwareAec = echoCanceler?.enabled == true

                val readBuffer = ShortArray(1600)
                val flushBuffer = ShortArray(1600)
                var flushSamples = 0
                var lastFlushAt = System.currentTimeMillis()
                var consecutiveDeadFrames = 0
                var noDataCycles = 0

                // Client-side voice-band VAD mirror for seamless fallback if Live WebSocket doesn't respond
                val utterancePcm = ByteArrayOutputStream()
                val preRollChunks = ArrayDeque<ByteArray>()
                var preRollTotalBytes = 0
                val liveVad = AdvancedVoiceActivityDetector(
                    sampleRate = RECORD_SAMPLE_RATE,
                    minSpeechRms = MIN_SPEECH_RMS,
                    maxAdaptiveThreshold = MAX_ADAPTIVE_THRESHOLD,
                    minNonSilentPeak = MIN_NON_SILENT_PEAK
                )
                var warmupFrames = 0
                var aboveThresholdStreak = 0
                var localSpeechStarted = false
                var localSpeechFirstAt = 0L
                var localSpeechLastAt = 0L
                var localMaxPeak = 0
                var rollingPreRollPeak = 0

                try {
                    recorder.startRecording()
                    while (isActive && isRecordingActive) {
                        val activeRec = recorder ?: break
                        val readCount = activeRec.read(
                            readBuffer,
                            0,
                            (readBuffer.size - flushSamples).coerceAtLeast(160),
                            AudioRecord.READ_NON_BLOCKING
                        )
                        if (readCount < 0) {
                            noDataCycles++
                            if (noDataCycles >= 12) {
                                _micSignalMissing.value = true
                                break
                            }
                            delay(25)
                            continue
                        }

                        val now = System.currentTimeMillis()
                        if (readCount == 0) {
                            noDataCycles++
                            if (!isMutedProvider() && !isPausedProvider() && noDataCycles >= 140) {
                                _micSignalMissing.value = true
                            }
                            if (flushSamples > 0 && (now - lastFlushAt) >= LIVE_FLUSH_MAX_AGE_MS) {
                                // fall through to flush accumulated samples
                            } else {
                                delay(14)
                                continue
                            }
                        } else {
                            noDataCycles = 0
                            val spaceLeft = flushBuffer.size - flushSamples
                            val copyCount = minOf(readCount, spaceLeft)
                            if (copyCount > 0) {
                                System.arraycopy(readBuffer, 0, flushBuffer, flushSamples, copyCount)
                                flushSamples += copyCount
                            }
                            if (flushSamples < LIVE_MIN_FLUSH_SAMPLES &&
                                (now - lastFlushAt) < LIVE_FLUSH_MAX_AGE_MS &&
                                !forceFlushRequested
                            ) {
                                delay(12)
                                continue
                            }
                        }

                        val batchLen = flushSamples
                        if (batchLen <= 0) {
                            delay(12)
                            continue
                        }
                        flushSamples = 0
                        lastFlushAt = now

                        val muted = isMutedProvider()
                        val paused = isPausedProvider()
                        val suppressSpeakerEcho = !hasHardwareAec && isActivelyPlayingSpeech()

                        if (muted || paused || suppressSpeakerEcho) {
                            _micAmplitude.value = 0f
                            utterancePcm.reset()
                            preRollChunks.clear()
                            preRollTotalBytes = 0
                            localSpeechStarted = false
                            localMaxPeak = 0
                            forceFlushRequested = false
                            continue
                        }

                        var sum = 0.0
                        val pcmBytes = ByteArray(batchLen * 2)
                        for (i in 0 until batchLen) {
                            val s = flushBuffer[i].toInt()
                            sum += s
                            pcmBytes[i * 2] = (s and 0xFF).toByte()
                            pcmBytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                        }
                        val mean = sum / batchLen
                        var sumSqAc = 0.0
                        var framePeak = 0
                        for (i in 0 until batchLen) {
                            val diff = flushBuffer[i].toDouble() - mean
                            val absDiff = kotlin.math.abs(diff).toInt()
                            if (absDiff > framePeak) framePeak = absDiff
                            sumSqAc += diff * diff
                        }
                        val rms = sqrt(sumSqAc / batchLen)
                        _micAmplitude.value = (rms / 3200.0).toFloat().coerceIn(0f, 1f)

                        if (framePeak <= 2) {
                            consecutiveDeadFrames++
                            if (consecutiveDeadFrames >= 20 && sourceIdx + 1 < AUDIO_SOURCE_ORDER.size) {
                                // Hot-swap AudioSource cleanly if current virtual/device source outputs all-zeros
                                try { echoCanceler?.release() } catch (_: Exception) {}
                                try { noiseSuppressor?.release() } catch (_: Exception) {}
                                safeReleaseRecorder(activeRec)
                                val (nextRec, nextIdx) = createBestAudioRecordFromIndex(minBuf * 2, sourceIdx + 1)
                                if (nextRec != null) {
                                    recorder = nextRec
                                    sourceIdx = nextIdx
                                    echoCanceler = attachAec(nextRec)
                                    noiseSuppressor = attachNs(nextRec)
                                    hasHardwareAec = echoCanceler?.enabled == true
                                    consecutiveDeadFrames = 0
                                    nextRec.startRecording()
                                    continue
                                } else {
                                    recorder = null
                                    _micSignalMissing.value = true
                                    break
                                }
                            }
                            if (consecutiveDeadFrames >= 28) {
                                _micSignalMissing.value = true
                            }
                        } else {
                            consecutiveDeadFrames = 0
                            if (framePeak >= 10 && _micSignalMissing.value) {
                                _micSignalMissing.value = false
                            }
                        }

                        // Maintain voice-band (280–3400 Hz) + ZCR VAD to ignore hum & high-frequency hiss
                        val vadResult = liveVad.analyzeFrame(
                            samples = flushBuffer,
                            sampleCount = batchLen,
                            currentlyInSpeech = localSpeechStarted
                        )
                        val excessVoiceEnergy = (vadResult.voiceBandRms - vadResult.noiseFloorRms * 0.92).coerceAtLeast(0.0)
                        _micAmplitude.value = (excessVoiceEnergy / 2400.0).toFloat().coerceIn(0f, 1f)
                        warmupFrames++

                        if (!localSpeechStarted) {
                            preRollChunks.addLast(pcmBytes)
                            preRollTotalBytes += pcmBytes.size
                            if (framePeak > rollingPreRollPeak) rollingPreRollPeak = framePeak
                            while (preRollTotalBytes > PRE_ROLL_MAX_BYTES && preRollChunks.isNotEmpty()) {
                                preRollTotalBytes -= preRollChunks.removeFirst().size
                            }
                            if (forceFlushRequested) {
                                forceFlushRequested = false
                                utterancePcm.reset()
                                for (chunk in preRollChunks) {
                                    utterancePcm.write(chunk)
                                }
                                preRollChunks.clear()
                                preRollTotalBytes = 0
                                val captured = utterancePcm.toByteArray()
                                utterancePcm.reset()
                                rollingPreRollPeak = 0
                                aboveThresholdStreak = 0
                                liveVad.resetUtteranceState()
                                if (hasLikelyHumanSpeech(captured, allowSoftManualFlush = true) && onLocalUtteranceEnded != null) {
                                    val wav = buildWavFromPcm16Mono(captured, RECORD_SAMPLE_RATE)
                                    withContext(Dispatchers.Main) {
                                        onLocalUtteranceEnded(wav)
                                    }
                                }
                            } else if (warmupFrames >= 3 && vadResult.isSpeechStartFrame) {
                                aboveThresholdStreak++
                                if (aboveThresholdStreak >= 2 || (vadResult.voiceBandRms >= vadResult.speechThreshold * 1.65 && framePeak >= 380)) {
                                    localSpeechStarted = true
                                    aboveThresholdStreak = 0
                                    localSpeechFirstAt = now
                                    localSpeechLastAt = now
                                    localMaxPeak = maxOf(framePeak, rollingPreRollPeak)
                                    rollingPreRollPeak = 0
                                    utterancePcm.reset()
                                    for (chunk in preRollChunks) {
                                        utterancePcm.write(chunk)
                                    }
                                    preRollChunks.clear()
                                    preRollTotalBytes = 0
                                }
                            } else {
                                aboveThresholdStreak = 0
                            }
                        } else {
                            if (framePeak > localMaxPeak) localMaxPeak = framePeak
                            if (utterancePcm.size() < MAX_LIVE_UTTERANCE_BYTES) {
                                utterancePcm.write(pcmBytes)
                            }
                            val shouldFlushNow = forceFlushRequested
                            if (shouldFlushNow) forceFlushRequested = false
                            val hitMaxDuration = (now - localSpeechFirstAt) >= MAX_LIVE_UTTERANCE_DURATION_MS

                            if (!shouldFlushNow && !hitMaxDuration && vadResult.isSpeechContinuationFrame) {
                                localSpeechLastAt = now
                            } else if (
                                shouldFlushNow ||
                                hitMaxDuration ||
                                ((now - localSpeechFirstAt) >= MIN_RECORD_BEFORE_SILENCE_STOP_MS &&
                                    (now - localSpeechLastAt) >= LIVE_LOCAL_SILENCE_END_MS)
                            ) {
                                val captured = utterancePcm.toByteArray()
                                utterancePcm.reset()
                                localSpeechStarted = false
                                localMaxPeak = 0
                                liveVad.resetUtteranceState()
                                if (hasLikelyHumanSpeech(captured, allowSoftManualFlush = shouldFlushNow) && onLocalUtteranceEnded != null) {
                                    val wav = buildWavFromPcm16Mono(captured, RECORD_SAMPLE_RATE)
                                    withContext(Dispatchers.Main) {
                                        onLocalUtteranceEnded(wav)
                                    }
                                }
                            }
                        }

                        onPcmChunk(pcmBytes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Live PCM recording ended", e)
                } finally {
                    isRecordingActive = false
                    forceFlushRequested = false
                    _micAmplitude.value = 0f
                    try { echoCanceler?.release() } catch (_: Exception) {}
                    try { noiseSuppressor?.release() } catch (_: Exception) {}
                    safeReleaseRecorder(recorder)
                }
            }
        }
    }

    /**
     * Hands-free Auto-VAD recording used seamlessly when Live WebSocket falls back to turn pipeline.
     */
    @SuppressLint("MissingPermission")
    fun startRecording(
        scope: CoroutineScope,
        continuousIdle: Boolean = false,
        onAutoFinished: (ByteArray?) -> Unit,
        onStartFailed: (String) -> Unit
    ) {
        val previousJob = cancelActiveRecordingRef()
        if (!hasRecordAudioPermission()) {
            onStartFailed("የማይክሮፎን ፈቃድ አልተሰጠም (Microphone permission needed).")
            return
        }

        val pcmOut = ByteArrayOutputStream()
        currentPcmBuffer = pcmOut
        maxPeakSampleRecorded = 0
        forceFlushRequested = false
        isRecordingActive = true

        recordingJob = scope.launch(Dispatchers.IO) {
            if (previousJob != null) {
                previousJob.cancel()
                withTimeoutOrNull(500L) { previousJob.join() }
            }
            inputMutex.withLock {
                if (!isActive || !isRecordingActive) return@withLock

                val minBuf = AudioRecord.getMinBufferSize(
                    RECORD_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(RECORD_SAMPLE_RATE / 2)

                var sourceIdx = 0
                var (recorder, activeIdx) = createBestAudioRecordFromIndex(minBuf * 2, sourceIdx)
                if (recorder == null) {
                    isRecordingActive = false
                    currentPcmBuffer = null
                    _micSignalMissing.value = true
                    withContext(Dispatchers.Main) {
                        onStartFailed("ይህ መሣሪያ ቀጥታ ማይክሮፎን አላገኘም፤ ከታች በጽሑፍ ወይም በአማርኛ ኪቦርድ መጠየቅ ይችላሉ።")
                    }
                    return@withLock
                }
                sourceIdx = activeIdx

                val readBuffer = ShortArray(1024)
                val preRollChunks = ArrayDeque<ByteArray>()
                var preRollBytes = 0
                var speechStarted = false
                var firstSpeechAt = 0L
                var lastVoiceAt = System.currentTimeMillis()
                val startedAt = lastVoiceAt
                var finishedNaturally = false
                val vad = AdvancedVoiceActivityDetector(
                    sampleRate = RECORD_SAMPLE_RATE,
                    minSpeechRms = MIN_SPEECH_RMS,
                    maxAdaptiveThreshold = MAX_ADAPTIVE_THRESHOLD,
                    minNonSilentPeak = MIN_NON_SILENT_PEAK
                )
                var warmupFrames = 0
                var aboveThresholdStreak = 0
                var wasManualFlush = false
                var zeroFrames = 0
                var consecutiveDeadFrames = 0

                try {
                    recorder.startRecording()
                    while (isActive && isRecordingActive) {
                        val activeRec = recorder ?: break
                        val readCount = activeRec.read(
                            readBuffer,
                            0,
                            readBuffer.size,
                            AudioRecord.READ_NON_BLOCKING
                        )
                        val now = System.currentTimeMillis()
                        val elapsedSinceStart = now - startedAt
                        if (readCount <= 0) {
                            zeroFrames++
                            if (zeroFrames >= 140) {
                                _micSignalMissing.value = true
                            }
                            if (forceFlushRequested) {
                                forceFlushRequested = false
                                if (!speechStarted && preRollChunks.isNotEmpty()) {
                                    synchronized(pcmOut) {
                                        for (chunk in preRollChunks) pcmOut.write(chunk)
                                    }
                                    speechStarted = maxPeakSampleRecorded >= MIN_NON_SILENT_PEAK
                                }
                                finishedNaturally = true
                                break
                            }
                            if (!continuousIdle && !speechStarted && elapsedSinceStart >= NO_SPEECH_IDLE_TIMEOUT_MS) {
                                finishedNaturally = true
                                break
                            }
                            delay(20)
                            continue
                        }
                        zeroFrames = 0

                        var sum = 0.0
                        val byteChunk = ByteArray(readCount * 2)
                        for (i in 0 until readCount) {
                            val s = readBuffer[i].toInt()
                            sum += s
                            byteChunk[i * 2] = (s and 0xFF).toByte()
                            byteChunk[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                        }
                        val mean = sum / readCount
                        var sumSqAc = 0.0
                        var framePeak = 0
                        for (i in 0 until readCount) {
                            val acAbs = kotlin.math.abs(readBuffer[i].toDouble() - mean).toInt()
                            if (acAbs > framePeak) framePeak = acAbs
                            if (acAbs > maxPeakSampleRecorded) {
                                maxPeakSampleRecorded = acAbs
                            }
                            val diff = readBuffer[i].toDouble() - mean
                            sumSqAc += diff * diff
                        }

                        if (framePeak <= 2 && !speechStarted) {
                            consecutiveDeadFrames++
                            if (consecutiveDeadFrames >= 45 && sourceIdx + 1 < AUDIO_SOURCE_ORDER.size) {
                                safeReleaseRecorder(activeRec)
                                val (nextRec, nextIdx) = createBestAudioRecordFromIndex(minBuf * 2, sourceIdx + 1)
                                if (nextRec != null) {
                                    recorder = nextRec
                                    sourceIdx = nextIdx
                                    consecutiveDeadFrames = 0
                                    nextRec.startRecording()
                                    continue
                                }
                            }
                            if (consecutiveDeadFrames >= 70) {
                                _micSignalMissing.value = true
                            }
                        } else {
                            consecutiveDeadFrames = 0
                        }

                        val rms = sqrt(sumSqAc / readCount)
                        val normAmp = (rms / 3200.0).toFloat().coerceIn(0f, 1f)
                        _micAmplitude.value = normAmp
                        if (maxPeakSampleRecorded >= 10 && _micSignalMissing.value) {
                            _micSignalMissing.value = false
                        }

                        val vadResult = vad.analyzeFrame(
                            samples = readBuffer,
                            sampleCount = readCount,
                            currentlyInSpeech = speechStarted
                        )
                        val excessVoiceEnergy = (vadResult.voiceBandRms - vadResult.noiseFloorRms * 0.92).coerceAtLeast(0.0)
                        _micAmplitude.value = (excessVoiceEnergy / 2400.0).toFloat().coerceIn(0f, 1f)
                        warmupFrames++

                        if (!speechStarted) {
                            preRollChunks.addLast(byteChunk)
                            preRollBytes += byteChunk.size
                            while (preRollBytes > PRE_ROLL_MAX_BYTES && preRollChunks.isNotEmpty()) {
                                preRollBytes -= preRollChunks.removeFirst().size
                            }

                            if (warmupFrames >= 3 && vadResult.isSpeechStartFrame) {
                                aboveThresholdStreak++
                                if (aboveThresholdStreak >= 2 || (vadResult.voiceBandRms >= vadResult.speechThreshold * 1.65 && framePeak >= 380)) {
                                    speechStarted = true
                                    firstSpeechAt = now
                                    lastVoiceAt = now
                                    synchronized(pcmOut) {
                                        for (chunk in preRollChunks) {
                                            pcmOut.write(chunk)
                                        }
                                    }
                                    preRollChunks.clear()
                                    preRollBytes = 0
                                }
                            } else {
                                aboveThresholdStreak = 0
                            }
                        } else {
                            synchronized(pcmOut) {
                                pcmOut.write(byteChunk)
                            }
                            if (vadResult.isSpeechContinuationFrame) {
                                lastVoiceAt = now
                            }
                        }

                        if (forceFlushRequested) {
                            forceFlushRequested = false
                            wasManualFlush = true
                            if (!speechStarted && preRollChunks.isNotEmpty()) {
                                synchronized(pcmOut) {
                                    for (chunk in preRollChunks) pcmOut.write(chunk)
                                }
                                speechStarted = maxPeakSampleRecorded >= 120
                            }
                            finishedNaturally = true
                            break
                        }

                        if (speechStarted &&
                            (now - firstSpeechAt) >= MIN_RECORD_BEFORE_SILENCE_STOP_MS &&
                            (now - lastVoiceAt) >= SILENCE_TIMEOUT_MS
                        ) {
                            finishedNaturally = true
                            break
                        }
                        if (!continuousIdle && !speechStarted && elapsedSinceStart >= NO_SPEECH_IDLE_TIMEOUT_MS) {
                            finishedNaturally = true
                            break
                        }
                        if (speechStarted && (now - firstSpeechAt) >= MAX_RECORD_DURATION_MS) {
                            finishedNaturally = true
                            break
                        }
                        if (readCount < 320) {
                            delay(10)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Error during microphone capture", e)
                } finally {
                    isRecordingActive = false
                    forceFlushRequested = false
                    currentPcmBuffer = null
                    _micAmplitude.value = 0f
                    safeReleaseRecorder(recorder)

                    if (finishedNaturally) {
                        val pcmBytes = synchronized(pcmOut) { pcmOut.toByteArray() }
                        val wav = if (speechStarted && hasLikelyHumanSpeech(pcmBytes, allowSoftManualFlush = wasManualFlush)) {
                            _micSignalMissing.value = false
                            buildWavFromPcm16Mono(pcmBytes, RECORD_SAMPLE_RATE)
                        } else {
                            if (!speechStarted && maxPeakSampleRecorded <= 2) {
                                _micSignalMissing.value = true
                            }
                            null
                        }
                        withContext(Dispatchers.Main) {
                            onAutoFinished(wav)
                        }
                    }
                }
            }
        }
    }

    fun flushCurrentRecordingNow() {
        forceFlushRequested = true
    }

    /**
     * Live continuous Android SpeechRecognizer streaming partial spoken text in real time.
     * Automatically writes what the user says as text and fires onFinalText on utterance completion.
     */
    fun startSpeechRecognition(
        languageTag: String?,
        onPartialText: (String) -> Unit,
        onFinalText: (String) -> Unit,
        onSilenceOrNoMatch: () -> Unit,
        onFatalError: (String) -> Unit
    ) {
        if (!hasRecordAudioPermission()) {
            onFatalError("የማይክሮፎን ፈቃድ አልተሰጠም")
            return
        }
        sttUserStopped = false
        controllerScope.launch(Dispatchers.Main) {
            try {
                if (!isSpeechRecognitionAvailable()) {
                    onFatalError("የስልኩ ቀጥታ የድምፅ-ወደ-ጽሑፍ አገልግሎት በዚህ Emulator ላይ አልተጫነም፤ ከታች ይጻፉ ወይም ቀጥታ ድምፅ ይጠቀሙ።")
                    return@launch
                }
                speechRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
                speechRecognizer = recognizer

                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _micSignalMissing.value = false
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        if (sttUserStopped) return
                        val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        _micAmplitude.value = norm
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        _micAmplitude.value = 0f
                    }

                    override fun onError(error: Int) {
                        _micAmplitude.value = 0f
                        if (sttUserStopped) return
                        when (error) {
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                            SpeechRecognizer.ERROR_CLIENT,
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> onSilenceOrNoMatch()
                            SpeechRecognizer.ERROR_AUDIO -> {
                                _micSignalMissing.value = true
                                onFatalError("የማይክሮፎን ድምፅ አልተገኘም — ከታች በጽሑፍ ወይም በአማርኛ ኪቦርድ ይጠይቁ።")
                            }
                            else -> {
                                onFatalError("የድምፅ-ወደ-ጽሑፍ አገልግሎት ለጊዜው አልተገኘም (ኮድ $error)፤ ከታች በጽሑፍ መጠየቅ ይችላሉ።")
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        _micAmplitude.value = 0f
                        if (sttUserStopped) return
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (text.isNotEmpty()) {
                            onFinalText(text)
                        } else {
                            onSilenceOrNoMatch()
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (sttUserStopped) return
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            onPartialText(partial)
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1100L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                    if (!languageTag.isNullOrBlank()) {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                    }
                }
                recognizer.startListening(intent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed starting SpeechRecognizer", e)
                if (!sttUserStopped) {
                    onFatalError("የድምፅ-ወደ-ጽሑፍ ማስጀመር አልተቻለም፤ ከታች በጽሑፍ ይጠይቁ።")
                }
            }
        }
    }

    fun stopSpeechRecognition() {
        sttUserStopped = true
        controllerScope.launch(Dispatchers.Main) {
            try {
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
            } catch (_: Exception) {
            } finally {
                speechRecognizer = null
                _micAmplitude.value = 0f
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createBestAudioRecordFromIndex(
        bufferSizeInBytes: Int,
        startIndex: Int
    ): Pair<AudioRecord?, Int> {
        for (idx in startIndex until AUDIO_SOURCE_ORDER.size) {
            val source = AUDIO_SOURCE_ORDER[idx]
            try {
                val candidate = AudioRecord(
                    source,
                    RECORD_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeInBytes
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return candidate to idx
                }
                candidate.release()
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord source $source unavailable: ${e.message}")
            }
        }
        return null to startIndex
    }

    private fun attachAec(recorder: AudioRecord): AcousticEchoCanceler? = try {
        if (AcousticEchoCanceler.isAvailable()) {
            AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true }
        } else null
    } catch (_: Exception) {
        null
    }

    private fun attachNs(recorder: AudioRecord): NoiseSuppressor? = try {
        if (NoiseSuppressor.isAvailable()) {
            NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true }
        } else null
    } catch (_: Exception) {
        null
    }

    private fun safeReleaseRecorder(recorder: AudioRecord?) {
        if (recorder == null) return
        try {
            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                recorder.stop()
            }
        } catch (_: Exception) {
        }
        try {
            recorder.release()
        } catch (_: Exception) {
        }
    }

    private fun cancelActiveRecordingRef(): Job? {
        isRecordingActive = false
        forceFlushRequested = false
        val prev = recordingJob
        recordingJob = null
        prev?.cancel()
        currentPcmBuffer = null
        _micAmplitude.value = 0f
        return prev
    }

    fun stopRecordingOnly() {
        cancelActiveRecordingRef()
        stopSpeechRecognition()
        _micSignalMissing.value = false
    }

    private companion object {
        val AUDIO_SOURCE_ORDER = listOf(
            // VOICE_RECOGNITION avoids aggressive hardware AGC/clicks and feeds cleaner speech formants
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.DEFAULT
        )
    }

    fun isActivelyPlayingSpeech(): Boolean {
        val track = activeTrackRef.get() ?: return false
        return try {
            if (track.state != AudioTrack.STATE_INITIALIZED ||
                track.playState != AudioTrack.PLAYSTATE_PLAYING
            ) {
                return false
            }
            val written = totalFramesWritten
            if (written <= 0L) return false
            val played = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            val recentlyFed = (System.currentTimeMillis() - lastAudioWriteAtMs) < 450L
            played < written || recentlyFed
        } catch (_: Exception) {
            false
        }
    }

    suspend fun writePcmAudioChunk(pcmBytes: ByteArray, mimeType: String) {
        if (pcmBytes.isEmpty()) return
        val (cleanPcm, wavSampleRate) = extractRawPcmIfWav(pcmBytes)
        if (cleanPcm.isEmpty()) return

        val sampleRate = wavSampleRate ?: parseSampleRateFromMime(mimeType) ?: DEFAULT_TTS_SAMPLE_RATE

        withContext(Dispatchers.IO) {
            val track = ensureAudioTrack(sampleRate) ?: return@withContext
            _speakingAmplitude.value = computePcm16Amplitude(cleanPcm)
            lastAudioWriteAtMs = System.currentTimeMillis()

            try {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    track.setVolume(1.0f)
                    track.play()
                }
                var offset = 0
                while (
                    offset < cleanPcm.size &&
                    currentCoroutineContext().isActive &&
                    activeTrackRef.get() === track
                ) {
                    val remaining = cleanPcm.size - offset
                    val written = track.write(cleanPcm, offset, remaining, AudioTrack.WRITE_NON_BLOCKING)
                    if (written < 0) break
                    if (written == 0) {
                        delay(10)
                        continue
                    }
                    offset += written
                    totalFramesWritten += (written / 2L)
                    lastAudioWriteAtMs = System.currentTimeMillis()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "AudioTrack write error", e)
            }
        }
    }

    /**
     * Waits until all queued PCM frames actually finish playing through hardware speakers
     * before stopping/releasing the AudioTrack (fixes silent/truncated TTS output).
     */
    suspend fun finishPcmPlayback(releaseTrack: Boolean = true) {
        withContext(Dispatchers.IO) {
            val track = activeTrackRef.get()
            if (track != null) {
                try {
                    if (track.state == AudioTrack.STATE_INITIALIZED) {
                        val targetFrames = totalFramesWritten
                        val sampleRate = activeTrackSampleRate.coerceAtLeast(8_000)
                        if (targetFrames > 0L && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            val startWaitMs = System.currentTimeMillis()
                            val initialHead = try {
                                track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                            } catch (_: Exception) {
                                0L
                            }
                            val remainingFrames = (targetFrames - initialHead).coerceAtLeast(0L)
                            val maxWaitMs = ((remainingFrames * 1000L) / sampleRate + 900L)
                                .coerceIn(350L, 120_000L)

                            while (currentCoroutineContext().isActive && activeTrackRef.get() === track) {
                                val currentHead = try {
                                    track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                                } catch (_: Exception) {
                                    targetFrames
                                }
                                if (currentHead >= targetFrames) {
                                    break
                                }
                                if ((System.currentTimeMillis() - startWaitMs) >= maxWaitMs) {
                                    break
                                }
                                delay(35)
                            }
                            delay(180)
                        }

                        if (releaseTrack && activeTrackRef.compareAndSet(track, null)) {
                            totalFramesWritten = 0L
                            releaseAudioTrackSafely(track)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
        _speakingAmplitude.value = 0f
    }

    /**
     * Used during live conversation turn completion so audio finishes draining without tearing down
     * the reusable AudioTrack between fast turns.
     */
    suspend fun drainLiveTurnPlayback() {
        finishPcmPlayback(releaseTrack = false)
    }

    /**
     * Immediately halts queued speaker audio off Main Thread (lock-free atomic swap -> IO release).
     */
    fun interruptPlaybackNow() {
        _speakingAmplitude.value = 0f
        lastAudioWriteAtMs = 0L
        totalFramesWritten = 0L
        val trackToRelease = activeTrackRef.getAndSet(null)
        if (trackToRelease != null) {
            controllerScope.launch {
                releaseAudioTrackSafely(trackToRelease)
            }
        }
    }

    fun stopPlayback() {
        interruptPlaybackNow()
        val engine = ttsEngine
        if (engine != null) {
            controllerScope.launch {
                try {
                    engine.stop()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun releaseAudioTrackSafely(track: AudioTrack) {
        synchronized(trackLock) {
            try {
                activeLoudnessEnhancerRef.getAndSet(null)?.release()
            } catch (_: Exception) {
            }
            try {
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.pause()
                    }
                    track.flush()
                }
                track.release()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Last-resort device TTS ONLY when the exact target language is actually installed on-device
     * (never falls back to jarring US-English robotic speech for Amharic/Oromo/Tigrigna).
     */
    suspend fun speakWithDeviceTtsIfLanguageSupported(text: String, languageName: String): Boolean {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return false

        val ready = ensureTtsInitialized()
        if (!ready) return false

        val engine = ttsEngine ?: return false
        val locale = pickExactSupportedLocale(engine, languageName) ?: return false
        engine.language = locale
        engine.setPitch(1.06f)
        engine.setSpeechRate(0.98f)

        val completion = CompletableDeferred<Boolean>()
        val utteranceId = UUID.randomUUID().toString()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                _speakingAmplitude.value = 0.55f
            }

            override fun onDone(id: String?) {
                _speakingAmplitude.value = 0f
                if (!completion.isCompleted) completion.complete(true)
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                _speakingAmplitude.value = 0f
                if (!completion.isCompleted) completion.complete(false)
            }

            override fun onError(id: String?, errorCode: Int) {
                _speakingAmplitude.value = 0f
                if (!completion.isCompleted) completion.complete(false)
            }
        })

        withContext(Dispatchers.Main) {
            engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        }
        return try {
            completion.await()
        } finally {
            _speakingAmplitude.value = 0f
        }
    }

    fun release() {
        stopRecordingOnly()
        stopPlayback()
        val engine = ttsEngine
        ttsEngine = null
        ttsReadyDeferred = null
        if (engine != null) {
            controllerScope.launch {
                try {
                    engine.shutdown()
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun ensureAudioTrack(sampleRate: Int): AudioTrack? {
        val existingFast = activeTrackRef.get()
        if (existingFast != null &&
            activeTrackSampleRate == sampleRate &&
            existingFast.state == AudioTrack.STATE_INITIALIZED
        ) {
            return existingFast
        }

        synchronized(trackLock) {
            val existing = activeTrackRef.get()
            if (existing != null &&
                activeTrackSampleRate == sampleRate &&
                existing.state == AudioTrack.STATE_INITIALIZED
            ) {
                return existing
            }
            activeTrackRef.set(null)
            totalFramesWritten = 0L
            if (existing != null) {
                try {
                    existing.release()
                } catch (_: Exception) {
                }
            }

            ensureMediaStreamAudible()

            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(sampleRate / 2)

            return try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            // USAGE_MEDIA guarantees loud speaker output across emulators and devices
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 3)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.setVolume(1.0f)
                try {
                    activeLoudnessEnhancerRef.getAndSet(null)?.release()
                    LoudnessEnhancer(track.audioSessionId).apply {
                        setTargetGain(450)
                        enabled = true
                    }.also { enhancer ->
                        activeLoudnessEnhancerRef.set(enhancer)
                    }
                } catch (_: Exception) {
                }
                activeTrackSampleRate = sampleRate
                activeTrackRef.set(track)
                track
            } catch (e: Exception) {
                Log.e(TAG, "Failed creating AudioTrack", e)
                null
            }
        }
    }

    private fun ensureMediaStreamAudible() {
        try {
            audioManager?.let { am ->
                if (am.mode != AudioManager.MODE_NORMAL) {
                    am.mode = AudioManager.MODE_NORMAL
                }
                val current = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                if (max > 0 && current < (max * 0.4f).toInt()) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, (max * 0.65f).toInt().coerceAtLeast(1), 0)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not adjust media volume", e)
        }
    }

    private fun extractRawPcmIfWav(bytes: ByteArray): Pair<ByteArray, Int?> {
        if (bytes.size > 44 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
        ) {
            val sampleRate = ByteBuffer.wrap(bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
                .takeIf { it in 8_000..96_000 }
            var offset = 12
            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(bytes, offset + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (chunkId == "data") {
                    val dataStart = offset + 8
                    return bytes.copyOfRange(dataStart, bytes.size) to sampleRate
                }
                if (chunkSize <= 0) break
                offset += 8 + chunkSize + (chunkSize and 1)
            }
            return bytes.copyOfRange(44, bytes.size) to sampleRate
        }
        return bytes to null
    }

    private suspend fun ensureTtsInitialized(): Boolean {
        ttsEngine?.let { return true }
        val deferred = ttsReadyDeferred ?: CompletableDeferred<Boolean>().also { def ->
            ttsReadyDeferred = def
            withContext(Dispatchers.Main) {
                ttsEngine = TextToSpeech(appContext) { status ->
                    val ok = status == TextToSpeech.SUCCESS
                    if (!def.isCompleted) def.complete(ok)
                }
            }
        }
        return deferred.await()
    }

    private fun pickExactSupportedLocale(tts: TextToSpeech, languageName: String): Locale? {
        val lower = languageName.lowercase()
        val candidate = when {
            "amhar" in lower || "አማርኛ" in lower -> Locale("am", "ET")
            "arab" in lower || "عرب" in lower -> Locale("ar")
            "french" in lower || "fran" in lower -> Locale.FRENCH
            "span" in lower -> Locale("es")
            "tigr" in lower -> Locale("ti", "ET")
            "orom" in lower -> Locale("om", "ET")
            "english" in lower -> Locale.US
            else -> return null
        }
        val support = tts.isLanguageAvailable(candidate)
        return if (support >= TextToSpeech.LANG_AVAILABLE) candidate else null
    }

    private fun parseSampleRateFromMime(mimeType: String): Int? {
        val match = Regex("""rate=(\d+)""").find(mimeType.lowercase()) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it in 8_000..96_000 }
    }

    private fun computePcm16Amplitude(pcmBytes: ByteArray): Float {
        if (pcmBytes.size < 2) return 0f
        var sumSq = 0.0
        val sampleCount = pcmBytes.size / 2
        val step = (sampleCount / 128).coerceAtLeast(1)
        var measured = 0
        var i = 0
        while (i < sampleCount) {
            val low = pcmBytes[i * 2].toInt() and 0xFF
            val high = pcmBytes[i * 2 + 1].toInt()
            val sample = (high shl 8) or low
            sumSq += sample.toDouble() * sample.toDouble()
            measured++
            i += step
        }
        val rms = if (measured > 0) sqrt(sumSq / measured) else 0.0
        return (rms / 7200.0).toFloat().coerceIn(0.18f, 1f)
    }

    private fun buildWavFromPcm16Mono(pcmData: ByteArray, sampleRate: Int): ByteArray {
        val normalizedPcm = normalizeQuietPcm(pcmData)
        val byteRate = sampleRate * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + normalizedPcm.size)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRate)
            putInt(byteRate)
            putShort(2)
            putShort(16)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(normalizedPcm.size)
        }.array()
        return header + normalizedPcm
    }

    private fun hasLikelyHumanSpeech(pcmData: ByteArray, allowSoftManualFlush: Boolean = false): Boolean {
        val minBytes = if (allowSoftManualFlush) 16_000 * 2 * 220 / 1000 else MIN_UTTERANCE_BYTES
        if (pcmData.size < minBytes) return false
        val sampleCount = pcmData.size / 2
        if (sampleCount <= 0) return false

        val samples = ShortArray(sampleCount)
        var sum = 0.0
        for (i in 0 until sampleCount) {
            val low = pcmData[i * 2].toInt() and 0xFF
            val high = pcmData[i * 2 + 1].toInt()
            val sample = ((high shl 8) or low).toShort()
            samples[i] = sample
            sum += sample.toDouble()
        }
        val mean = sum / sampleCount

        // Bandpass analysis (280 Hz - 3.4 kHz) distinguishes voice from rumble and high-freq static
        val dt = 1.0 / RECORD_SAMPLE_RATE
        val rcHigh = 1.0 / (2.0 * kotlin.math.PI * 280.0)
        val hpfAlpha = rcHigh / (rcHigh + dt)
        val rcLow = 1.0 / (2.0 * kotlin.math.PI * 3400.0)
        val lpfAlpha = dt / (rcLow + dt)
        var prevRaw = 0.0
        var prevHpf = 0.0
        var prevLpf = 0.0

        var sumSqRaw = 0.0
        var sumSqBand = 0.0
        var peak = 0
        val frameSamples = 320 // 20ms at 16kHz
        var totalFrames = 0
        var activeFrames = 0
        var frameBandSumSq = 0.0
        var frameIdx = 0
        var zeroCrossings = 0
        var prevSign = 0

        for (i in 0 until sampleCount) {
            val ac = samples[i].toDouble() - mean
            val absAc = kotlin.math.abs(ac).toInt()
            if (absAc > peak) peak = absAc
            sumSqRaw += ac * ac

            val hpf = hpfAlpha * (prevHpf + ac - prevRaw)
            prevRaw = ac
            prevHpf = hpf
            val lpf = prevLpf + lpfAlpha * (hpf - prevLpf)
            prevLpf = lpf
            val bandSq = lpf * lpf
            sumSqBand += bandSq
            frameBandSumSq += bandSq

            val sign = when {
                lpf > 2.0 -> 1
                lpf < -2.0 -> -1
                else -> prevSign
            }
            if (prevSign != 0 && sign != prevSign) zeroCrossings++
            if (sign != 0) prevSign = sign

            frameIdx++
            if (frameIdx == frameSamples) {
                totalFrames++
                if (sqrt(frameBandSumSq / frameSamples) >= if (allowSoftManualFlush) 38.0 else 48.0) {
                    activeFrames++
                }
                frameBandSumSq = 0.0
                frameIdx = 0
            }
        }

        val overallRawRms = sqrt(sumSqRaw / sampleCount)
        val overallBandRms = sqrt(sumSqBand / sampleCount)
        val zcr = if (sampleCount > 1) zeroCrossings.toDouble() / (sampleCount - 1) else 0.0
        val bandRatio = if (overallRawRms > 1.0) overallBandRms / overallRawRms else 0.0
        val activeRatio = if (totalFrames > 0) activeFrames.toDouble() / totalFrames else 0.0

        if (allowSoftManualFlush) {
            return peak >= 120 && pcmData.size >= minBytes
        }

        val minPeak = MIN_NON_SILENT_PEAK
        val minBandRms = 45.0
        val minActiveFrames = 4
        val plausibleVoiceBand = bandRatio >= 0.34 || overallRawRms >= 220.0
        val plausibleZcr = zcr in 0.008..0.48

        return peak >= minPeak &&
            overallBandRms >= minBandRms &&
            plausibleVoiceBand &&
            plausibleZcr &&
            activeFrames >= minActiveFrames &&
            activeRatio >= 0.10
    }

    private fun normalizeQuietPcm(pcmData: ByteArray): ByteArray {
        val sampleCount = pcmData.size / 2
        if (sampleCount <= 0) return pcmData
        val centered = DoubleArray(sampleCount)
        var sum = 0.0
        for (i in 0 until sampleCount) {
            val low = pcmData[i * 2].toInt() and 0xFF
            val high = pcmData[i * 2 + 1].toInt()
            val v = ((high shl 8) or low).toDouble()
            centered[i] = v
            sum += v
        }
        val mean = sum / sampleCount
        var sumSq = 0.0
        var peak = 0.0
        for (i in 0 until sampleCount) {
            val ac = centered[i] - mean
            centered[i] = ac
            sumSq += ac * ac
            val absAc = kotlin.math.abs(ac)
            if (absAc > peak) peak = absAc
        }
        val rms = sqrt(sumSq / sampleCount)
        // Only boost genuinely audible soft speech; never turn quiet static/silence into loud hiss
        if (peak < 160.0 || rms < 40.0 || rms > 4200.0) return pcmData

        val targetGain = (3_200.0 / rms).coerceIn(1.15, 6.0)
        val peakSafeGain = if (peak > 1.0) (26_000.0 / peak).coerceAtMost(targetGain) else targetGain
        val gain = peakSafeGain.coerceIn(1.0, 6.0)
        if (gain <= 1.05) return pcmData

        val out = ByteArray(sampleCount * 2)
        for (i in 0 until sampleCount) {
            val scaled = (centered[i] * gain).toInt().coerceIn(-32767, 32767)
            out[i * 2] = (scaled and 0xFF).toByte()
            out[i * 2 + 1] = ((scaled ushr 8) and 0xFF).toByte()
        }
        return out
    }
}
