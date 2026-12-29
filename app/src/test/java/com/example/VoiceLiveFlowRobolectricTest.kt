package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.QelemAiRepository
import com.example.data.audio.AdvancedVoiceActivityDetector
import com.example.data.audio.VoiceAudioController
import com.example.data.local.QelemDatabase
import com.example.data.local.VideoQuotaManager
import com.example.data.repository.QelemHistoryRepository
import com.example.domain.AiChatStreamState
import com.example.domain.AssistantMode
import com.example.domain.CameraMotion
import com.example.domain.ImageEngine
import com.example.domain.PhotoQuality
import com.example.domain.StudioImageState
import com.example.domain.StudioPromptRequest
import com.example.domain.StudioPromptResult
import com.example.domain.StudioVideoState
import com.example.domain.VoiceLanguagePreference
import com.example.domain.VoiceLiveStatus
import com.example.domain.VoiceTurnResult
import com.example.domain.VoiceTurnStreamEvent
import com.example.ui.QelemApp
import com.example.ui.theme.QelemTheme
import com.example.ui.viewmodel.QelemViewModel
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.PI
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceLiveFlowRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: QelemDatabase
    private lateinit var viewModel: QelemViewModel

    private class FakeAiRepository : QelemAiRepository {
        var streamTtsCalls: Int = 0
        val spokenTexts: MutableList<String> = mutableListOf()
        var returnTtsAudio: Boolean = false
        var simulateVoiceErrorOnce: Boolean = false
        var simulateUnheardSilence: Boolean = false
        @Volatile
        var turnStreamCompleted: Boolean = false
        @Volatile
        var ttsStartedWhileTokensStillStreaming: Boolean = false

        override fun streamChatReply(
            userMessage: String,
            history: List<Pair<String, String>>,
            attachedImageUri: String?,
            mode: AssistantMode
        ): Flow<AiChatStreamState> = flow {
            emit(AiChatStreamState(partialText = "ሰላም! ", isComplete = false))
            emit(AiChatStreamState(partialText = "ሰላም! በምን ልርዳህ?", isComplete = true))
        }

        override suspend fun craftMediaPrompt(request: StudioPromptRequest): StudioPromptResult =
            StudioPromptResult("A golden hour lion", "Lion", "Ready")

        override fun generateStudioImage(
            prompt: String,
            aspectRatio: String,
            engine: ImageEngine,
            quality: PhotoQuality
        ): Flow<StudioImageState> = flow { emit(StudioImageState.Idle) }

        override fun generateStudioVideo(
            prompt: String,
            aspectRatio: String,
            durationSeconds: Int,
            cameraMotion: CameraMotion,
            hfToken: String?,
            pollinationsKey: String?
        ): Flow<StudioVideoState> = flow { emit(StudioVideoState.Idle) }

        @OptIn(PublicPreviewAPI::class)
        override suspend fun openLiveVoiceSession(
            preferredLanguage: VoiceLanguagePreference,
            resumptionHandle: String?
        ): LiveSession {
            delay(40)
            throw IllegalStateException("Simulated WebSocket unavailable in unit test")
        }

        override suspend fun processVoiceTurn(
            wavBytes: ByteArray?,
            spokenTextFallback: String?,
            history: List<Pair<String, String>>,
            mode: AssistantMode,
            preferredLanguage: VoiceLanguagePreference
        ): VoiceTurnResult {
            if (simulateVoiceErrorOnce) {
                simulateVoiceErrorOnce = false
                throw IllegalStateException("Temporary network blip 503")
            }
            return VoiceTurnResult(
                detectedLanguage = "አማርኛ",
                userTranscript = spokenTextFallback ?: "ሰላም",
                assistantReply = "ሰላም! እኔ ቀለም ነኝ፤ ከኢትዮጵያ የተፈጠርኩ እና በጉግል ጄሚኒ ቴክኖሎጂ የተሠራሁ ረዳት ነኝ። ፈጣሪዬም አሙባረክ ይባላል።"
            )
        }

        override fun streamVoiceTurn(
            wavBytes: ByteArray?,
            spokenTextFallback: String?,
            history: List<Pair<String, String>>,
            mode: AssistantMode,
            preferredLanguage: VoiceLanguagePreference
        ): Flow<VoiceTurnStreamEvent> = flow {
            turnStreamCompleted = false
            if (simulateVoiceErrorOnce) {
                simulateVoiceErrorOnce = false
                throw IllegalStateException("Temporary network blip 503")
            }
            if (simulateUnheardSilence) {
                val unheardUser = "(ድምፁ በግልጽ አልተሰማም)"
                val unheardReply = "ድምጽዎን በግልጽ መስማት አልቻልኩም፤ እባክዎ ቀረብ ብለው እንደገና ይናገሩ ወይም በጽሑፍ ይላኩልኝ።"
                emit(VoiceTurnStreamEvent.Header("አማርኛ", unheardUser))
                emit(VoiceTurnStreamEvent.ReplyToken(unheardReply, unheardReply, "አማርኛ", unheardUser))
                emit(VoiceTurnStreamEvent.CompletedSentence(unheardReply, "አማርኛ"))
                turnStreamCompleted = true
                emit(
                    VoiceTurnStreamEvent.CompletedTurn(
                        VoiceTurnResult(
                            detectedLanguage = "አማርኛ",
                            userTranscript = unheardUser,
                            assistantReply = unheardReply
                        )
                    )
                )
                return@flow
            }
            val transcript = spokenTextFallback ?: "ሰላም"
            val sentence1 = "ሰላም! እኔ ቀለም ነኝ፤ ከኢትዮጵያ የተፈጠርኩ እና በጉግል ጄሚኒ ቴክኖሎጂ የተሠራሁ ረዳት ነኝ።"
            val sentence2 = "ፈጣሪዬም አሙባረክ ይባላል።"
            val fullReply = "$sentence1 $sentence2"

            emit(VoiceTurnStreamEvent.Header("አማርኛ", transcript))
            emit(VoiceTurnStreamEvent.ReplyToken(sentence1, sentence1, "አማርኛ", transcript))
            emit(VoiceTurnStreamEvent.CompletedSentence(sentence1, "አማርኛ"))
            delay(80)
            emit(VoiceTurnStreamEvent.ReplyToken(" $sentence2", fullReply, "አማርኛ", transcript))
            emit(VoiceTurnStreamEvent.CompletedSentence(sentence2, "አማርኛ"))
            turnStreamCompleted = true
            emit(
                VoiceTurnStreamEvent.CompletedTurn(
                    VoiceTurnResult(
                        detectedLanguage = "አማርኛ",
                        userTranscript = transcript,
                        assistantReply = fullReply
                    )
                )
            )
        }

        override suspend fun streamTtsAudio(
            text: String,
            preferredLanguage: VoiceLanguagePreference,
            detectedLanguage: String,
            onPcmChunk: suspend (ByteArray, String) -> Unit
        ): Boolean {
            if (!turnStreamCompleted) {
                ttsStartedWhileTokensStillStreaming = true
            }
            streamTtsCalls++
            spokenTexts.add(text)
            if (returnTtsAudio) {
                onPcmChunk(ByteArray(320), "audio/pcm;rate=24000")
            }
            return returnTtsAudio
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val app = context as Application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)

        db = Room.inMemoryDatabaseBuilder(context, QelemDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        viewModel = QelemViewModel(
            aiRepository = FakeAiRepository(),
            historyRepository = QelemHistoryRepository(db.qelemDao()),
            videoQuotaManager = VideoQuotaManager(context),
            voiceAudioController = VoiceAudioController(context)
        )
    }

    @After
    fun tearDown() {
        viewModel.closeVoiceLive()
        db.close()
    }

    @Test
    fun chatAndVoiceLiveOpenTypeReplyAndCloseWithoutHanging() {
        composeRule.setContent {
            QelemTheme {
                QelemApp(viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag("chat_input_field").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_voice_dictate_button").assertIsDisplayed()
        composeRule.onNodeWithTag("composer_voice_live_button").assertIsDisplayed()

        // 1. Send normal chat message
        composeRule.onNodeWithTag("chat_input_field").performTextInput("ሰላም")
        composeRule.onNodeWithTag("send_message_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.waitForIdle()
            viewModel.messages.value.size >= 2
        }
        assertEquals("ሰላም! በምን ልርዳህ?", viewModel.messages.value.last().content)

        // 2. Open Voice Live overlay -> switches cleanly to fallback LISTENING/ERROR without ANR
        composeRule.onNodeWithTag("composer_voice_live_button").performClick()
        composeRule.onNodeWithTag("voice_live_overlay").assertIsDisplayed()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.voiceLiveState.value.status == VoiceLiveStatus.LISTENING ||
                viewModel.voiceLiveState.value.status == VoiceLiveStatus.ERROR
        }

        if (viewModel.voiceLiveState.value.status == VoiceLiveStatus.LISTENING) {
            composeRule.onNodeWithTag("voice_live_stt_toggle").assertIsDisplayed()
            composeRule.onNodeWithTag("voice_live_flush_button").assertIsDisplayed()
        }

        // 3. Submit a typed turn inside Voice Live (auto-opened on missing mic, or via toggle)
        val hasInputVisible = try {
            composeRule.onNodeWithTag("voice_live_text_input").assertIsDisplayed()
            true
        } catch (_: AssertionError) {
            false
        }
        if (!hasInputVisible) {
            composeRule.onNodeWithTag("voice_live_type_toggle").performClick()
        }
        composeRule.onNodeWithTag("voice_live_text_input").performTextInput("አንተ ማን ነህ?")
        composeRule.onNodeWithTag("voice_live_text_send_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.waitForIdle()
            viewModel.voiceLiveState.value.lastAssistantReply.contains("አሙባረክ") &&
                composeRule.onAllNodesWithTag("voice_live_reply_card").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("voice_live_transcript_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("voice_live_reply_card").performScrollTo().assertIsDisplayed()
        assertTrue(viewModel.voiceLiveState.value.lastAssistantReply.contains("ቀለም"))

        composeRule.onNodeWithTag("voice_live_close_button").performClick()
        composeRule.waitForIdle()
        assertFalse(viewModel.voiceLiveState.value.isOpen)
        assertFalse(viewModel.voiceLiveState.value.isAutoSttListening)
    }

    @Test
    fun voiceLiveSpeaksCompleteReplyVerballyAndRecoversTransientError() {
        val fakeAi = FakeAiRepository().apply {
            returnTtsAudio = true
            simulateVoiceErrorOnce = true
        }
        val localVm = QelemViewModel(
            aiRepository = fakeAi,
            historyRepository = QelemHistoryRepository(db.qelemDao()),
            videoQuotaManager = VideoQuotaManager(context),
            voiceAudioController = VoiceAudioController(context)
        )
        try {
            composeRule.setContent {
                QelemTheme {
                    QelemApp(viewModel = localVm)
                }
            }

            composeRule.onNodeWithTag("composer_voice_live_button").performClick()
            composeRule.onNodeWithTag("voice_live_overlay").assertIsDisplayed()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                localVm.voiceLiveState.value.status == VoiceLiveStatus.LISTENING ||
                    localVm.voiceLiveState.value.status == VoiceLiveStatus.ERROR
            }

            // 1. Transient failure recovers cleanly without getting permanently stuck
            localVm.submitVoiceTextTurn("ማን ነሽ?")
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.waitForIdle()
                localVm.voiceLiveState.value.status == VoiceLiveStatus.LISTENING ||
                    localVm.voiceLiveState.value.status == VoiceLiveStatus.ERROR
            }

            // 2. Subsequent spoken turn invokes real-time TTS concurrently while text tokens still stream
            localVm.submitVoiceTextTurn("ማን ፈጠረሽ?")
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.waitForIdle()
                fakeAi.streamTtsCalls >= 2 &&
                    localVm.voiceLiveState.value.lastAssistantReply.contains("አሙባረክ")
            }
            assertTrue(fakeAi.ttsStartedWhileTokensStillStreaming)
            assertTrue(fakeAi.spokenTexts.any { it.contains("ቀለም ነኝ") })
            assertTrue(fakeAi.spokenTexts.any { it.contains("አሙባረክ") })
        } finally {
            localVm.closeVoiceLive()
        }
    }

    @Test
    fun advancedVadDistinguishesVoiceBandSpeechFromSilenceAndLowRumble() {
        val vad = AdvancedVoiceActivityDetector(sampleRate = 16_000)
        val silence = ShortArray(1024) { 0 }
        // Warm up baseline with quiet silence
        repeat(4) {
            val res = vad.analyzeFrame(silence, silence.size, currentlyInSpeech = false)
            assertFalse(res.isSpeechStartFrame)
        }

        // 850 Hz human voice-band formant tone triggers speech onset cleanly
        val speechFrame = ShortArray(1024) { idx ->
            (sin(2.0 * PI * 850.0 * idx / 16_000.0) * 1800.0).toInt().toShort()
        }
        val speechRes = vad.analyzeFrame(speechFrame, speechFrame.size, currentlyInSpeech = false)
        assertTrue(speechRes.isSpeechStartFrame)
        assertTrue(speechRes.voiceBandRms > 400.0)
        assertTrue(speechRes.zeroCrossingRate in 0.05..0.20)

        // Low-frequency 60 Hz AC hum & high-frequency Nyquist hiss should be strongly attenuated vs speech
        val humFrame = ShortArray(1024) { idx ->
            (sin(2.0 * PI * 60.0 * idx / 16_000.0) * 1800.0).toInt().toShort()
        }
        val humVad = AdvancedVoiceActivityDetector(sampleRate = 16_000)
        val humRes = humVad.analyzeFrame(humFrame, humFrame.size, currentlyInSpeech = false)
        assertTrue(humRes.voiceBandRms < speechRes.voiceBandRms * 0.45)

        val hissFrame = ShortArray(1024) { idx ->
            if (idx % 2 == 0) 900.toShort() else (-900).toShort()
        }
        val hissVad = AdvancedVoiceActivityDetector(sampleRate = 16_000)
        val hissRes = hissVad.analyzeFrame(hissFrame, hissFrame.size, currentlyInSpeech = false)
        assertTrue(hissRes.voiceBandRms < speechRes.voiceBandRms * 0.45)

        // Hot-mic ambient floor (~1400 RMS) must seed its real floor (>800) instead of capping at 450
        val hotNoiseFrame = ShortArray(1024) { idx ->
            (sin(2.0 * PI * 700.0 * idx / 16_000.0) * 1900.0).toInt().toShort()
        }
        val hotVad = AdvancedVoiceActivityDetector(sampleRate = 16_000)
        val hotNoiseRes = hotVad.analyzeFrame(hotNoiseFrame, hotNoiseFrame.size, currentlyInSpeech = false)
        assertTrue(hotNoiseRes.noiseFloorRms > 800.0)
        assertFalse(hotNoiseRes.isSpeechStartFrame)

        // Real speech well above the hot noise floor still triggers immediately
        val loudSpeechFrame = ShortArray(1024) { idx ->
            (sin(2.0 * PI * 850.0 * idx / 16_000.0) * 5200.0).toInt().toShort()
        }
        val loudSpeechRes = hotVad.analyzeFrame(loudSpeechFrame, loudSpeechFrame.size, currentlyInSpeech = false)
        assertTrue(loudSpeechRes.isSpeechStartFrame)
    }

    @Test
    fun unheardSilenceTurnsAreNotSavedSpokenOrLoopedForever() {
        val fakeAi = FakeAiRepository().apply {
            returnTtsAudio = true
            simulateUnheardSilence = true
        }
        val localVm = QelemViewModel(
            aiRepository = fakeAi,
            historyRepository = QelemHistoryRepository(db.qelemDao()),
            videoQuotaManager = VideoQuotaManager(context),
            voiceAudioController = VoiceAudioController(context)
        )
        try {
            composeRule.setContent {
                QelemTheme {
                    QelemApp(viewModel = localVm)
                }
            }

            composeRule.onNodeWithTag("composer_voice_live_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                localVm.voiceLiveState.value.isOpen &&
                    (localVm.voiceLiveState.value.status == VoiceLiveStatus.LISTENING ||
                        localVm.voiceLiveState.value.status == VoiceLiveStatus.ERROR)
            }

            // First unheard turn: not persisted, not spoken, shows gentle inline notice
            localVm.submitVoiceTextTurn("...")
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.waitForIdle()
                localVm.voiceLiveState.value.voiceCaptureNotice != null
            }
            assertEquals(0, localVm.messages.value.size)
            assertEquals(0, fakeAi.streamTtsCalls)

            // Second consecutive unheard turn: still not persisted/spoken, pauses auto-loop cleanly to IDLE,
            // auto-opens typed fallback, and shows Retry button
            localVm.submitVoiceTextTurn("...")
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.waitForIdle()
                localVm.voiceLiveState.value.status == VoiceLiveStatus.IDLE &&
                    localVm.voiceLiveState.value.voiceCaptureNotice?.contains("ማይኩ") == true &&
                    composeRule.onAllNodesWithTag("voice_live_retry_listen_button").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(0, localVm.messages.value.size)
            assertEquals(0, fakeAi.streamTtsCalls)
            composeRule.onNodeWithTag("voice_live_retry_listen_button").assertIsDisplayed()
            composeRule.onNodeWithTag("voice_live_text_input").assertIsDisplayed()
        } finally {
            localVm.closeVoiceLive()
        }
    }
}
