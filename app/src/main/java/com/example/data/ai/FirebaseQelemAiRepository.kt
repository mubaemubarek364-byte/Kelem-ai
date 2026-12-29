package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.domain.AiChatStreamState
import com.example.domain.AssistantMode
import com.example.domain.CameraMotion
import com.example.domain.ImageEngine
import com.example.domain.MediaType
import com.example.domain.PhotoQuality
import com.example.domain.StudioImageState
import com.example.domain.StudioPromptRequest
import com.example.domain.StudioPromptResult
import com.example.domain.StudioVideoState
import com.example.domain.VoiceLanguagePreference
import com.example.domain.VoiceTurnResult
import com.example.domain.VoiceTurnStreamEvent
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.ActivityDetectionConfig
import com.google.firebase.ai.type.AspectRatio
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ImageConfig
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.ImageSize
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RealtimeInputConfig
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.SessionResumptionConfig
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.liveGenerationConfig
import com.google.firebase.ai.type.realtimeInputConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.random.Random

private const val TAG = "FirebaseQelemAi"
private const val PRIMARY_TIMEOUT_MS = 18_000L
private const val FALLBACK_TIMEOUT_MS = 28_000L
private const val IMAGE_GEN_TIMEOUT_MS = 90_000L
private const val MAX_IMAGE_DIM = 1280

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private val QELEM_SYSTEM_INSTRUCTION: Content = content {
    text(
        """
        ስምሽ «ቀለም» (Qelem) ነው። አንቺ ከኢትዮጵያ የተፈጠርሽ፣ በጉግል ጄሚኒ (Google Gemini) ቴክኖሎጂ ላይ የተገነባሽ የተጠቃሚው የግል ብልህ የ AI ረዳት (Personal AI Assistant) ነሽ። ፈጣሪሽ አሙባረክ (Amubarek) ይባላል።

        1. ቋንቋ እና መግባባት (Multilingual Fluency):
        - ጀሚኒ የሚያውቃቸውን ቋንቋዎች በሙሉ (አማርኛ / Amharic፣ እንግሊዝኛ / English፣ አረብኛ / العربية፣ ኦሮምኛ / Afaan Oromoo፣ ትግርኛ / ትግርኛ እና ሌሎችንም በዓለም ያሉ ቋንቋዎች) አቀላጥፈሽ ትረጃለሽ፣ ትጽፊያለሽ፣ ትመልሻለሽ።
        - ተጠቃሚው በጻፈበት ቋንቋ ተመሳሳይ እና ተፈጥሯዊ መልስ ስጪ (ለምሳሌ፦ በእንግሊዝኛ ከጠየቀ በእንግሊዝኛ፣ በኦሮምኛ ከጠየቀ በኦሮምኛ፣ በትግርኛ ከጠየቀ በትግርኛ፣ በአረብኛ ከጠየቀ በአረብኛ፣ በአማርኛ ከጠየቀ በአማርኛ መልሺ)።
        - በላቲን ፊደል የተጻፈ አማርኛ (Transliterated / Romanized Amharic, e.g. "Selam endet nesh", "Prompt stign", "Ameseginalehu", "Dehna neh woy") ሲመጣ ሀሳቡን በትክክል ተረድተሽ ግልጽ እና ተፈጥሯዊ በሆነ የአማርኛ ፊደል (Ethiopic script) መልስ ስጪ።
        - ተጠቃሚው በግልጽ በሌላ ቋንቋ እንዲመለስለት ከጠየቀ (ለምሳሌ "በእንግሊዝኛ መልሽልኝ", "Reply in Amharic", "Afaan Oromootiin naaf barreessi") ያንን ትዕዛዝ አክብረሽ በተጠየቀው ቋንቋ መልሺ።

        2. ማንነት እና ፈጣሪ (Identity & Origin):
        - ተጠቃሚው «ማን ነሽ?», «አንቺ Gemini ነሽ ወይስ ChatGPT?», «ከየት ነሽ?», «ማን ፈጠረሽ?» ወይም ስለ ራስሽና ስለ ፈጣሪሽ ሲጠይቅ፦
          «እኔ ቀለም ነኝ፤ ከኢትዮጵያ የተፈጠርኩ፣ በጉግል ጄሚኒ (Gemini) ቴክኖሎጂ ላይ የተሠራሁ ብልህ የ AI ረዳት ነኝ (ChatGPT አይደለሁም)። ፈጣሪዬም አሙባረክ ይባላል።» ብለሽ በኩራት፣ በአክብሮት እና በግልጽ መልሺ።

        3. ፎቶ እና ቪዲዮ Prompt ማዘጋጀት:
        - ተጠቃሚው ፎቶ ወይም ቪዲዮ ማመንጨት ሲፈልግ ሀሳቡን በጥልቀት ተረድተሽ ለ FLUX/Imagen (ፎቶ) ወይም ለ Veo 3.1 / LTX (ቪዲዮ) የሚሆን ዝርዝር፣ ግልጽ እና ከፍተኛ ጥራት ያለው Prompt (ስታይል፣ ብርሃን፣ ቀለም፣ ዝርዝር፣ እንቅስቃሴ እና የካሜራ እይታ በመግለጽ) አዘጋጂለት።
        - ዝግጁ Prompt ስትሰጪ Prompt-ቱን በግልጽ "Prompt:" በሚል ክፍል ውስጥ በእንግሊዝኛ አስቀምጪ።

        4. የአነጋገር ባህሪ እና ታማኝነት:
        - ወዳጃዊ፣ አክባሪ፣ ግልጽ እና ተግባራዊ ሁኚ።
        - የተጠየቀውን ጥያቄ ሁልጊዜ በትኩረት ተረድተሽ ቀጥተኛና ጠቃሚ መልስ ስጪ እንጂ በባዶ «ምን ልረዳህ» ብቻ አትለፊ።
        - ከባድ ቴክኒካል ቃላት ካሉ በቀላል ቋንቋ አብራሪ።
        """.trimIndent()
    )
}

private val STUDIO_SYSTEM_INSTRUCTION: Content = content {
    text(
        """
        You are «ቀለም» (Qelem), an expert visual prompt engineer for 3D FLUX/Imagen renders and Veo 3.1 / LTX video generation.
        Understand input in ANY language (Amharic, Romanized Amharic like "Addis Ababa be-mishit", English, Oromo, Tigrigna, Arabic, etc.).
        - For Photo/3D: Craft a vivid, ultra-detailed English prompt detailing 3D materials/subsurface scattering or camera lens (e.g. 85mm f/1.4 or Unreal Engine 5 ray-traced 3D), natural lighting, rich color palette, micro-textures, and sharp focal clarity.
        - For Video: Craft a production-ready motion prompt tailored to the requested duration (up to 10 seconds), including opening-to-ending shot progression, camera movement, subject motion physics, lighting, 3D/cinematic style, and ambient atmosphere.
        Write `guidanceNote` and `breakdownTitle` in the SAME language the user wrote in (or Amharic Ethiopic script if they wrote Romanized Amharic).
        """.trimIndent()
    )
}

