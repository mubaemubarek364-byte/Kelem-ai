package com.example.data.ai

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
import com.example.domain.VoiceTurnResult
import com.example.domain.VoiceTurnStreamEvent
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import kotlinx.coroutines.flow.Flow

/**
 * Abstraction for Qelem ("ቀለም") AI capabilities.
 */
interface QelemAiRepository {
    fun streamChatReply(
        userMessage: String,
        history: List<Pair<String, String>>,
        attachedImageUri: String?,
        mode: AssistantMode
    ): Flow<AiChatStreamState>

    suspend fun craftMediaPrompt(request: StudioPromptRequest): StudioPromptResult

    fun generateStudioImage(
        prompt: String,
        aspectRatio: String,
        engine: ImageEngine = ImageEngine.FREE_FLUX,
        quality: PhotoQuality = PhotoQuality.ULTRA_HD
    ): Flow<StudioImageState>

    fun generateStudioVideo(
        prompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        cameraMotion: CameraMotion = CameraMotion.DRONE_ORBIT,
        hfToken: String? = null,
        pollinationsKey: String? = null
    ): Flow<StudioVideoState>

    @OptIn(PublicPreviewAPI::class)
    suspend fun openLiveVoiceSession(
        preferredLanguage: VoiceLanguagePreference = VoiceLanguagePreference.AUTO,
        resumptionHandle: String? = null
    ): LiveSession

    suspend fun processVoiceTurn(
        wavBytes: ByteArray?,
        spokenTextFallback: String?,
        history: List<Pair<String, String>>,
        mode: AssistantMode,
        preferredLanguage: VoiceLanguagePreference = VoiceLanguagePreference.AUTO
    ): VoiceTurnResult

    fun streamVoiceTurn(
        wavBytes: ByteArray?,
        spokenTextFallback: String?,
        history: List<Pair<String, String>>,
        mode: AssistantMode,
        preferredLanguage: VoiceLanguagePreference = VoiceLanguagePreference.AUTO
    ): Flow<VoiceTurnStreamEvent>

    suspend fun streamTtsAudio(
        text: String,
        preferredLanguage: VoiceLanguagePreference = VoiceLanguagePreference.AUTO,
        detectedLanguage: String = "",
        onPcmChunk: suspend (pcmBytes: ByteArray, mimeType: String) -> Unit
    ): Boolean
}
