package com.example.domain

import android.graphics.Bitmap
import java.io.File

enum class AssistantMode(val displayName: String, val amharicTag: String, val description: String) {
    BALANCED("Qelem Pro", "ብልህ ረዳት", "Balanced reasoning, multilingual fluency & rich explanations"),
    FAST("Qelem Lite", "ፈጣን መልስ", "Ultra-fast everyday answers and quick translations"),
    CREATIVE("Qelem Studio", "ፈጠራ እና Prompt", "Deep 3D & Veo 3.1 prompt engineering and creative writing")
}

enum class MediaType(val label: String, val modelHint: String) {
    IMAGE("3D & Photo • ፎቶ", "3D FLUX"),
    VIDEO("Video • ቪዲዮ", "Veo 3.1 / LTX")
}

enum class ImageEngine(val label: String, val description: String) {
    FREE_FLUX("Free FLUX HD • ነጻ", "High-detail free AI photo generation (no billing required)"),
    NANO_BANANA("Nano Banana • Blaze", "Gemini image model (requires Firebase Blaze plan)")
}

enum class PhotoQuality(val label: String) {
    ULTRA_HD("Ultra HD • ከፍተኛ ጥራት"),
    STANDARD_HD("Standard • መደበኛ")
}

enum class StudioStyle(val label: String, val promptFragment: String) {
    RENDER_3D(
        "3D Cinema • 3D አኒሜሽን",
        "stunning 3D CGI render, Pixar and Unreal Engine 5 quality, physically based materials, subsurface scattering, volumetric global illumination, smooth sculpted forms, ultra-crisp 3D depth"
    ),
    HYPER_3D(
        "Hyper-3D Unreal 5",
        "photorealistic Unreal Engine 5.4 3D render, ray-traced reflections, Nanite micro-geometry, Lumen volumetric lighting, cinema-grade 3D character and environment detail"
    ),
    ISOMETRIC_3D(
        "3D Diorama • 3D ሞዴል",
        "charming 3D isometric miniature diorama, tilt-shift depth of field, tactile clay and glossy resin materials, studio softbox rim lighting, Octane 3D render"
    ),
    CINEMATIC(
        "Cinematic",
        "cinematic film still, shot on ARRI Alexa 35mm anamorphic lens, shallow depth of field, natural film color grading"
    ),
    PHOTOREAL(
        "Photorealistic",
        "hyper-realistic editorial photography, shot on 85mm f/1.4 prime lens, ultra-sharp micro-textures, natural skin pores and fabric weave"
    ),
    ETHIOPIAN_ART(
        "Modern Ethiopian Art",
        "contemporary Ethiopian fine art fusion, luminous gold leaf accents, rich woven textile geometry, expressive gallery oil brushwork"
    )
}

enum class StudioLighting(val label: String, val promptFragment: String) {
    GOLDEN_HOUR("Golden Hour", "warm golden hour sunlight casting long sculptural shadows and glowing rim highlights"),
    NEON_RAIN("Neon & Rain", "moody midnight rain, crisp neon reflections on wet surfaces, volumetric mist"),
    SOFT_STUDIO("Soft Studio", "diffused softbox studio key light, balanced fill, crystal-clear catchlights"),
    DRAMATIC("Chiaroscuro", "dramatic high-contrast chiaroscuro lighting, deep shadows, focused spotlight")
}

enum class CameraMotion(val label: String, val promptFragment: String) {
    DOLLY_IN("Smooth Dolly In", "slow cinematic dolly-in toward the focal subject"),
    DRONE_ORBIT("Aerial Orbit", "sweeping 180-degree aerial drone orbit revealing the full landscape"),
    TRACKING("Handheld Track", "fluid stabilized handheld tracking shot following natural motion"),
    STATIC_FRAME("Locked Tripod", "composed static tripod frame with subtle ambient environmental movement")
}

data class StudioPromptRequest(
    val userIdea: String,
    val mediaType: MediaType,
    val style: StudioStyle,
    val lighting: StudioLighting,
    val aspectRatio: String,
    val cameraMotion: CameraMotion,
    val videoDurationSeconds: Int = 10
)

data class StudioPromptResult(
    val craftedPrompt: String,
    val breakdownTitle: String,
    val guidanceNote: String
)

data class AiChatStreamState(
    val partialText: String,
    val isComplete: Boolean = false,
    val suggestedStudioPrompt: String? = null,
    val suggestedMediaType: MediaType? = null
)

sealed interface StudioImageState {
    data object Idle : StudioImageState
    data object Loading : StudioImageState
    data class Success(
        val bitmap: Bitmap,
        val usedPrompt: String,
        val resolutionLabel: String
    ) : StudioImageState
    data class Error(val message: String) : StudioImageState
}

sealed interface StudioVideoState {
    data object Idle : StudioVideoState
    data class Loading(val statusMessage: String) : StudioVideoState
    data class Success(
        val videoFile: File,
        val usedPrompt: String,
        val durationSeconds: Int,
        val engineLabel: String
    ) : StudioVideoState
    data class Error(val message: String) : StudioVideoState
}

enum class VoiceLiveStatus {
    CONNECTING,
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR
}

enum class VoiceLanguagePreference(
    val label: String,
    val bcp47Code: String?,
    val aiHint: String
) {
    AUTO("ሁሉም ቋንቋ • Auto", null, "Automatically match whatever language the user speaks or writes"),
    AMHARIC("አማርኛ", "am", "Amharic (አማርኛ ፊደል) ONLY — always understand and reply in pure Amharic Ethiopic script"),
    OROMO("Oromoo", null, "Afaan Oromoo"),
    TIGRIGNA("ትግርኛ", null, "Tigrigna (ትግርኛ ፊደል)"),
    ENGLISH("English", "en-US", "English"),
    ARABIC("العربية", "ar-EG", "Arabic (العربية)")
}

data class VoiceTurnResult(
    val detectedLanguage: String,
    val userTranscript: String,
    val assistantReply: String
)

sealed interface VoiceTurnStreamEvent {
    data class Header(
        val detectedLanguage: String,
        val userTranscript: String
    ) : VoiceTurnStreamEvent

    data class ReplyToken(
        val delta: String,
        val accumulatedReply: String,
        val detectedLanguage: String,
        val userTranscript: String
    ) : VoiceTurnStreamEvent

    data class CompletedSentence(
        val sentence: String,
        val detectedLanguage: String
    ) : VoiceTurnStreamEvent

    data class CompletedTurn(
        val result: VoiceTurnResult
    ) : VoiceTurnStreamEvent
}

data class VoiceLiveUiState(
    val isOpen: Boolean = false,
    val status: VoiceLiveStatus = VoiceLiveStatus.IDLE,
    val preferredLanguage: VoiceLanguagePreference = VoiceLanguagePreference.AUTO,
    val isMuted: Boolean = false,
    val isSpeakerMuted: Boolean = false,
    val isNativeRealtimeConnected: Boolean = false,
    val isAutoSttListening: Boolean = false,
    val detectedLanguage: String = "ሁሉም ቋንቋ • Auto",
    val livePartialTranscript: String = "",
    val lastUserTranscript: String = "",
    val lastAssistantReply: String = "",
    val voiceCaptureNotice: String? = null,
    val errorMessage: String? = null
)