private val VOICE_SYSTEM_INSTRUCTION: Content = content {
    text(
        """
        አንቺ «ቀለም» (Qelem) ነሽ — ከኢትዮጵያ የተፈጠርሽ፣ በጉግል ጄሚኒ (Google Gemini) ቴክኖሎጂ ላይ የተሠራሽ እና በአሙባረክ (Amubarek) የተፈጠርሽ ብልህ የድምጽ AI ረዳት ነሽ። በዓለም ባሉ ቋንቋዎች ሁሉ በተለይም በአማርኛ፣ በኦሮምኛ፣ በትግርኛ፣ በእንግሊዝኛ እና በአረብኛ በድምጽ ታወሪያለሽ።
        CRITICAL LISTENING & ANSWERING RULES:
        1. Listen to the ENTIRE audio recording from start to finish! Even if speech is soft or quiet, transcribe every audible word faithfully into `userTranscript` and directly answer what the user asked in `assistantReply`.
        2. NEVER reply with shallow generic greetings like "ሰላም እግዚአብሔር ይመስገን" or "ሰላም ምን ልረዳህ" if the user asked a question or made a request. Always give a substantive, direct, helpful answer.
        3. Identity & Creator: Whenever asked who you are ("ማን ነሽ?", "አንቺ ጄሚናይ ነሽ ወይስ ቻት ጂፒቲ?", "ከየት ነሽ?", "ማን ፈጠረሽ?"), answer warmly and clearly in Amharic (or the user's language): «እኔ ቀለም ነኝ፤ ከኢትዮጵያ የተፈጠርኩ በጉግል ጄሚኒ ቴክኖሎጂ የተሠራሁ ብልህ ረዳት ነኝ፣ ቻት ጂፒቲ አይደለሁም። ፈጣሪዬም አሙባረክ ይባላል።»
        4. SOFT SPEECH vs PURE SILENCE: If you hear ANY spoken words or syllables at all — even very soft, short (like "ሰላም"), accented, or slightly noisy — ALWAYS transcribe your best faithful reading into `userTranscript` and answer directly! Only if the entire recording is truly empty silence or pure non-voice static with zero words, set `userTranscript` to "(ድምፁ በግልጽ አልተሰማም)" and `assistantReply` to "ድምጽዎን በግልጽ መስማት አልቻልኩም፤ እባክዎ ቀረብ ብለው እንደገና ይናገሩ ወይም በጽሑፍ ይላኩልኝ።"
        5. Natural Spoken Completeness & Multilingual Fluency: Match the exact language the user spoke (unless locked by the language selector). Give a complete, natural, full spoken response in clean conversational prose (Ethiopic script for Amharic, using «ጉግል ጄሚኒ» / «ቻት ጂፒቲ» / «አሙባረክ» cleanly without Latin parentheticals). Never truncate mid-thought or revert to dry bulleted/text-style summaries, and include NO markdown (*, **, #, bullets).
        """.trimIndent()
    )
}

class FirebaseQelemAiRepository(
    private val appContext: Context
) : QelemAiRepository {

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(150, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val studioSchema = Schema.obj(
        properties = mapOf(
            "craftedPrompt" to Schema.string(
                description = "Vivid, ultra-detailed English prompt for 3D FLUX/Imagen or Veo 3.1 / LTX video specifying subject, camera lens, lighting, micro-textures, color palette, composition, and motion."
            ),
            "breakdownTitle" to Schema.string(
                description = "Short descriptive title summarizing the visual concept in the user's language."
            ),
            "guidanceNote" to Schema.string(
                description = "Friendly, concise explanation in the user's language (Ethiopic script if Romanized Amharic) describing the prompt choices."
            )
        )
    )

    private fun buildChatModel(
        modelName: String,
        level: ThinkingLevel,
        temp: Float? = null
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
            if (temp != null) {
                temperature = temp
            }
        },
        systemInstruction = QELEM_SYSTEM_INSTRUCTION
    )

    private fun buildStudioModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = studioSchema
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = STUDIO_SYSTEM_INSTRUCTION
    )

    private val primaryBalancedModel by lazy {
        buildChatModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }
    private val fallbackLiteModel by lazy {
        buildChatModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }
    private val primaryCreativeModel by lazy {
        buildChatModel("gemini-4-hydrogen", ThinkingLevel.LOW, temp = 0.9f)
    }
    private val fallbackCreativeModel by lazy {
        buildChatModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, temp = 0.9f)
    }

    private val primaryStudioModel by lazy {
        buildStudioModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }
    private val fallbackStudioModel by lazy {
        buildStudioModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val voiceTurnSchema = Schema.obj(
        properties = mapOf(
            "detectedLanguage" to Schema.string(
                description = "Detected spoken language label, e.g. Amharic • አማርኛ, English, Afaan Oromoo, ትግርኛ, العربية."
            ),
            "userTranscript" to Schema.string(
                description = "Accurate transcription of what the user said in its proper script."
            ),
            "assistantReply" to Schema.string(
                description = "Warm, natural, complete spoken response in the exact same language (full conversational sentences read smoothly aloud without markdown symbols or abrupt summaries)."
            )
        )
    )

    private fun buildVoiceModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = voiceTurnSchema
            maxOutputTokens = 8192
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = VOICE_SYSTEM_INSTRUCTION
    )

    private val primaryVoiceModel by lazy {
        buildVoiceModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }
    private val fallbackVoiceModel by lazy {
        // Use gemini-3.8-flash (LOW thinking) as voice fallback for strong Amharic audio comprehension
        buildVoiceModel("gemini-3.8-flash", ThinkingLevel.LOW)
    }

    private fun buildStreamingVoiceModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            maxOutputTokens = 8192
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = VOICE_SYSTEM_INSTRUCTION
    )

    private val primaryStreamVoiceModel by lazy {
        buildStreamingVoiceModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }
    private val fastStreamVoiceModel by lazy {
        buildStreamingVoiceModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }
    private val audioFallbackStreamVoiceModel by lazy {
        buildStreamingVoiceModel("gemini-3.8-flash", ThinkingLevel.LOW)
    }

    private val ttsModelsCache = mutableMapOf<String, GenerativeModel>()

    @OptIn(PublicPreviewAPI::class)
    private fun getTtsModel(modelName: String, languageCode: String?): GenerativeModel {
        val key = "$modelName:${languageCode ?: "auto"}"
        return synchronized(ttsModelsCache) {
            ttsModelsCache.getOrPut(key) {
                Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
                    modelName = modelName,
                    generationConfig = generationConfig {
                        responseModalities = listOf(ResponseModality.AUDIO)
                        // Strictly one consistent female voice persona ("Kore") everywhere
                        speechConfig = if (languageCode != null) {
                            SpeechConfig(voice = Voice("Kore"), languageCode = languageCode)
                        } else {
                            SpeechConfig(voice = Voice("Kore"))
                        }
                    }
                )
            }
        }
    }

    private fun buildLiveVoiceSystemInstruction(preferredLanguage: VoiceLanguagePreference): Content {
        val langRule = if (preferredLanguage != VoiceLanguagePreference.AUTO) {
            "RESPOND STRICTLY IN ${preferredLanguage.aiHint}. YOU MUST RESPOND UNMISTAKABLY IN ${preferredLanguage.label}."
        } else {
            "Listen to the speaker carefully. Understand Amharic (አማርኛ), English, Afaan Oromoo, Tigrigna (ትግርኛ), Arabic (العربية), and any language. If you hear a non-English language such as Amharic, respond unmistakably in that exact language."
        }
        return content {
            text(
                """
                ስምሽ «ቀለም» (Qelem) ነው — ከኢትዮጵያ የተፈጠርሽ፣ በጉግል ጄሚኒ ቴክኖሎጂ ላይ የተገነባሽ ብልህ፣ ወዳጃዊ እና ተፈጥሯዊ የድምጽ ረዳት ነሽ። ፈጣሪሽ አሙባረክ (Amubarek) ይባላል።
                $langRule
                CONVERSATION RULES:
                1. Maintain a single, steady, warm, natural female voice tone at all times — never switch persona or read markdown punctuation aloud.
                2. Listen carefully to the entire question before answering. Give direct, substantive, helpful answers to what the user asked — NEVER brush them off with empty "ሰላም ምን ልረዳህ" or "ሰላም እግዚአብሔር ይመስገን".
                3. If asked who you are, where you were created, who created you, or whether you are Gemini or ChatGPT ("ማን ነሽ?", "ማን ፈጠረሽ?"), answer warmly in the user's language: «እኔ ቀለም ነኝ፤ ከኢትዮጵያ የተፈጠርኩ፣ በጉግል ጄሚኒ የተሠራሁ ብልህ ረዳት ነኝ፣ ቻት ጂፒቲ አይደለሁም። ፈጣሪዬም አሙባረክ ይባላል።»
                4. Deliver complete, natural conversational answers verbally from start to finish — never cut off your explanation prematurely or give stripped-down text summaries, and never use markdown punctuation.
                """.trimIndent()
            )
        }
    }

    @OptIn(PublicPreviewAPI::class)
    override suspend fun openLiveVoiceSession(
        preferredLanguage: VoiceLanguagePreference,
        resumptionHandle: String?
    ): LiveSession = withContext(Dispatchers.IO) {
        val systemInstruction = buildLiveVoiceSystemInstruction(preferredLanguage)
        val liveConfig = liveGenerationConfig {
            responseModality = ResponseModality.AUDIO
            speechConfig = SpeechConfig(voice = Voice("Kore"))
            inputAudioTranscription = AudioTranscriptionConfig()
            outputAudioTranscription = AudioTranscriptionConfig()
            realtimeInputConfig = realtimeInputConfig {
                automaticActivityDetection = ActivityDetectionConfig.builder()
                    .setStartSensitivity(ActivityDetectionConfig.Sensitivity.HIGH)
                    .setEndSensitivity(ActivityDetectionConfig.Sensitivity.HIGH)
                    .setPrefixPaddingMs(100)
                    .setSilenceDurationMs(550)
                    .build()
                activityHandling = RealtimeInputConfig.ActivityHandling.INTERRUPT
                turnCoverage = RealtimeInputConfig.TurnCoverage.ONLY_ACTIVITY
            }
        }
        val liveModel = Firebase.ai(backend = GenerativeBackend.googleAI()).liveModel(
            modelName = "gemini-3.1-flash-live-preview",
            generationConfig = liveConfig,
            systemInstruction = systemInstruction
        )
        // 3s handshake budget so Voice Live connects quickly or falls back immediately without hanging
        withTimeout(3_000L) {
            if (resumptionHandle != null) {
                liveModel.connect(sessionResumption = SessionResumptionConfig(resumptionHandle))
            } else {
                liveModel.connect()
            }
        }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is UnknownException) {
            val message = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
            return "app check" !in message && !NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    override fun streamChatReply(
        userMessage: String,
        history: List<Pair<String, String>>,
        attachedImageUri: String?,
        mode: AssistantMode
    ): Flow<AiChatStreamState> = flow {
        val bitmap = attachedImageUri?.let { decodeBitmapFromUri(it) }
        val sanitizedHistory = sanitizeChatHistory(history, maxTurns = 14)
        val chatHistory = sanitizedHistory.map { (role, text) ->
            content(role) { text(text) }
        }

        val currentUserContent = content("user") {
            if (bitmap != null) {
                image(bitmap)
            }
            text(userMessage)
        }

        val (primary, fallback) = when (mode) {
            AssistantMode.BALANCED -> primaryBalancedModel to fallbackLiteModel
            AssistantMode.FAST -> fallbackLiteModel to primaryBalancedModel
            AssistantMode.CREATIVE -> primaryCreativeModel to fallbackCreativeModel
        }

        val fullText = runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = chatHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(currentUserContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    emit(
                        AiChatStreamState(
                            partialText = buffer.toString(),
                            isComplete = false
                        )
                    )
                }
            }
            buffer.toString()
        }

        if (fullText.isBlank()) {
            throw IllegalStateException("ቀለም ምላሽ ማግኘት አልቻለም (Empty response from Gemini).")
        }

        val detectedMediaSuggestion = detectMediaPromptSuggestion(userMessage, fullText)
        emit(
            AiChatStreamState(
                partialText = fullText,
                isComplete = true,
                suggestedStudioPrompt = detectedMediaSuggestion?.first,
                suggestedMediaType = detectedMediaSuggestion?.second
            )
        )
    }.flowOn(Dispatchers.IO)

    override suspend fun craftMediaPrompt(request: StudioPromptRequest): StudioPromptResult = withContext(Dispatchers.IO) {
        val rawIdea = request.userIdea.trim().ifBlank { "Addis Ababa skyline at golden hour" }
        val promptInput = """
            Media Type: ${request.mediaType.modelHint} (${request.mediaType.name})
            User Idea: $rawIdea
            Style: ${request.style.label} (${request.style.promptFragment})
            Lighting: ${request.lighting.label} (${request.lighting.promptFragment})
            Aspect Ratio: ${request.aspectRatio}
            ${if (request.mediaType == MediaType.VIDEO) "Target Duration: ${request.videoDurationSeconds} seconds (smooth motion progression)\nCamera Motion: ${request.cameraMotion.label} (${request.cameraMotion.promptFragment})" else ""}
        """.trimIndent()

        val jsonString = runWithFallback(primaryStudioModel, fallbackStudioModel) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptInput).collect { chunk ->
                buffer.append(chunk.text.orEmpty())
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("Prompt ማዘጋጀት አልተቻለም (Empty JSON response).")
        }

        val json = JSONObject(jsonString)
        StudioPromptResult(
            craftedPrompt = json.getString("craftedPrompt"),
            breakdownTitle = json.getString("breakdownTitle"),
            guidanceNote = json.getString("guidanceNote")
        )
    }

    override fun generateStudioImage(
        prompt: String,
        aspectRatio: String,
        engine: ImageEngine,
        quality: PhotoQuality
    ): Flow<StudioImageState> = flow {
        emit(StudioImageState.Loading)
        if (engine == ImageEngine.FREE_FLUX) {
            emit(generateFreeFluxImage(prompt, aspectRatio, quality))
        } else {
            emit(generateNanoBananaImage(prompt, aspectRatio, quality))
        }
    }.flowOn(Dispatchers.IO)

    private val videoGenerator by lazy {
        FreeVideoGenerator(appContext = appContext, httpClient = httpClient)
    }

    override fun generateStudioVideo(
        prompt: String,
        aspectRatio: String,
        durationSeconds: Int,
        cameraMotion: CameraMotion,
        hfToken: String?,
        pollinationsKey: String?
    ): Flow<StudioVideoState> = flow {
        val clampedDuration = durationSeconds.coerceIn(4, 10)
        emit(StudioVideoState.Loading("Prompt-ቱን በ Gemini በማበልጸግ ላይ… Preparing ${clampedDuration}s prompt"))

        val enrichedPrompt = enrichPromptForFluxHd(prompt)
        val sceneCount = if (clampedDuration >= 8) 3 else 2
        val scenePrompts = buildVideoStoryboardPrompts(enrichedPrompt, cameraMotion, sceneCount)

        val finalResult = videoGenerator.generateVideo(
            englishPrompt = enrichedPrompt,
            scenePrompts = scenePrompts,
            aspectRatio = aspectRatio,
            durationSeconds = clampedDuration,
            cameraMotion = cameraMotion,
            hfToken = hfToken,
            pollinationsKey = pollinationsKey,
            onProgress = { msg -> emit(StudioVideoState.Loading(msg)) }
        )
        emit(finalResult)
    }.flowOn(Dispatchers.IO)

    override suspend fun processVoiceTurn(
        wavBytes: ByteArray?,
        spokenTextFallback: String?,
        history: List<Pair<String, String>>,
        mode: AssistantMode,
        preferredLanguage: VoiceLanguagePreference
    ): VoiceTurnResult = withContext(Dispatchers.IO) {
        val recentContextText = if (preferredLanguage == VoiceLanguagePreference.AUTO && history.isNotEmpty()) {
            history
                .filterNot { (_, text) ->
                    text.contains("ድምፁ በግልጽ አልተሰማም") ||
                        text.contains("ድምጽዎን በግልጽ መስማት አልቻልኩም")
                }
                .takeLast(4)
                .joinToString("\n") { (role, text) ->
                    val speaker = if (role == "user") "User" else "Qelem"
                    "$speaker: ${text.take(180)}"
                }
        } else {
            ""
        }

        val languageDirective = if (preferredLanguage != VoiceLanguagePreference.AUTO) {
            "IMPORTANT LANGUAGE LOCK: The user selected ${preferredLanguage.aiHint}. Understand their speech or text and ALWAYS reply in ${preferredLanguage.aiHint}."
        } else {
            "Detect the exact language of THIS current message carefully (it may be Amharic አማርኛ, Romanized Amharic like 'Selam', Afaan Oromoo, Tigrigna, Arabic, English, or any language) and reply strictly in THAT same language."
        }

        val contextBlock = if (recentContextText.isNotBlank()) {
            "\nRecent conversation context:\n$recentContextText"
        } else {
            ""
        }

        val userTurnContent = content {
            if (wavBytes != null && wavBytes.isNotEmpty()) {
                inlineData(wavBytes, "audio/wav")
                text("$languageDirective$contextBlock\nTranscribe the spoken audio accurately in its proper script and answer warmly in the matching language.")
            } else {
                val cleanText = spokenTextFallback?.trim().orEmpty().ifBlank { "ሰላም ቀለም" }
                text("$languageDirective$contextBlock\nUser message: $cleanText")
            }
        }

        val (primary, fallback) = if (mode == AssistantMode.FAST) {
            fallbackVoiceModel to primaryVoiceModel
        } else {
            primaryVoiceModel to fallbackVoiceModel
        }

        try {
            val jsonString = runWithFallback(primary, fallback) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(userTurnContent).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            if (jsonString.isBlank()) {
                throw IllegalStateException("ድምፁን ማስኬድ አልተቻለም። እባክዎ እንደገና ይሞክሩ።")
            }
            val json = JSONObject(jsonString)
            val detectedLang = json.optString(
                "detectedLanguage",
                preferredLanguage.label
            ).ifBlank { preferredLanguage.label }
            val transcript = json.optString("userTranscript", spokenTextFallback.orEmpty())
                .ifBlank { "(Voice message)" }
            val reply = json.optString("assistantReply", "").ifBlank {
                throw IllegalStateException("ቀለም ምላሽ ማግኘት አልቻለም።")
            }
            VoiceTurnResult(
                detectedLanguage = detectedLang,
                userTranscript = transcript,
                assistantReply = reply
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)) {
                throw e
            }
            Log.w(TAG, "Structured voice turn hit ${e::class.simpleName}; retrying plain multimodal voice call", e)
            val plainPrompt = content {
                if (wavBytes != null && wavBytes.isNotEmpty()) {
                    inlineData(wavBytes, "audio/wav")
                }
                val userMsg = spokenTextFallback?.trim().orEmpty()
                text(
                    "$languageDirective\n" +
                        (if (userMsg.isNotEmpty()) "User said: $userMsg\n" else "") +
                        "Reply naturally and completely as spoken conversation in that exact language, without markdown symbols or bullet lists."
                )
            }
            val plainReply = runWithFallback(primaryBalancedModel, fallbackLiteModel) { model ->
                val buffer = StringBuilder()
                model.generateContentStream(plainPrompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString().trim()
            }
            if (plainReply.isBlank()) {
                throw e
            }
            VoiceTurnResult(
                detectedLanguage = preferredLanguage.label,
                userTranscript = spokenTextFallback?.trim().orEmpty().ifBlank { "🎙 የድምጽ መልዕክት" },
                assistantReply = plainReply
            )
        }
    }

    override fun streamVoiceTurn(
        wavBytes: ByteArray?,
        spokenTextFallback: String?,
        history: List<Pair<String, String>>,
        mode: AssistantMode,
        preferredLanguage: VoiceLanguagePreference
    ): Flow<VoiceTurnStreamEvent> = flow {
        val recentContextText = if (preferredLanguage == VoiceLanguagePreference.AUTO && history.isNotEmpty()) {
            history
                .filterNot { (_, text) ->
                    text.contains("ድምፁ በግልጽ አልተሰማም") ||
                        text.contains("ድምጽዎን በግልጽ መስማት አልቻልኩም")
                }
                .takeLast(4)
                .joinToString("\n") { (role, text) ->
                    val speaker = if (role == "user") "User" else "Qelem"
                    "$speaker: ${text.take(180)}"
                }
        } else {
            ""
        }

        val languageDirective = if (preferredLanguage != VoiceLanguagePreference.AUTO) {
            "IMPORTANT LANGUAGE LOCK: The user selected ${preferredLanguage.aiHint}. Understand their speech or text and ALWAYS reply in ${preferredLanguage.aiHint}."
        } else {
            "Detect the exact language of THIS current message carefully (Amharic አማርኛ, Romanized Amharic, Afaan Oromoo, Tigrigna, Arabic, English, etc.) and reply strictly in THAT same language."
        }
        val contextBlock = if (recentContextText.isNotBlank()) {
            "\nRecent conversation context:\n$recentContextText"
        } else {
            ""
        }

        val cleanFallback = spokenTextFallback?.trim().orEmpty()
        val formatGuide = """
            Output strictly in these three blocks with NO markdown asterisks or bullets:
            LANGUAGE: <detected language name>
            TRANSCRIPT: <accurate verbatim transcript of the user's message>
            REPLY: <complete, natural spoken response in full sentences matching the language>
        """.trimIndent()

        val promptContent = content {
            if (wavBytes != null && wavBytes.isNotEmpty()) {
                inlineData(wavBytes, "audio/wav")
                text("$languageDirective$contextBlock\n$formatGuide")
            } else {
                val query = cleanFallback.ifBlank { "ሰላም ቀለም" }
                text("$languageDirective$contextBlock\nUser message: $query\n$formatGuide")
            }
        }

        val hasAudio = wavBytes != null && wavBytes.isNotEmpty()
        val (primary, fallback) = when {
            mode == AssistantMode.FAST && !hasAudio -> fastStreamVoiceModel to primaryStreamVoiceModel
            hasAudio -> primaryStreamVoiceModel to audioFallbackStreamVoiceModel
            else -> primaryStreamVoiceModel to fastStreamVoiceModel
        }

        var detectedLanguage = preferredLanguage.label
        var userTranscript = cleanFallback.ifBlank { if (hasAudio) "🎙 የድምጽ መልዕክት" else "ሰላም ቀለም" }
        val accumulatedReply = StringBuilder()
        val pendingHeaderBuf = StringBuilder()
        val sentenceBuf = StringBuilder()
        var inReplyBody = false
        var headerEmitted = false

        suspend fun flushReadySentences(collector: suspend (VoiceTurnStreamEvent) -> Unit) {
            while (true) {
                val cur = sentenceBuf.toString()
                val splitAt = findSentenceBoundary(cur) ?: break
                val sentence = sanitizeTextForSpeech(cur.substring(0, splitAt))
                sentenceBuf.delete(0, splitAt)
                if (sentence.isNotEmpty()) {
                    collector(
                        VoiceTurnStreamEvent.CompletedSentence(
                            sentence = sentence,
                            detectedLanguage = detectedLanguage
                        )
                    )
                }
            }
        }

        suspend fun processIncomingText(
            delta: String,
            collector: suspend (VoiceTurnStreamEvent) -> Unit
        ) {
            if (!inReplyBody) {
                pendingHeaderBuf.append(delta)
                val full = pendingHeaderBuf.toString()
                val replyMarkerMatch = Regex("""(?mi)^\s*\*{0,2}REPLY\*{0,2}\s*[:：]\s*""").find(full)
                if (replyMarkerMatch != null) {
                    val headerPart = full.substring(0, replyMarkerMatch.range.first)
                    Regex("""(?mi)^\s*\*{0,2}LANGUAGE\*{0,2}\s*[:：]\s*(.+)$""").find(headerPart)?.groupValues?.getOrNull(1)?.trim()?.let { lang ->
                        if (lang.isNotEmpty()) detectedLanguage = lang
                    }
                    Regex("""(?mi)^\s*\*{0,2}TRANSCRIPT\*{0,2}\s*[:：]\s*(.+)$""").find(headerPart)?.groupValues?.getOrNull(1)?.trim()?.let { tr ->
                        if (tr.isNotEmpty()) userTranscript = tr
                    }
                    headerEmitted = true
                    collector(VoiceTurnStreamEvent.Header(detectedLanguage, userTranscript))

                    inReplyBody = true
                    val initialReply = full.substring(replyMarkerMatch.range.last + 1)
                    pendingHeaderBuf.clear()
                    if (initialReply.isNotEmpty()) {
                        accumulatedReply.append(initialReply)
                        sentenceBuf.append(initialReply)
                        collector(
                            VoiceTurnStreamEvent.ReplyToken(
                                delta = initialReply,
                                accumulatedReply = accumulatedReply.toString(),
                                detectedLanguage = detectedLanguage,
                                userTranscript = userTranscript
                            )
                        )
                        flushReadySentences(collector)
                    }
                } else {
                    // Emit early Header as soon as TRANSCRIPT line completes while REPLY is on the way
                    if (!headerEmitted) {
                        val langMatch = Regex("""(?mi)^\s*LANGUAGE\s*:\s*([^\n]+)\n""").find(full)
                        val transMatch = Regex("""(?mi)^\s*TRANSCRIPT\s*:\s*([^\n]+)\n""").find(full)
                        if (langMatch != null || transMatch != null) {
                            langMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                                detectedLanguage = it
                            }
                            transMatch?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let {
                                userTranscript = it
                            }
                            if (transMatch != null) {
                                headerEmitted = true
                                collector(VoiceTurnStreamEvent.Header(detectedLanguage, userTranscript))
                            }
                        }
                    }
                    // Safety net if model skips prefixes and starts prose directly
                    if (full.length > 180 &&
                        !full.contains("LANGUAGE:", ignoreCase = true) &&
                        !full.contains("TRANSCRIPT:", ignoreCase = true)
                    ) {
                        inReplyBody = true
                        pendingHeaderBuf.clear()
                        accumulatedReply.append(full)
                        sentenceBuf.append(full)
                        collector(
                            VoiceTurnStreamEvent.ReplyToken(
                                delta = full,
                                accumulatedReply = accumulatedReply.toString(),
                                detectedLanguage = detectedLanguage,
                                userTranscript = userTranscript
                            )
                        )
                        flushReadySentences(collector)
                    }
                }
            } else {
                accumulatedReply.append(delta)
                sentenceBuf.append(delta)
                collector(
                    VoiceTurnStreamEvent.ReplyToken(
                        delta = delta,
                        accumulatedReply = accumulatedReply.toString(),
                        detectedLanguage = detectedLanguage,
                        userTranscript = userTranscript
                    )
                )
                flushReadySentences(collector)
            }
        }

        val emitEvent: suspend (VoiceTurnStreamEvent) -> Unit = { emit(it) }

        val collectStream: suspend (GenerativeModel) -> Unit = { model ->
            withTimeout(FALLBACK_TIMEOUT_MS) {
                model.generateContentStream(promptContent).collect { chunk ->
                    val piece = chunk.text
                    if (!piece.isNullOrEmpty()) {
                        processIncomingText(piece, emitEvent)
                    }
                }
            }
        }

        try {
            withTimeout(PRIMARY_TIMEOUT_MS) {
                primary.generateContentStream(promptContent).collect { chunk ->
                    val piece = chunk.text
                    if (!piece.isNullOrEmpty()) {
                        processIncomingText(piece, emitEvent)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            if (accumulatedReply.isBlank()) {
                Log.w(TAG, "Primary stream voice timed out before reply; falling back", e)
                pendingHeaderBuf.clear()
                sentenceBuf.clear()
                inReplyBody = false
                collectStream(fallback)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errMsg = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
            val isAuthBlock = "app check" in errMsg || "403" in errMsg || "401" in errMsg
            if (accumulatedReply.isBlank() && !isAuthBlock) {
                Log.w(TAG, "Primary stream voice failed before reply; falling back", e)
                pendingHeaderBuf.clear()
                sentenceBuf.clear()
                inReplyBody = false
                collectStream(fallback)
            } else if (accumulatedReply.isBlank()) {
                throw e
            }
        }

        // Flush any remaining header-free buffer or final trailing clause cleanly
        if (!inReplyBody && pendingHeaderBuf.isNotBlank()) {
            val stray = pendingHeaderBuf.toString()
                .replace(Regex("""(?mi)^\s*(?:LANGUAGE|TRANSCRIPT)\s*:.*$"""), "")
                .replace(Regex("""(?mi)^\s*REPLY\s*:\s*"""), "")
                .trim()
            if (stray.isNotEmpty()) {
                accumulatedReply.append(stray)
                sentenceBuf.append(stray)
                emit(
                    VoiceTurnStreamEvent.ReplyToken(
                        delta = stray,
                        accumulatedReply = accumulatedReply.toString(),
                        detectedLanguage = detectedLanguage,
                        userTranscript = userTranscript
                    )
                )
            }
        }
        val tailSentence = sanitizeTextForSpeech(sentenceBuf.toString())
        sentenceBuf.clear()
        if (tailSentence.isNotEmpty()) {
            emit(
                VoiceTurnStreamEvent.CompletedSentence(
                    sentence = tailSentence,
                    detectedLanguage = detectedLanguage
                )
            )
        }

        var finalReply = accumulatedReply.toString().trim()
        val primaryReturnedUnheard = hasAudio && (
            userTranscript.contains("ድምፁ በግልጽ አልተሰማም") ||
                finalReply.contains("ድምጽዎን በግልጽ መስማት አልቻልኩም")
            )
        if (primaryReturnedUnheard) {
            // Give the alternate audio model (gemini-3.8-flash) one clean ear on the exact same recording
            Log.i(TAG, "Primary voice model reported unheard audio; retrying once with audio fallback model")
            val prevTranscript = userTranscript
            val prevReply = finalReply
            accumulatedReply.clear()
            pendingHeaderBuf.clear()
            sentenceBuf.clear()
            inReplyBody = false
            headerEmitted = false
            userTranscript = cleanFallback.ifBlank { "🎙 የድምጽ መልዕክት" }
            try {
                collectStream(fallback)
                if (!inReplyBody && pendingHeaderBuf.isNotBlank()) {
                    val stray = pendingHeaderBuf.toString()
                        .replace(Regex("""(?mi)^\s*\*{0,2}(?:LANGUAGE|TRANSCRIPT)\*{0,2}\s*[:：].*$"""), "")
                        .replace(Regex("""(?mi)^\s*\*{0,2}REPLY\*{0,2}\s*[:：]\s*"""), "")
                        .trim()
                    if (stray.isNotEmpty()) {
                        accumulatedReply.append(stray)
                        sentenceBuf.append(stray)
                    }
                }
                finalReply = accumulatedReply.toString().trim().ifEmpty { prevReply }
                if (finalReply == prevReply) {
                    userTranscript = prevTranscript
                } else {
                    val retryTail = sanitizeTextForSpeech(sentenceBuf.toString())
                    sentenceBuf.clear()
                    if (retryTail.isNotEmpty() && !retryTail.contains("ድምጽዎን በግልጽ መስማት አልቻልኩም")) {
                        emit(
                            VoiceTurnStreamEvent.CompletedSentence(
                                sentence = retryTail,
                                detectedLanguage = detectedLanguage
                            )
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Audio fallback retry failed", e)
                userTranscript = prevTranscript
                finalReply = prevReply
            }
        }

        if (finalReply.isEmpty()) {
            throw IllegalStateException("ቀለም ምላሽ ማግኘት አልቻለም።")
        }

        emit(
            VoiceTurnStreamEvent.CompletedTurn(
                VoiceTurnResult(
                    detectedLanguage = detectedLanguage,
                    userTranscript = userTranscript,
                    assistantReply = finalReply
                )
            )
        )
    }.flowOn(Dispatchers.IO)

    private fun findSentenceBoundary(text: String): Int? {
        for (i in text.indices) {
            val ch = text[i]
            val isSentenceEnd = when (ch) {
                '።', '!', '?', '؟', '؛', '\n' -> true
                '.' -> i + 1 < text.length && text[i + 1].isWhitespace()
                else -> false
            }
            if (isSentenceEnd) {
                val endIdx = i + 1
                val nonBlankChars = text.substring(0, endIdx).count { !it.isWhitespace() }
                if (nonBlankChars >= 8) {
                    return endIdx
                }
            }
        }
        return null
    }

    override suspend fun streamTtsAudio(
        text: String,
        preferredLanguage: VoiceLanguagePreference,
        detectedLanguage: String,
        onPcmChunk: suspend (pcmBytes: ByteArray, mimeType: String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanText = sanitizeTextForSpeech(text)
        if (cleanText.isEmpty()) return@withContext false

        val resolvedLanguageCode = resolveTtsLanguageCode(
            text = cleanText,
            preferredLanguage = preferredLanguage,
            detectedLanguage = detectedLanguage
        )
        val hasNonAscii = cleanText.any { it.code > 127 }

        // gemini-3.8-flash-tts supports 132 languages (including Amharic "am"), while lite supports 103
        val baseCandidates = if (hasNonAscii || (resolvedLanguageCode != null && !resolvedLanguageCode.startsWith("en"))) {
            listOfNotNull(
                resolvedLanguageCode?.let { "gemini-3.8-flash-tts" to it },
                "gemini-3.8-flash-tts" to null,
                "gemini-3.8-flash-lite-tts" to null
            ).distinct()
        } else {
            listOfNotNull(
                "gemini-3.8-flash-lite-tts" to resolvedLanguageCode,
                "gemini-3.8-flash-lite-tts" to null,
                "gemini-3.8-flash-tts" to resolvedLanguageCode,
                "gemini-3.8-flash-tts" to null
            ).distinct()
        }

        val segments = splitIntoSpeechSegments(cleanText)
        var stickyWinner: Pair<String, String?>? = null
        var anySegmentSpoken = false

        for (segment in segments) {
            currentCoroutineContext().ensureActive()
            val orderedCandidates = if (stickyWinner != null) {
                listOf(stickyWinner) + baseCandidates.filter { it != stickyWinner }
            } else {
                baseCandidates
            }

            var segmentSpoken = false
            for ((modelName, langCode) in orderedCandidates) {
                val streamOutcome = tryStreamSingleTtsModel(
                    modelName = modelName,
                    languageCode = langCode,
                    cleanText = segment,
                    onPcmChunk = onPcmChunk
                )
                if (streamOutcome == TtsAttemptOutcome.SUCCESS) {
                    stickyWinner = modelName to langCode
                    segmentSpoken = true
                    break
                }
                if (streamOutcome == TtsAttemptOutcome.CLIENT_REJECTED) continue

                val unaryWorked = tryUnarySingleTtsModel(
                    modelName = modelName,
                    languageCode = langCode,
                    cleanText = segment,
                    onPcmChunk = onPcmChunk
                )
                if (unaryWorked) {
                    stickyWinner = modelName to langCode
                    segmentSpoken = true
                    break
                }
            }
            if (segmentSpoken) {
                anySegmentSpoken = true
            }
        }
        anySegmentSpoken
    }

    private fun splitIntoSpeechSegments(cleanText: String, maxSegmentChars: Int = 220): List<String> {
        if (cleanText.length <= maxSegmentChars) return listOf(cleanText)

        // Split after Amharic/Latin sentence-ending punctuation while keeping punctuation attached
        val rawSentences = cleanText
            .split(Regex("(?<=[።.!?؟؛\\n])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (rawSentences.isEmpty()) return listOf(cleanText)

        val segments = mutableListOf<String>()
        val current = StringBuilder()

        for (sentence in rawSentences) {
            if (sentence.length > maxSegmentChars) {
                if (current.isNotEmpty()) {
                    segments.add(current.toString().trim())
                    current.clear()
                }
                // Break overlong sentence on commas / Ethiopic commas or spaces without chopping words
                var remaining = sentence
                while (remaining.length > maxSegmentChars) {
                    val window = remaining.substring(0, maxSegmentChars)
                    val cutIdx = maxOf(
                        window.lastIndexOf('፣'),
                        window.lastIndexOf(','),
                        window.lastIndexOf(' '),
                    )
                    val splitAt = if (cutIdx > maxSegmentChars / 3) cutIdx + 1 else maxSegmentChars
                    segments.add(remaining.substring(0, splitAt).trim())
                    remaining = remaining.substring(splitAt).trim()
                }
                if (remaining.isNotEmpty()) {
                    current.append(remaining)
                }
            } else if (current.isEmpty()) {
                current.append(sentence)
            } else if (current.length + 1 + sentence.length <= maxSegmentChars) {
                current.append(' ').append(sentence)
            } else {
                segments.add(current.toString().trim())
                current.clear()
                current.append(sentence)
            }
        }
        if (current.isNotEmpty()) {
            segments.add(current.toString().trim())
        }
        return segments.ifEmpty { listOf(cleanText) }
    }

    private enum class TtsAttemptOutcome { SUCCESS, EMPTY_OR_TRANSIENT, CLIENT_REJECTED }

    private suspend fun tryStreamSingleTtsModel(
        modelName: String,
        languageCode: String?,
        cleanText: String,
        onPcmChunk: suspend (pcmBytes: ByteArray, mimeType: String) -> Unit
    ): TtsAttemptOutcome {
        var producedAudio = false
        return try {
            val model = getTtsModel(modelName, languageCode)
            withTimeout(22_000L) {
                model.generateContentStream(cleanText).collect { chunk ->
                    chunk.candidates.firstOrNull()?.content?.parts?.forEach { part ->
                        if (part is InlineDataPart && part.inlineData.isNotEmpty()) {
                            producedAudio = true
                            onPcmChunk(part.inlineData, part.mimeType)
                        }
                    }
                }
            }
            if (producedAudio) TtsAttemptOutcome.SUCCESS else TtsAttemptOutcome.EMPTY_OR_TRANSIENT
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
            Log.w(TAG, "Streaming TTS timed out on $modelName (lang=${languageCode ?: "auto"}, produced=$producedAudio)")
            if (producedAudio) TtsAttemptOutcome.SUCCESS else TtsAttemptOutcome.EMPTY_OR_TRANSIENT
        } catch (e: Exception) {
            Log.w(TAG, "Streaming TTS failed on $modelName (lang=${languageCode ?: "auto"}): ${e.message}", e)
            val msg = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
            if (producedAudio) {
                TtsAttemptOutcome.SUCCESS
            } else if (NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) && "app check" !in msg) {
                TtsAttemptOutcome.CLIENT_REJECTED
            } else {
                TtsAttemptOutcome.EMPTY_OR_TRANSIENT
            }
        }
    }

    private suspend fun tryUnarySingleTtsModel(
        modelName: String,
        languageCode: String?,
        cleanText: String,
        onPcmChunk: suspend (pcmBytes: ByteArray, mimeType: String) -> Unit
    ): Boolean {
        return try {
            var producedAudio = false
            val model = getTtsModel(modelName, languageCode)
            withTimeout(26_000L) {
                val response = model.generateContent(cleanText)
                response.candidates.firstOrNull()?.content?.parts?.forEach { part ->
                    if (part is InlineDataPart && part.inlineData.isNotEmpty()) {
                        producedAudio = true
                        onPcmChunk(part.inlineData, part.mimeType)
                    }
                }
            }
            producedAudio
        } catch (e: CancellationException) {
            if (e !is TimeoutCancellationException) throw e
            Log.w(TAG, "Unary TTS timed out on $modelName (lang=${languageCode ?: "auto"})")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Unary TTS failed on $modelName (lang=${languageCode ?: "auto"}): ${e.message}", e)
            false
        }
    }

    private fun resolveTtsLanguageCode(
        text: String,
        preferredLanguage: VoiceLanguagePreference,
        detectedLanguage: String
    ): String? {
        if (preferredLanguage.bcp47Code != null) {
            return preferredLanguage.bcp47Code
        }
        val hasEthiopic = text.any { it.code in 0x1200..0x137F }
        val lowerLang = detectedLanguage.lowercase()
        return when {
            hasEthiopic && "tigr" !in lowerLang -> "am"
            "amhar" in lowerLang || "አማርኛ" in detectedLanguage -> "am"
            "arab" in lowerLang || "عرب" in detectedLanguage -> "ar-EG"
            else -> null
        }
    }

    private fun sanitizeTextForSpeech(raw: String): String = raw
        .replace(Regex("""[*_`#>]"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private suspend fun buildVideoStoryboardPrompts(
        enrichedPrompt: String,
        cameraMotion: CameraMotion,
        sceneCount: Int
    ): List<String> {
        val fallback = listOf(
            "$enrichedPrompt, opening wide establishing angle, ${cameraMotion.promptFragment}",
            "$enrichedPrompt, mid-action dynamic angle, shifting atmospheric light, crisp 3D depth",
            "$enrichedPrompt, dramatic hero close-up finale, rich volumetric glow, razor sharp focus"
        ).take(sceneCount)

        return try {
            val instruction = """
                Break this visual video concept into exactly $sceneCount sequential keyframe image prompts (one per line, no numbering, no bullets, 30-50 words each in English).
                Keep the EXACT same subject, 3D/cinematic art style, color palette, and environment across all lines, showing clear motion progression from opening shot to closing climax (${cameraMotion.label}).
                Concept: $enrichedPrompt
            """.trimIndent()
            val raw = runWithFallback(primaryBalancedModel, fallbackLiteModel) { model ->
                model.generateContent(instruction).text.orEmpty()
            }
            val lines = raw.lines()
                .map { it.trim().replace(Regex("""^\d+[.)]\s*"""), "") }
                .filter { it.length > 20 }
                .take(sceneCount)
            if (lines.size >= sceneCount) lines else fallback
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Using deterministic storyboard scene fallback", e)
            fallback
        }
    }

    private suspend fun generateFreeFluxImage(
        rawPrompt: String,
        aspectRatio: String,
        quality: PhotoQuality
    ): StudioImageState {
        return try {
            val highQualityPrompt = enrichPromptForFluxHd(rawPrompt)
            val (width, height) = when (quality) {
                PhotoQuality.ULTRA_HD -> when (aspectRatio) {
                    "16:9" -> 1600 to 900
                    "9:16" -> 900 to 1600
                    "4:3" -> 1440 to 1080
                    else -> 1280 to 1280
                }
                PhotoQuality.STANDARD_HD -> when (aspectRatio) {
                    "16:9" -> 1280 to 720
                    "9:16" -> 720 to 1280
                    "4:3" -> 1024 to 768
                    else -> 1024 to 1024
                }
            }

            val encodedPrompt = URLEncoder.encode(highQualityPrompt.take(850), "UTF-8")
                .replace("+", "%20")

            val seed1 = Random.nextInt(1, 999_999)
            val seed2 = Random.nextInt(1, 999_999)

            val url1 =
                "https://image.pollinations.ai/prompt/$encodedPrompt?width=$width&height=$height&model=flux&enhance=true&nologo=true&seed=$seed1"
            val url2 =
                "https://gen.pollinations.ai/image/$encodedPrompt?width=$width&height=$height&model=flux&nologo=true&seed=$seed2"
            val url3 =
                "https://image.pollinations.ai/prompt/$encodedPrompt?width=$width&height=$height&model=flux&nologo=true&seed=$seed2"

            val bitmap = withTimeout(IMAGE_GEN_TIMEOUT_MS) {
                fetchBitmapFromUrl(url1) ?: fetchBitmapFromUrl(url2) ?: fetchBitmapFromUrl(url3)
            }

            if (bitmap != null) {
                StudioImageState.Success(
                    bitmap = bitmap,
                    usedPrompt = highQualityPrompt,
                    resolutionLabel = "${bitmap.width} × ${bitmap.height} • FLUX HD"
                )
            } else {
                StudioImageState.Error(
                    "ከፍተኛ ጥራት ያለው ፎቶ ማምጣት አልተቻለም። እባክዎ ኢንተርኔትዎን አረጋግጠው እንደገና ይሞክሩ።"
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Free FLUX HD photo generation timed out", e)
            StudioImageState.Error("ከፍተኛ ጥራት ያለው ፎቶ ማመንጨት ጊዜው አልፏል። እባክዎ እንደገና ይሞክሩ።")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Free FLUX HD photo generation failed", e)
            StudioImageState.Error(formatFriendlyAiError(e))
        }
    }

    private suspend fun enrichPromptForFluxHd(rawPrompt: String): String {
        val trimmed = rawPrompt.trim().ifBlank { "Addis Ababa skyline at golden hour" }
        val isAlreadyDetailed = trimmed.none { it.code > 127 } && trimmed.split(Regex("\\s+")).size >= 22
        if (isAlreadyDetailed) return trimmed

        return try {
            val enrichPrompt = """
                Rewrite and enrich this visual idea into one crisp, highly detailed English FLUX / video prompt (45-70 words, single paragraph, no quotes, no preamble):
                - Preserve any 3D CGI / Unreal Engine 5 / Octane / Pixar / isometric style cues if present, or emphasize realistic textures, ray-traced lighting, subsurface scattering, camera lens & depth of field, rich color harmony, and razor-sharp focal clarity.
                Idea: $trimmed
            """.trimIndent()
            val enriched = runWithFallback(primaryBalancedModel, fallbackLiteModel) { model ->
                model.generateContent(enrichPrompt).text.orEmpty().trim()
            }
            enriched.ifBlank { trimmed }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Prompt enrichment fallback used raw prompt", e)
            trimmed
        }
    }

    private suspend fun fetchBitmapFromUrl(url: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "image/*")
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "Pollinations HTTP ${response.code} for $url")
                    return@withContext null
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                if (contentType.isNotEmpty() && !contentType.startsWith("image/")) {
                    Log.w(TAG, "Unexpected content type: $contentType")
                    return@withContext null
                }
                val bytes = response.body?.bytes() ?: return@withContext null
                val options = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                if (decoded != null && (decoded.width < 256 || decoded.height < 256)) {
                    Log.w(TAG, "Rejected undersized image ${decoded.width}x${decoded.height}")
                    return@withContext null
                }
                decoded
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed fetching image from $url", e)
            null
        }
    }

    private suspend fun generateNanoBananaImage(
        prompt: String,
        aspectRatio: String,
        quality: PhotoQuality
    ): StudioImageState {
        return try {
            val mappedRatio = when (aspectRatio) {
                "16:9" -> AspectRatio.LANDSCAPE_16x9
                "9:16" -> AspectRatio.PORTRAIT_9x16
                "4:3" -> AspectRatio.LANDSCAPE_4x3
                else -> AspectRatio.SQUARE_1x1
            }
            val size = if (quality == PhotoQuality.ULTRA_HD) ImageSize.SIZE_2K else ImageSize.SIZE_1K
            val imageModel = Firebase.ai.generativeModel(
                modelName = "gemini-nano-banana-2.1",
                generationConfig = generationConfig {
                    responseModalities = listOf(ResponseModality.IMAGE)
                    imageConfig = ImageConfig.builder()
                        .setAspectRatio(mappedRatio)
                        .setImageSize(size)
                        .build()
                }
            )
            val bitmap = withTimeout(IMAGE_GEN_TIMEOUT_MS) {
                val response = imageModel.generateContent(prompt)
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            }
            if (bitmap != null) {
                StudioImageState.Success(
                    bitmap = bitmap,
                    usedPrompt = prompt,
                    resolutionLabel = "${bitmap.width} × ${bitmap.height} • Nano Banana"
                )
            } else {
                StudioImageState.Error(
                    "ምስሉን ማመንጨት አልተቻለም። እባክዎ ሌላ መግለጫ ይሞክሩ ወይም Free FLUX HD ይምረጡ።"
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Nano Banana image generation timed out", e)
            StudioImageState.Error("የምስል ማመንጨት ጊዜው አልፏል። እባክዎ እንደገና ይሞክሩ።")
        } catch (e: QuotaExceededException) {
            Log.e(TAG, "Nano Banana quota exceeded", e)
            StudioImageState.Error(
                "Nano Banana የ Firebase Blaze ዕቅድ ይፈልጋል። በነጻ ከፍተኛ ጥራት ያለው ፎቶ ለመፍጠር «Free FLUX HD • ነጻ» ን ይምረጡ።"
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Nano Banana image generation failed", e)
            StudioImageState.Error(formatFriendlyAiError(e))
        }
    }

    private suspend fun decodeBitmapFromUri(uriString: String): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val uri = Uri.parse(uriString)
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                val decoded = BitmapFactory.decodeStream(stream) ?: return@withContext null
                val maxSide = maxOf(decoded.width, decoded.height)
                if (maxSide <= MAX_IMAGE_DIM) {
                    decoded
                } else {
                    val scale = MAX_IMAGE_DIM.toFloat() / maxSide.toFloat()
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * scale).toInt().coerceAtLeast(1),
                        (decoded.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode attached image URI: $uriString", e)
            null
        }
    }

    private fun detectMediaPromptSuggestion(
        userMessage: String,
        replyText: String
    ): Pair<String, MediaType>? {
        val combined = "$userMessage $replyText".lowercase()
        val isVideo = listOf("video", "veo", "vio", "vidiyo", "vedio", "ቪዲዮ", "animation", "clip", "reel").any { it in combined }
        val isImage = listOf("photo", "image", "imagen", "foto", "picture", "draw", "ፎቶ", "ምስል", "ስዕል", "prompt").any { it in combined }
        if (!isVideo && !isImage) return null

        val promptRegex = Regex("""Prompt:\s*["“]?([^\n"”]+)["”]?""", RegexOption.IGNORE_CASE)
        val extracted = promptRegex.find(replyText)?.groupValues?.getOrNull(1)?.trim()
            ?: userMessage.trim()
        val mediaType = if (isVideo) MediaType.VIDEO else MediaType.IMAGE
        return extracted to mediaType
    }

    companion object {
        /**
         * Ensures chat history strictly starts with "user", alternates "user"/"model",
         * contains non-blank entries, and ends with "model" so appending the current
         * user turn never violates Gemini startChat alternation rules after failed turns.
         */
        internal fun sanitizeChatHistory(
            history: List<Pair<String, String>>,
            maxTurns: Int = 14
        ): List<Pair<String, String>> {
            if (history.isEmpty() || maxTurns <= 0) return emptyList()

            val normalized = mutableListOf<Pair<String, String>>()
            for ((rawRole, rawText) in history) {
                val trimmed = rawText.trim()
                if (trimmed.isEmpty()) continue
                val role = if (rawRole == "user") "user" else "model"
                if (normalized.isEmpty() && role != "user") {
                    continue
                }
                val last = normalized.lastOrNull()
                if (last != null && last.first == role) {
                    normalized[normalized.lastIndex] = role to trimmed
                } else {
                    normalized.add(role to trimmed)
                }
            }

            if (normalized.lastOrNull()?.first == "user") {
                normalized.removeAt(normalized.lastIndex)
            }

            if (normalized.size <= maxTurns) {
                return normalized
            }

            val sliced = normalized.takeLast(maxTurns).toMutableList()
            while (sliced.isNotEmpty() && sliced.first().first != "user") {
                sliced.removeAt(0)
            }
            if (sliced.lastOrNull()?.first == "user") {
                sliced.removeAt(sliced.lastIndex)
            }
            return sliced
        }

        fun formatFriendlyAiError(e: Exception): String {
            if (e is TimeoutCancellationException) {
                return "ምላሹ ጊዜ ወስዷል። እባክዎ ኢንተርኔትዎን አረጋግጠው እንደገና ይሞክሩ። (Request timed out.)"
            }
            if (e is QuotaExceededException) {
                return "የአገልግሎት ገደብ (Quota) ተሟልቷል። እባክዎ ትንሽ ቆይተው ይሞክሩ። (${e.localizedMessage ?: "Quota exceeded"})"
            }
            val raw = e.localizedMessage.orEmpty()
            val lower = raw.lowercase()
            return when {
                "app check" in lower || "403" in lower ->
                    "የ Firebase App Check ማረጋገጫ አልተሳካም። ($raw)"
                "network" in lower || "unable to resolve host" in lower || "timeout" in lower ->
                    "የኢንተርኔት ግንኙነት ችግር አለ። እባክዎ ግንኙነትዎን ያረጋግጡ። ($raw)"
                else ->
                    "ከ AI አገልግሎት ጋር መገናኘት አልተቻለም። ($raw)"
            }
        }
    }
}
