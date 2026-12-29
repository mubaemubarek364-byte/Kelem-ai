package com.example.ui.viewmodel

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.ai.FirebaseQelemAiRepository
import com.example.data.ai.QelemAiRepository
import com.example.data.audio.VoiceAudioController
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ChatSessionEntity
import com.example.data.local.QelemDatabase
import com.example.data.local.SavedPromptEntity
import com.example.data.local.VideoQuotaManager
import com.example.data.repository.QelemHistoryRepository
import com.example.domain.AssistantMode
import com.example.domain.CameraMotion
import com.example.domain.ImageEngine
import com.example.domain.MediaType
import com.example.domain.PhotoQuality
import com.example.domain.StudioImageState
import com.example.domain.StudioLighting
import com.example.domain.StudioPromptRequest
import com.example.domain.StudioPromptResult
import com.example.domain.StudioStyle
import com.example.domain.StudioVideoState
import com.example.domain.VoiceLanguagePreference
import com.example.domain.VoiceLiveStatus
import com.example.domain.VoiceLiveUiState
import com.example.domain.VoiceTurnResult
import com.example.domain.VoiceTurnStreamEvent
import com.google.firebase.ai.type.InlineData
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.LiveServerContent
import com.google.firebase.ai.type.LiveServerGoAway
import com.google.firebase.ai.type.LiveServerSetupComplete
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.LiveSessionResumptionUpdate
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val TAG = "QelemViewModel"

data class StudioUiState(
    val idea: String = "",
    val mediaType: MediaType = MediaType.IMAGE,
    val imageEngine: ImageEngine = ImageEngine.FREE_FLUX,
    val photoQuality: PhotoQuality = PhotoQuality.ULTRA_HD,
    val style: StudioStyle = StudioStyle.RENDER_3D,
    val lighting: StudioLighting = StudioLighting.GOLDEN_HOUR,
    val aspectRatio: String = "16:9",
    val cameraMotion: CameraMotion = CameraMotion.DRONE_ORBIT,
    val videoDurationSeconds: Int = 10,
    val isCrafting: Boolean = false,
    val result: StudioPromptResult? = null,
    val promptError: String? = null,
    val imageState: StudioImageState = StudioImageState.Idle,
    val videoState: StudioVideoState = StudioVideoState.Idle,
    val remainingFreeVideosToday: Int = VideoQuotaManager.MAX_DAILY_VIDEOS,
    val hasHfToken: Boolean = false,
    val hasPollinationsKey: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class QelemViewModel(
    private val aiRepository: QelemAiRepository,
    private val historyRepository: QelemHistoryRepository,
    private val videoQuotaManager: VideoQuotaManager,
    private val voiceAudioController: VoiceAudioController
) : ViewModel() {

    val sessions: StateFlow<List<ChatSessionEntity>> = historyRepository.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val savedPrompts: StateFlow<List<SavedPromptEntity>> = historyRepository.savedPrompts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _activeSessionId = MutableStateFlow<Long?>(null)
    val activeSessionId: StateFlow<Long?> = _activeSessionId.asStateFlow()

    val messages: StateFlow<List<ChatMessageEntity>> = _activeSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(emptyList())
            else historyRepository.observeMessages(sessionId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedMode = MutableStateFlow(AssistantMode.BALANCED)
    val selectedMode: StateFlow<AssistantMode> = _selectedMode.asStateFlow()

    private val _streamingReply = MutableStateFlow<String?>(null)
    val streamingReply: StateFlow<String?> = _streamingReply.asStateFlow()

    private val _isGeneratingChat = MutableStateFlow(false)
    val isGeneratingChat: StateFlow<Boolean> = _isGeneratingChat.asStateFlow()

    private val _chatError = MutableStateFlow<String?>(null)
    val chatError: StateFlow<String?> = _chatError.asStateFlow()

    private val _pendingImageUri = MutableStateFlow<String?>(null)
    val pendingImageUri: StateFlow<String?> = _pendingImageUri.asStateFlow()

    private val _studioState = MutableStateFlow(
        StudioUiState(
            remainingFreeVideosToday = videoQuotaManager.remainingToday(),
            hasHfToken = videoQuotaManager.getHfToken() != null,
            hasPollinationsKey = videoQuotaManager.getPollinationsKey() != null
        )
    )
    val studioState: StateFlow<StudioUiState> = _studioState.asStateFlow()

    private val _historySearchQuery = MutableStateFlow("")
    val historySearchQuery: StateFlow<String> = _historySearchQuery.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _voiceLiveState = MutableStateFlow(VoiceLiveUiState())
    val voiceLiveState: StateFlow<VoiceLiveUiState> = _voiceLiveState.asStateFlow()

    private val _isChatDictating = MutableStateFlow(false)
    val isChatDictating: StateFlow<Boolean> = _isChatDictating.asStateFlow()

    private val _chatDictationDraft = MutableStateFlow<String?>(null)
    val chatDictationDraft: StateFlow<String?> = _chatDictationDraft.asStateFlow()

    val voiceMicAmplitude: StateFlow<Float> = voiceAudioController.micAmplitude
    val voiceSpeakingAmplitude: StateFlow<Float> = voiceAudioController.speakingAmplitude
    val voiceMicSignalMissing: StateFlow<Boolean> = voiceAudioController.micSignalMissing
    private var activeVoiceJob: Job? = null
    private var liveSessionJob: Job? = null
    private var liveWatchdogJob: Job? = null

    @OptIn(PublicPreviewAPI::class)
    private var liveSession: LiveSession? = null
    private var liveResumptionHandle: String? = null
    private var usingFallbackAutoVad: Boolean = false
    private var liveWebSocketUnavailable: Boolean = false
    private var autoSttFallbackTriedInSession: Boolean = false
    private var sttUnavailableInSession: Boolean = false
    private var consecutiveSttNoMatchCount: Int = 0
    private var consecutiveUnheardTurns: Int = 0
    @Volatile
    private var manualFlushRequestedPending: Boolean = false
    @Volatile
    private var latestLiveUtteranceWav: ByteArray? = null
    @Volatile
    private var pauseLiveAudioStreaming: Boolean = false
    private val pendingLiveUserText = StringBuilder()

    init {
        viewModelScope.launch {
            voiceMicSignalMissing.collect { missing ->
                val live = _voiceLiveState.value
                if (missing &&
                    live.isOpen &&
                    !live.isMuted &&
                    !live.isAutoSttListening &&
                    live.status == VoiceLiveStatus.LISTENING &&
                    !autoSttFallbackTriedInSession &&
                    voiceAudioController.isSpeechRecognitionAvailable()
                ) {
                    autoSttFallbackTriedInSession = true
                    startVoiceAutoSttLoop()
                }
            }
        }
    }

    fun setAssistantMode(mode: AssistantMode) {
        _selectedMode.value = mode
    }

    fun setPendingImageUri(uri: String?) {
        _pendingImageUri.value = uri
    }

    fun clearChatError() {
        _chatError.value = null
    }

    fun startNewChat() {
        _activeSessionId.value = null
        _streamingReply.value = null
        _pendingImageUri.value = null
        _chatError.value = null
    }

    fun selectSession(sessionId: Long) {
        _activeSessionId.value = sessionId
        _streamingReply.value = null
        _chatError.value = null
    }

    fun deleteSession(sessionId: Long) {
        viewModelScope.launch {
            historyRepository.deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                _activeSessionId.value = null
            }
            _snackbarMessage.value = "Chat deleted"
        }
    }

    fun sendMessage(rawText: String) {
        val text = rawText.trim()
        val imageUri = _pendingImageUri.value
        if (text.isEmpty() && imageUri == null) return
        if (_isGeneratingChat.value) return

        val effectiveText = text.ifEmpty { "Analyze this photo please" }

        viewModelScope.launch {
            _isGeneratingChat.value = true
            _chatError.value = null
            _pendingImageUri.value = null

            try {
                val historyPairs = messages.value
                    .filterNot { isUnheardSilenceMessage(it.content) }
                    .map { it.role to it.content }

                val sessionId = _activeSessionId.value ?: run {
                    val title = effectiveText.take(42).let { if (effectiveText.length > 42) "$it…" else it }
                    val createdId = historyRepository.createSession(title = title)
                    _activeSessionId.value = createdId
                    createdId
                }

                historyRepository.addMessage(
                    ChatMessageEntity(
                        sessionId = sessionId,
                        role = "user",
                        content = effectiveText,
                        attachedImageUri = imageUri
                    )
                )

                var finalReply = ""
                var suggestedPrompt: String? = null
                var suggestedType: MediaType? = null

                aiRepository.streamChatReply(
                    userMessage = effectiveText,
                    history = historyPairs,
                    attachedImageUri = imageUri,
                    mode = _selectedMode.value
                ).collect { chunk ->
                    _streamingReply.value = chunk.partialText
                    if (chunk.isComplete) {
                        finalReply = chunk.partialText
                        suggestedPrompt = chunk.suggestedStudioPrompt
                        suggestedType = chunk.suggestedMediaType
                    }
                }

                if (finalReply.isNotBlank()) {
                    historyRepository.addMessage(
                        ChatMessageEntity(
                            sessionId = sessionId,
                            role = "assistant",
                            content = finalReply,
                            studioPromptText = suggestedPrompt,
                            studioMediaType = suggestedType?.name,
                            isSamplePreview = false
                        )
                    )
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat generation timed out", e)
                _chatError.value = FirebaseQelemAiRepository.formatFriendlyAiError(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat generation failed", e)
                _chatError.value = FirebaseQelemAiRepository.formatFriendlyAiError(e)
            } finally {
                _streamingReply.value = null
                _isGeneratingChat.value = false
            }
        }
    }

    fun consumeChatDictationDraft() {
        _chatDictationDraft.value = null
    }

    fun stopChatDictation() {
        if (!_isChatDictating.value) return
        _isChatDictating.value = false
        voiceAudioController.stopRecordingOnly()
    }

    fun toggleChatDictation() {
        if (_isChatDictating.value) {
            stopChatDictation()
            return
        }
        if (_isGeneratingChat.value) return
        if (!voiceAudioController.hasRecordAudioPermission()) {
            _snackbarMessage.value = "የማይክሮፎን ፈቃድ ያስፈልጋል"
            return
        }

        voiceAudioController.stopPlayback()
        _isChatDictating.value = true
        _chatDictationDraft.value = ""

        if (voiceAudioController.isSpeechRecognitionAvailable()) {
            voiceAudioController.startSpeechRecognition(
                languageTag = "am-ET",
                onPartialText = { partial ->
                    if (_isChatDictating.value) {
                        _chatDictationDraft.value = partial
                    }
                },
                onFinalText = { spoken ->
                    _isChatDictating.value = false
                    _chatDictationDraft.value = ""
                    sendMessage(spoken)
                },
                onSilenceOrNoMatch = {
                    val leftover = _chatDictationDraft.value?.trim().orEmpty()
                    _isChatDictating.value = false
                    if (leftover.isNotEmpty()) {
                        _chatDictationDraft.value = ""
                        sendMessage(leftover)
                    } else {
                        _snackbarMessage.value = "ድምፅ አልተሰማም — እንደገና ይሞክሩ ወይም በቀጥታ ይጻፉ"
                    }
                },
                onFatalError = { errorMsg ->
                    _isChatDictating.value = false
                    _snackbarMessage.value = errorMsg
                }
            )
        } else {
            // Direct Gemini audio capture & reply inside Chat when system SpeechRecognizer is absent
            voiceAudioController.startRecording(
                scope = viewModelScope,
                onAutoFinished = { wavBytes ->
                    _isChatDictating.value = false
                    if (wavBytes != null) {
                        submitChatVoiceAudio(wavBytes)
                    } else {
                        _snackbarMessage.value = "ድምፅ አልተሰማም — ማይክዎን ያረጋግጡ"
                    }
                },
                onStartFailed = { reason ->
                    _isChatDictating.value = false
                    _snackbarMessage.value = reason
                }
            )
        }
    }

    private fun submitChatVoiceAudio(wavBytes: ByteArray) {
        if (_isGeneratingChat.value) return
        viewModelScope.launch {
            _isGeneratingChat.value = true
            _chatError.value = null
            try {
                val historyPairs = messages.value.map { it.role to it.content }
                val result = aiRepository.processVoiceTurn(
                    wavBytes = wavBytes,
                    spokenTextFallback = null,
                    history = historyPairs,
                    mode = _selectedMode.value,
                    preferredLanguage = VoiceLanguagePreference.AUTO
                )
                val sessionId = _activeSessionId.value ?: run {
                    val title = result.userTranscript.take(42).let {
                        if (result.userTranscript.length > 42) "$it…" else it
                    }
                    val createdId = historyRepository.createSession(title = "🎙 $title")
                    _activeSessionId.value = createdId
                    createdId
                }
                historyRepository.addMessage(
                    ChatMessageEntity(
                        sessionId = sessionId,
                        role = "user",
                        content = result.userTranscript
                    )
                )
                historyRepository.addMessage(
                    ChatMessageEntity(
                        sessionId = sessionId,
                        role = "assistant",
                        content = result.assistantReply
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat voice capture failed", e)
                _chatError.value = FirebaseQelemAiRepository.formatFriendlyAiError(e)
            } finally {
                _isGeneratingChat.value = false
            }
        }
    }

    fun updateStudioIdea(idea: String) {
        _studioState.update { it.copy(idea = idea, result = null, promptError = null) }
    }

    fun setStudioMediaType(mediaType: MediaType) {
        _studioState.update { it.copy(mediaType = mediaType, promptError = null) }
    }

    fun setImageEngine(engine: ImageEngine) {
        _studioState.update { it.copy(imageEngine = engine) }
    }

    fun setPhotoQuality(quality: PhotoQuality) {
        _studioState.update { it.copy(photoQuality = quality) }
    }

    fun setStudioStyle(style: StudioStyle) {
        _studioState.update { it.copy(style = style) }
    }

    fun setStudioLighting(lighting: StudioLighting) {
        _studioState.update { it.copy(lighting = lighting) }
    }

    fun setStudioAspectRatio(ratio: String) {
        _studioState.update { it.copy(aspectRatio = ratio) }
    }

    fun setStudioCameraMotion(motion: CameraMotion) {
        _studioState.update { it.copy(cameraMotion = motion) }
    }

    fun setVideoDurationSeconds(seconds: Int) {
        _studioState.update { it.copy(videoDurationSeconds = seconds) }
    }

    fun craftStudioPrompt() {
        val current = _studioState.value
        if (current.isCrafting) return
        viewModelScope.launch {
            _studioState.update { it.copy(isCrafting = true, promptError = null) }
            try {
                val result = aiRepository.craftMediaPrompt(
                    StudioPromptRequest(
                        userIdea = current.idea,
                        mediaType = current.mediaType,
                        style = current.style,
                        lighting = current.lighting,
                        aspectRatio = current.aspectRatio,
                        cameraMotion = current.cameraMotion,
                        videoDurationSeconds = current.videoDurationSeconds
                    )
                )
                _studioState.update { it.copy(isCrafting = false, result = result) }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Studio prompt crafting timed out", e)
                _studioState.update {
                    it.copy(
                        isCrafting = false,
                        promptError = FirebaseQelemAiRepository.formatFriendlyAiError(e)
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Studio prompt crafting failed", e)
                _studioState.update {
                    it.copy(
                        isCrafting = false,
                        promptError = FirebaseQelemAiRepository.formatFriendlyAiError(e)
                    )
                }
            }
        }
    }

    fun generateStudioImage() {
        val current = _studioState.value
        if (current.mediaType != MediaType.IMAGE) return
        if (current.imageState is StudioImageState.Loading) return

        val promptToRender = current.result?.craftedPrompt
            ?: buildCombinedIdeaPrompt(current)

        viewModelScope.launch {
            aiRepository.generateStudioImage(
                prompt = promptToRender,
                aspectRatio = current.aspectRatio,
                engine = current.imageEngine,
                quality = current.photoQuality
            ).collect { state ->
                _studioState.update { it.copy(imageState = state) }
            }
        }
    }

    fun generateStudioVideo() {
        val current = _studioState.value
        if (current.mediaType != MediaType.VIDEO) return
        if (current.videoState is StudioVideoState.Loading) return

        val remaining = videoQuotaManager.remainingToday()
        _studioState.update { it.copy(remainingFreeVideosToday = remaining) }
        if (remaining <= 0) {
            _studioState.update {
                it.copy(
                    videoState = StudioVideoState.Error(
                        "የዛሬው የ 4 ነጻ ቪዲዮ ገደብ ተሟልቷል። ነገ እንደገና 4 ነጻ ቪዲዮዎችን ማመንጨት ይችላሉ። (Daily free limit of 4 videos reached.)"
                    )
                )
            }
            return
        }

        val promptToRender = current.result?.craftedPrompt
            ?: buildCombinedIdeaPrompt(current)
        val duration = current.videoDurationSeconds.coerceIn(4, VideoQuotaManager.MAX_VIDEO_DURATION_SECONDS)

        viewModelScope.launch {
            aiRepository.generateStudioVideo(
                prompt = promptToRender,
                aspectRatio = current.aspectRatio,
                durationSeconds = duration,
                cameraMotion = current.cameraMotion,
                hfToken = videoQuotaManager.getHfToken(),
                pollinationsKey = videoQuotaManager.getPollinationsKey()
            ).collect { state ->
                if (state is StudioVideoState.Success) {
                    val left = videoQuotaManager.recordSuccessfulGeneration()
                    _studioState.update {
                        it.copy(
                            videoState = state,
                            remainingFreeVideosToday = left
                        )
                    }
                } else {
                    _studioState.update { it.copy(videoState = state) }
                }
            }
        }
    }

    fun saveVideoKeys(pollinationsKey: String?, hfToken: String?) {
        if (pollinationsKey != null) {
            videoQuotaManager.savePollinationsKey(pollinationsKey)
        }
        if (hfToken != null) {
            videoQuotaManager.saveHfToken(hfToken)
        }
        val hasPollinations = videoQuotaManager.getPollinationsKey() != null
        val hasHf = videoQuotaManager.getHfToken() != null
        _studioState.update {
            it.copy(
                hasPollinationsKey = hasPollinations,
                hasHfToken = hasHf
            )
        }
        _snackbarMessage.value = if (hasPollinations || hasHf) {
            "የቪዲዮ ቁልፍ ተቀምጧል! • Video key saved"
        } else {
            "የቪዲዮ ቁልፎች ተወግደዋል • Video keys cleared"
        }
    }

    private fun buildCombinedIdeaPrompt(state: StudioUiState): String {
        val idea = state.idea.trim().ifBlank { "Addis Ababa skyline at golden hour" }
        return if (state.mediaType == MediaType.VIDEO) {
            "$idea, ${state.style.promptFragment}, ${state.lighting.promptFragment}, ${state.cameraMotion.promptFragment}"
        } else {
            "$idea, ${state.style.promptFragment}, ${state.lighting.promptFragment}"
        }
    }

    fun saveImageToGallery(context: Context, bitmap: Bitmap) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Images.Media.DISPLAY_NAME, "Qelem_${System.currentTimeMillis()}.png")
                            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Qelem")
                        }
                        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) {
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                            true
                        } else {
                            false
                        }
                    } else {
                        val file = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Qelem_${System.currentTimeMillis()}.png")
                        FileOutputStream(file).use { out ->
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                        true
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed saving image", e)
                    false
                }
            }
            _snackbarMessage.value = if (saved) {
                "ፎቶው ተቀምጧል! • Photo saved"
            } else {
                "ፎቶውን ማስቀመጥ አልተቻለም"
            }
        }
    }

    fun shareGeneratedImage(context: Context, bitmap: Bitmap) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    val dir = File(context.cacheDir, "images").apply { mkdirs() }
                    val file = File(dir, "qelem_share_${System.currentTimeMillis()}.png")
                    FileOutputStream(file).use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed preparing image for share", e)
                    null
                }
            }
            if (uri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share Qelem Photo"))
            } else {
                _snackbarMessage.value = "ማጋራት አልተቻለም"
            }
        }
    }

    fun saveVideoToGallery(context: Context, videoFile: File) {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    if (!videoFile.exists()) return@withContext false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Video.Media.DISPLAY_NAME, "Qelem_Video_${System.currentTimeMillis()}.mp4")
                            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Qelem")
                            put(MediaStore.Video.Media.IS_PENDING, 1)
                        }
                        val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                        if (uri != null) {
                            context.contentResolver.openOutputStream(uri)?.use { out ->
                                videoFile.inputStream().use { input ->
                                    input.copyTo(out)
                                }
                            }
                            values.clear()
                            values.put(MediaStore.Video.Media.IS_PENDING, 0)
                            context.contentResolver.update(uri, values, null, null)
                            true
                        } else {
                            false
                        }
                    } else {
                        val moviesDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)?.apply { mkdirs() }
                            ?: return@withContext false
                        val dest = File(moviesDir, "Qelem_Video_${System.currentTimeMillis()}.mp4")
                        videoFile.inputStream().use { input ->
                            FileOutputStream(dest).use { out ->
                                input.copyTo(out)
                            }
                        }
                        true
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Failed saving video", e)
                    false
                }
            }
            _snackbarMessage.value = if (saved) {
                "ቪዲዮው ተቀምጧል! • Video saved to Movies/Qelem"
            } else {
                "ቪዲዮውን ማስቀመጥ አልተቻለም"
            }
        }
    }

    fun shareGeneratedVideo(context: Context, videoFile: File) {
        viewModelScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    if (!videoFile.exists()) return@withContext null
                    val dir = File(context.cacheDir, "videos").apply { mkdirs() }
                    val targetFile = if (videoFile.parentFile?.absolutePath == dir.absolutePath) {
                        videoFile
                    } else {
                        File(dir, "qelem_share_${System.currentTimeMillis()}.mp4").also { dest ->
                            videoFile.copyTo(dest, overwrite = true)
                        }
                    }
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", targetFile)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed preparing video for share", e)
                    null
                }
            }
            if (uri != null) {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(shareIntent, "Share Qelem Video"))
            } else {
                _snackbarMessage.value = "ቪዲዮውን ማጋራት አልተቻለም"
            }
        }
    }

    fun saveCurrentStudioPrompt() {
        val current = _studioState.value
        val result = current.result ?: return
        viewModelScope.launch {
            historyRepository.savePrompt(
                SavedPromptEntity(
                    mediaType = current.mediaType.name,
                    userIdea = current.idea.ifBlank { result.breakdownTitle },
                    craftedPrompt = result.craftedPrompt,
                    styleLabel = current.style.label,
                    lightingLabel = current.lighting.label,
                    aspectRatio = current.aspectRatio,
                    cameraMotion = current.cameraMotion.label
                )
            )
            _snackbarMessage.value = "Prompt saved to History"
        }
    }

    fun deleteSavedPrompt(promptId: Long) {
        viewModelScope.launch {
            historyRepository.deleteSavedPrompt(promptId)
            _snackbarMessage.value = "Prompt removed"
        }
    }

    fun prefillStudioFromChat(
        promptText: String,
        mediaType: MediaType,
        autoGenerateMedia: Boolean = false
    ) {
        val remaining = videoQuotaManager.remainingToday()
        _studioState.update {
            it.copy(
                idea = promptText,
                mediaType = mediaType,
                result = StudioPromptResult(
                    craftedPrompt = promptText,
                    breakdownTitle = "${mediaType.modelHint} • From Chat",
                    guidanceNote = if (mediaType == MediaType.VIDEO) {
                        "Imported from your chat with Qelem. Tap Generate Free Video below or customize camera and duration."
                    } else {
                        "Imported from your chat with Qelem. Tap Generate HD Photo below or customize style and lighting."
                    }
                ),
                promptError = null,
                imageState = StudioImageState.Idle,
                videoState = StudioVideoState.Idle,
                remainingFreeVideosToday = remaining
            )
        }
        if (autoGenerateMedia) {
            if (mediaType == MediaType.IMAGE) {
                generateStudioImage()
            } else if (mediaType == MediaType.VIDEO && remaining > 0) {
                generateStudioVideo()
            }
        }
    }

    fun updateHistorySearch(query: String) {
        _historySearchQuery.value = query
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    // --- Voice Live (Real-time Gemini Live API + Seamless Hands-Free Auto-VAD Fallback) ---

    fun openVoiceLive() {
        stopChatDictation()
        autoSttFallbackTriedInSession = false
        val hasMic = voiceAudioController.hasRecordAudioPermission()
        _voiceLiveState.update {
            it.copy(
                isOpen = true,
                status = if (hasMic) {
                    if (liveWebSocketUnavailable) VoiceLiveStatus.LISTENING else VoiceLiveStatus.CONNECTING
                } else {
                    VoiceLiveStatus.IDLE
                },
                isAutoSttListening = false,
                livePartialTranscript = "",
                voiceCaptureNotice = null,
                errorMessage = null,
                isNativeRealtimeConnected = false
            )
        }
        if (hasMic) {
            startLiveVoiceSession()
        }
    }

    @OptIn(PublicPreviewAPI::class)
    fun closeVoiceLive() {
        liveWatchdogJob?.cancel()
        liveWatchdogJob = null
        liveSessionJob?.cancel()
        liveSessionJob = null
        activeVoiceJob?.cancel()
        activeVoiceJob = null
        pauseLiveAudioStreaming = false
        usingFallbackAutoVad = false
        autoSttFallbackTriedInSession = false
        sttUnavailableInSession = false
        consecutiveSttNoMatchCount = 0
        consecutiveUnheardTurns = 0
        manualFlushRequestedPending = false
        latestLiveUtteranceWav = null
        liveResumptionHandle = null
        pendingLiveUserText.clear()
        val sessionToClose = liveSession
        liveSession = null
        voiceAudioController.stopRecordingOnly()
        voiceAudioController.stopPlayback()
        if (sessionToClose != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    sessionToClose.close()
                } catch (_: Exception) {
                }
            }
        }
        _voiceLiveState.update {
            it.copy(
                isOpen = false,
                status = VoiceLiveStatus.IDLE,
                isNativeRealtimeConnected = false,
                isAutoSttListening = false,
                livePartialTranscript = "",
                voiceCaptureNotice = null,
                errorMessage = null
            )
        }
    }

    @OptIn(PublicPreviewAPI::class)
    fun startLiveVoiceSession() {
        if (!_voiceLiveState.value.isOpen) return
        if (!voiceAudioController.hasRecordAudioPermission()) {
            _voiceLiveState.update { it.copy(status = VoiceLiveStatus.IDLE) }
            return
        }

        liveWatchdogJob?.cancel()
        liveWatchdogJob = null
        liveSessionJob?.cancel()
        activeVoiceJob?.cancel()
        activeVoiceJob = null
        pauseLiveAudioStreaming = false
        manualFlushRequestedPending = false
        consecutiveUnheardTurns = 0
        latestLiveUtteranceWav = null
        pendingLiveUserText.clear()
        voiceAudioController.stopRecordingOnly()
        voiceAudioController.interruptPlaybackNow()
        val oldSession = liveSession
        liveSession = null
        if (oldSession != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    oldSession.close()
                } catch (_: Exception) {
                }
            }
        }

        if (liveWebSocketUnavailable) {
            usingFallbackAutoVad = true
            startAutoVadListeningLoop()
            return
        }

        _voiceLiveState.update {
            it.copy(
                status = VoiceLiveStatus.CONNECTING,
                errorMessage = null,
                isNativeRealtimeConnected = false
            )
        }

        liveSessionJob = viewModelScope.launch(Dispatchers.IO) {
            val preferredLang = _voiceLiveState.value.preferredLanguage
            try {
                val session = aiRepository.openLiveVoiceSession(
                    preferredLanguage = preferredLang,
                    resumptionHandle = liveResumptionHandle
                )
                if (!isActive || !_voiceLiveState.value.isOpen) {
                    try {
                        session.close()
                    } catch (_: Exception) {
                    }
                    return@launch
                }
                liveSession = session
                usingFallbackAutoVad = false
                _voiceLiveState.update {
                    it.copy(
                        status = VoiceLiveStatus.LISTENING,
                        isNativeRealtimeConnected = true,
                        errorMessage = null
                    )
                }

                // Continuously stream 16kHz mono PCM to Gemini Live (paused automatically while sending typed prompt)
                var sendErrorStreak = 0
                val userTurnBuf = StringBuilder()
                val modelTurnBuf = StringBuilder()
                var turnHadAudio = false
                var turnModelResponded = false
                var receivedAnyServerTurn = false

                voiceAudioController.startLivePcmStreaming(
                    scope = this,
                    isMutedProvider = { _voiceLiveState.value.isMuted },
                    isPausedProvider = { pauseLiveAudioStreaming || _voiceLiveState.value.status == VoiceLiveStatus.THINKING },
                    onPcmChunk = { pcmBytes ->
                        try {
                            if (!session.isClosed()) {
                                session.sendAudioRealtime(
                                    InlineData(pcmBytes, "audio/pcm;rate=16000")
                                )
                                sendErrorStreak = 0
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            sendErrorStreak++
                            Log.w(TAG, "Live PCM send failed ($sendErrorStreak)", e)
                            if (sendErrorStreak >= 3 && liveSession === session && _voiceLiveState.value.isOpen) {
                                withContext(Dispatchers.Main) {
                                    switchFromStalledLiveToFallback(
                                        stalledSession = session,
                                        spokenTextFallback = null
                                    )
                                }
                            }
                        }
                    },
                    onLocalUtteranceEnded = { capturedWav ->
                        latestLiveUtteranceWav = capturedWav
                        val flushBudget = if (manualFlushRequestedPending) 750L else 1_100L
                        manualFlushRequestedPending = false
                        if (!turnModelResponded &&
                            !pauseLiveAudioStreaming &&
                            liveSession === session &&
                            _voiceLiveState.value.isOpen &&
                            _voiceLiveState.value.status == VoiceLiveStatus.LISTENING
                        ) {
                            scheduleLiveResponseWatchdog(
                                session = session,
                                timeoutMs = flushBudget,
                                fallbackWavProvider = { latestLiveUtteranceWav ?: capturedWav },
                                fallbackQueryProvider = {
                                    pendingLiveUserText.toString().trim()
                                        .ifBlank { userTurnBuf.toString().trim() }
                                        .ifBlank { null }
                                }
                            )
                        }
                    },
                    onStartFailed = { reason ->
                        if (voiceAudioController.isSpeechRecognitionAvailable() && !autoSttFallbackTriedInSession) {
                            autoSttFallbackTriedInSession = true
                            startVoiceAutoSttLoop()
                        } else {
                            _voiceLiveState.update {
                                it.copy(
                                    status = VoiceLiveStatus.ERROR,
                                    errorMessage = reason
                                )
                            }
                        }
                    }
                )

                session.receive().collect { message ->
                    if (!isActive || !_voiceLiveState.value.isOpen) return@collect

                    when (message) {
                        is LiveServerSetupComplete -> {
                            _voiceLiveState.update {
                                it.copy(
                                    status = VoiceLiveStatus.LISTENING,
                                    isNativeRealtimeConnected = true
                                )
                            }
                        }

                        is LiveSessionResumptionUpdate -> {
                            if (message.resumable == true && !message.newHandle.isNullOrBlank()) {
                                liveResumptionHandle = message.newHandle
                            }
                        }

                        is LiveServerGoAway -> {
                            Log.i(TAG, "Live session going away soon; will resume cleanly")
                        }

                        is LiveServerContent -> {
                            receivedAnyServerTurn = true
                            message.inputTranscription?.text?.takeIf { it.isNotEmpty() }?.let { piece ->
                                userTurnBuf.append(piece)
                                val displayUser = userTurnBuf.toString().trim()
                                _voiceLiveState.update { state ->
                                    state.copy(
                                        lastUserTranscript = displayUser,
                                        detectedLanguage = inferDisplayLanguage(displayUser, state.preferredLanguage)
                                    )
                                }
                                if (modelTurnBuf.isEmpty() && !turnHadAudio && !turnModelResponded && displayUser.isNotEmpty()) {
                                    scheduleLiveResponseWatchdog(
                                        session = session,
                                        timeoutMs = 2_400L,
                                        fallbackWavProvider = { latestLiveUtteranceWav },
                                        fallbackQueryProvider = {
                                            pendingLiveUserText.toString().trim()
                                                .ifBlank { userTurnBuf.toString().trim() }
                                                .ifBlank { null }
                                        }
                                    )
                                }
                            }

                            message.outputTranscription?.text?.takeIf { it.isNotEmpty() }?.let { piece ->
                                turnModelResponded = true
                                modelTurnBuf.append(piece)
                                val displayReply = modelTurnBuf.toString().trim()
                                _voiceLiveState.update { state ->
                                    state.copy(
                                        lastAssistantReply = displayReply,
                                        detectedLanguage = inferDisplayLanguage(displayReply, state.preferredLanguage)
                                    )
                                }
                                if (!turnHadAudio) {
                                    scheduleLiveResponseWatchdog(
                                        session = session,
                                        timeoutMs = 5_500L,
                                        fallbackWavProvider = { latestLiveUtteranceWav },
                                        fallbackQueryProvider = {
                                            pendingLiveUserText.toString().trim()
                                                .ifBlank { userTurnBuf.toString().trim() }
                                                .ifBlank { null }
                                        }
                                    )
                                }
                            }

                            message.content?.parts?.forEach { part ->
                                if (part is InlineDataPart && part.inlineData.isNotEmpty()) {
                                    turnModelResponded = true
                                    liveWatchdogJob?.cancel()
                                    liveWatchdogJob = null
                                    turnHadAudio = true
                                    if (_voiceLiveState.value.status != VoiceLiveStatus.SPEAKING) {
                                        _voiceLiveState.update { it.copy(status = VoiceLiveStatus.SPEAKING) }
                                    }
                                    if (!_voiceLiveState.value.isSpeakerMuted) {
                                        voiceAudioController.writePcmAudioChunk(part.inlineData, part.mimeType)
                                    }
                                } else if (part is TextPart && part.text.isNotBlank() && modelTurnBuf.isEmpty()) {
                                    turnModelResponded = true
                                    liveWatchdogJob?.cancel()
                                    liveWatchdogJob = null
                                    modelTurnBuf.append(part.text)
                                    val displayReply = modelTurnBuf.toString().trim()
                                    _voiceLiveState.update { state ->
                                        state.copy(
                                            lastAssistantReply = displayReply,
                                            detectedLanguage = inferDisplayLanguage(displayReply, state.preferredLanguage)
                                        )
                                    }
                                }
                            }

                            if (message.interrupted) {
                                liveWatchdogJob?.cancel()
                                liveWatchdogJob = null
                                pauseLiveAudioStreaming = false
                                voiceAudioController.interruptPlaybackNow()
                                modelTurnBuf.clear()
                                userTurnBuf.clear()
                                turnHadAudio = false
                                turnModelResponded = false
                                _voiceLiveState.update { it.copy(status = VoiceLiveStatus.LISTENING) }
                            }

                            if (message.turnComplete) {
                                liveWatchdogJob?.cancel()
                                liveWatchdogJob = null
                                pauseLiveAudioStreaming = false
                                val userText = (pendingLiveUserText.toString().takeIf { it.isNotBlank() }
                                    ?: userTurnBuf.toString()).trim()
                                val replyText = modelTurnBuf.toString().trim()
                                val hadNativeAudio = turnHadAudio
                                val savedWav = latestLiveUtteranceWav
                                latestLiveUtteranceWav = null
                                pendingLiveUserText.clear()
                                userTurnBuf.clear()
                                modelTurnBuf.clear()
                                turnHadAudio = false
                                turnModelResponded = false

                                if (!hadNativeAudio && replyText.isBlank()) {
                                    if ((savedWav != null && savedWav.isNotEmpty()) || userText.isNotBlank()) {
                                        switchFromStalledLiveToFallback(
                                            stalledSession = session,
                                            spokenWavFallback = savedWav,
                                            spokenTextFallback = userText.ifBlank { null }
                                        )
                                        return@collect
                                    }
                                }

                                if (userText.isNotBlank() || replyText.isNotBlank()) {
                                    persistVoiceTurnToHistory(
                                        userText = userText.ifBlank { "🎙 የድምጽ ውይይት" },
                                        assistantReply = replyText.ifBlank { "🔊 (የድምጽ ምላሽ)" }
                                    )
                                }

                                if (!_voiceLiveState.value.isSpeakerMuted && _voiceLiveState.value.isOpen) {
                                    if (hadNativeAudio) {
                                        voiceAudioController.drainLiveTurnPlayback()
                                    } else if (replyText.isNotBlank()) {
                                        // Never revert to text-only when Live emits a text turn without PCM audio
                                        _voiceLiveState.update { it.copy(status = VoiceLiveStatus.SPEAKING) }
                                        val langPref = _voiceLiveState.value.preferredLanguage
                                        val detectedLang = _voiceLiveState.value.detectedLanguage
                                        var spoken = aiRepository.streamTtsAudio(
                                            text = replyText,
                                            preferredLanguage = langPref,
                                            detectedLanguage = detectedLang,
                                            onPcmChunk = { pcmBytes, mimeType ->
                                                voiceAudioController.writePcmAudioChunk(pcmBytes, mimeType)
                                            }
                                        )
                                        if (!spoken && _voiceLiveState.value.isOpen && !_voiceLiveState.value.isSpeakerMuted) {
                                            delay(300)
                                            spoken = aiRepository.streamTtsAudio(
                                                text = replyText,
                                                preferredLanguage = langPref,
                                                detectedLanguage = detectedLang,
                                                onPcmChunk = { pcmBytes, mimeType ->
                                                    voiceAudioController.writePcmAudioChunk(pcmBytes, mimeType)
                                                }
                                            )
                                        }
                                        if (spoken) {
                                            voiceAudioController.drainLiveTurnPlayback()
                                        } else {
                                            voiceAudioController.speakWithDeviceTtsIfLanguageSupported(
                                                text = replyText,
                                                languageName = detectedLang
                                            )
                                        }
                                    }
                                }

                                if (_voiceLiveState.value.isOpen) {
                                    _voiceLiveState.update { it.copy(status = VoiceLiveStatus.LISTENING) }
                                }
                            }
                        }
                    }
                }

                // Stream ended cleanly -> resume if it had active turns, otherwise switch to Auto-VAD
                if (isActive && _voiceLiveState.value.isOpen && liveSession === session) {
                    if (receivedAnyServerTurn) {
                        viewModelScope.launch {
                            delay(250)
                            if (_voiceLiveState.value.isOpen) {
                                startLiveVoiceSession()
                            }
                        }
                    } else {
                        liveWebSocketUnavailable = true
                        usingFallbackAutoVad = true
                        _voiceLiveState.update { it.copy(isNativeRealtimeConnected = false) }
                        startAutoVadListeningLoop()
                    }
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Gemini Live handshake timed out; switching immediately to continuous Auto-VAD loop")
                if (_voiceLiveState.value.isOpen) {
                    liveWebSocketUnavailable = true
                    usingFallbackAutoVad = true
                    _voiceLiveState.update {
                        it.copy(
                            isNativeRealtimeConnected = false,
                            errorMessage = null
                        )
                    }
                    startAutoVadListeningLoop()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Gemini Live native stream failed; switching immediately to continuous hands-free loop", e)
                val msg = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
                if ("app check" in msg || "403" in msg) {
                    _voiceLiveState.update {
                        it.copy(
                            status = VoiceLiveStatus.ERROR,
                            isNativeRealtimeConnected = false,
                            errorMessage = FirebaseQelemAiRepository.formatFriendlyAiError(e)
                        )
                    }
                } else if (_voiceLiveState.value.isOpen) {
                    // Cache unavailable WebSocket so subsequent launches open in 0ms without spinning
                    liveWebSocketUnavailable = true
                    usingFallbackAutoVad = true
                    _voiceLiveState.update {
                        it.copy(
                            isNativeRealtimeConnected = false,
                            errorMessage = null
                        )
                    }
                    startAutoVadListeningLoop()
                }
            }
        }
    }

    private fun startAutoVadListeningLoop(initialNotice: String? = null) {
        if (!_voiceLiveState.value.isOpen || _voiceLiveState.value.isMuted) {
            _voiceLiveState.update { it.copy(status = VoiceLiveStatus.IDLE, isAutoSttListening = false) }
            return
        }
        activeVoiceJob?.cancel()
        voiceAudioController.stopPlayback()
        _voiceLiveState.update {
            it.copy(
                status = VoiceLiveStatus.LISTENING,
                isAutoSttListening = false,
                livePartialTranscript = "",
                voiceCaptureNotice = initialNotice,
                errorMessage = null
            )
        }
        voiceAudioController.startRecording(
            scope = viewModelScope,
            continuousIdle = true,
            onAutoFinished = { wavBytes ->
                val wasManualFlush = manualFlushRequestedPending
                manualFlushRequestedPending = false
                if (_voiceLiveState.value.isOpen &&
                    _voiceLiveState.value.status == VoiceLiveStatus.LISTENING &&
                    !_voiceLiveState.value.isAutoSttListening
                ) {
                    if (wavBytes != null) {
                        runFallbackVoiceTurn(wavBytes = wavBytes, spokenTextFallback = null)
                    } else if (!_voiceLiveState.value.isMuted) {
                        val notice = if (wasManualFlush) {
                            "ማይኩ ድምፅ አልላከም — ጮክ ብለው ይናገሩ ወይም ከታች በኪቦርድ ይጻፉ"
                        } else null
                        // Seamlessly maintain always-on listening
                        startAutoVadListeningLoop(initialNotice = notice)
                    }
                }
            },
            onStartFailed = { reason ->
                if (voiceAudioController.isSpeechRecognitionAvailable() && !autoSttFallbackTriedInSession) {
                    autoSttFallbackTriedInSession = true
                    startVoiceAutoSttLoop()
                } else {
                    _voiceLiveState.update {
                        it.copy(
                            status = VoiceLiveStatus.ERROR,
                            errorMessage = reason
                        )
                    }
                }
            }
        )
    }

    @OptIn(PublicPreviewAPI::class)
    private fun startVoiceAutoSttLoop() {
        if (!_voiceLiveState.value.isOpen || _voiceLiveState.value.isMuted) {
            _voiceLiveState.update { it.copy(status = VoiceLiveStatus.IDLE, isAutoSttListening = false) }
            return
        }
        liveWatchdogJob?.cancel()
        liveWatchdogJob = null
        liveSessionJob?.cancel()
        liveSessionJob = null
        activeVoiceJob?.cancel()
        activeVoiceJob = null
        pauseLiveAudioStreaming = false
        usingFallbackAutoVad = true
        val oldSession = liveSession
        liveSession = null
        if (oldSession != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    oldSession.close()
                } catch (_: Exception) {
                }
            }
        }
        voiceAudioController.stopRecordingOnly()
        voiceAudioController.stopPlayback()

        if (!voiceAudioController.isSpeechRecognitionAvailable()) {
            _voiceLiveState.update {
                it.copy(
                    isAutoSttListening = false,
                    livePartialTranscript = "",
                    voiceCaptureNotice = "የስልኩ የድምፅ-ወደ-ጽሑፍ አገልግሎት በዚህ Emulator ላይ አልተጫነም፤ ቀጥታ ድምፅ ወይም ኪቦርድ ይጠቀሙ።"
                )
            }
            startAutoVadListeningLoop()
            return
        }

        val sttTag = _voiceLiveState.value.preferredLanguage.bcp47Code
        val sttStartedAtMs = System.currentTimeMillis()
        _voiceLiveState.update {
            it.copy(
                status = VoiceLiveStatus.LISTENING,
                isNativeRealtimeConnected = false,
                isAutoSttListening = true,
                livePartialTranscript = "",
                voiceCaptureNotice = null,
                errorMessage = null
            )
        }
        voiceAudioController.startSpeechRecognition(
            languageTag = sttTag,
            onPartialText = { partial ->
                consecutiveSttNoMatchCount = 0
                _voiceLiveState.update { state ->
                    state.copy(
                        livePartialTranscript = partial,
                        lastUserTranscript = partial,
                        detectedLanguage = inferDisplayLanguage(partial, state.preferredLanguage)
                    )
                }
            },
            onFinalText = { spoken ->
                consecutiveSttNoMatchCount = 0
                _voiceLiveState.update {
                    it.copy(
                        livePartialTranscript = "",
                        lastUserTranscript = spoken
                    )
                }
                if (_voiceLiveState.value.isOpen) {
                    runFallbackVoiceTurn(wavBytes = null, spokenTextFallback = spoken)
                }
            },
            onSilenceOrNoMatch = {
                val live = _voiceLiveState.value
                if (live.isOpen && !live.isMuted && live.isAutoSttListening && live.status == VoiceLiveStatus.LISTENING) {
                    val leftover = live.livePartialTranscript.trim()
                    if (leftover.isNotEmpty()) {
                        consecutiveSttNoMatchCount = 0
                        _voiceLiveState.update { it.copy(livePartialTranscript = "") }
                        runFallbackVoiceTurn(wavBytes = null, spokenTextFallback = leftover)
                    } else {
                        consecutiveSttNoMatchCount++
                        if (consecutiveSttNoMatchCount >= 2 || (System.currentTimeMillis() - sttStartedAtMs) < 700L) {
                            consecutiveSttNoMatchCount = 0
                            // Hand cleanly back to Gemini Direct Audio Auto-VAD so unsupported STT locales never spin forever
                            startAutoVadListeningLoop(
                                initialNotice = "በቀጥታ የድምፅ መቀበያ ላይ ነው — ይናገሩ ወይም ከታች ይጻፉ"
                            )
                        } else {
                            startVoiceAutoSttLoop()
                        }
                    }
                }
            },
            onFatalError = { errorMsg ->
                consecutiveSttNoMatchCount = 0
                val isServerDisconnected = errorMsg.contains("ኮድ 11") ||
                    errorMsg.contains("ኮድ 2") ||
                    errorMsg.contains("ኮድ 1") ||
                    errorMsg.contains("ኮድ 12")
                if (isServerDisconnected) {
                    sttUnavailableInSession = true
                }
                val live = _voiceLiveState.value
                _voiceLiveState.update {
                    it.copy(
                        isAutoSttListening = false,
                        livePartialTranscript = ""
                    )
                }
                if (live.isOpen && !live.isMuted && voiceAudioController.hasRecordAudioPermission()) {
                    // Silently return to continuous direct audio on automatic STT failure (no scary code 11 banner)
                    startAutoVadListeningLoop(
                        initialNotice = if (isServerDisconnected) null else errorMsg
                    )
                }
            }
        )
    }

    fun flushVoiceRecordingNow() {
        val live = _voiceLiveState.value
        if (!live.isOpen) return
        if (live.isAutoSttListening) {
            val draft = live.livePartialTranscript.trim()
            voiceAudioController.stopRecordingOnly()
            _voiceLiveState.update { it.copy(livePartialTranscript = "") }
            if (draft.isNotEmpty()) {
                runFallbackVoiceTurn(wavBytes = null, spokenTextFallback = draft)
            } else {
                startAutoVadListeningLoop(
                    initialNotice = "ድምፅዎን አልሰማሁም — አሁን በቀጥታ ይናገሩ ወይም ከታች በኪቦርድ ይጻፉ"
                )
            }
        } else {
            manualFlushRequestedPending = true
            voiceAudioController.flushCurrentRecordingNow()
        }
    }

    fun toggleVoiceAutoStt() {
        val live = _voiceLiveState.value
        if (!live.isOpen) return
        if (live.isAutoSttListening) {
            _voiceLiveState.update {
                it.copy(
                    isAutoSttListening = false,
                    livePartialTranscript = "",
                    voiceCaptureNotice = null
                )
            }
            startLiveVoiceSession()
        } else {
            startVoiceAutoSttLoop()
        }
    }

    @OptIn(PublicPreviewAPI::class)
    private fun scheduleLiveResponseWatchdog(
        session: LiveSession,
        timeoutMs: Long = 3_500L,
        fallbackWavProvider: () -> ByteArray? = { null },
        fallbackQueryProvider: () -> String?
    ) {
        liveWatchdogJob?.cancel()
        liveWatchdogJob = viewModelScope.launch {
            delay(timeoutMs)
            if (isActive && _voiceLiveState.value.isOpen && liveSession === session) {
                val wav = fallbackWavProvider()
                val query = fallbackQueryProvider()
                Log.w(TAG, "Gemini Live response watchdog triggered (wav=${wav != null}, query=${query != null}); switching to resilient turn pipeline")
                switchFromStalledLiveToFallback(
                    stalledSession = session,
                    spokenWavFallback = wav,
                    spokenTextFallback = query
                )
            }
        }
    }

    @OptIn(PublicPreviewAPI::class)
    private fun switchFromStalledLiveToFallback(
        stalledSession: LiveSession,
        spokenWavFallback: ByteArray? = null,
        spokenTextFallback: String? = null
    ) {
        if (!_voiceLiveState.value.isOpen) return
        liveWatchdogJob?.cancel()
        liveWatchdogJob = null
        liveSessionJob?.cancel()
        liveSessionJob = null
        pauseLiveAudioStreaming = false
        liveWebSocketUnavailable = true
        usingFallbackAutoVad = true
        if (liveSession === stalledSession) {
            liveSession = null
        }
        voiceAudioController.stopRecordingOnly()
        voiceAudioController.stopPlayback()
        viewModelScope.launch(Dispatchers.IO) {
            try {
                stalledSession.close()
            } catch (_: Exception) {
            }
        }
        _voiceLiveState.update {
            it.copy(
                isNativeRealtimeConnected = false,
                errorMessage = null
            )
        }
        if ((spokenWavFallback != null && spokenWavFallback.isNotEmpty()) || !spokenTextFallback.isNullOrBlank()) {
            runFallbackVoiceTurn(wavBytes = spokenWavFallback, spokenTextFallback = spokenTextFallback)
        } else {
            startAutoVadListeningLoop()
        }
    }

    @OptIn(PublicPreviewAPI::class)
    fun submitVoiceTextTurn(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        val session = liveSession
        if (session != null && !session.isClosed() && !usingFallbackAutoVad) {
            pauseLiveAudioStreaming = true
            voiceAudioController.interruptPlaybackNow()
            pendingLiveUserText.clear()
            pendingLiveUserText.append(clean)
            _voiceLiveState.update {
                it.copy(
                    lastUserTranscript = clean,
                    status = VoiceLiveStatus.THINKING,
                    errorMessage = null
                )
            }
            scheduleLiveResponseWatchdog(
                session = session,
                fallbackQueryProvider = { clean }
            )
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    session.send(clean, turnComplete = true)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed sending live text; using fallback voice turn", e)
                    withContext(Dispatchers.Main) {
                        switchFromStalledLiveToFallback(
                            stalledSession = session,
                            spokenTextFallback = clean
                        )
                    }
                }
            }
        } else {
            // Cancel any in-flight handshake so it won't overwrite THINKING/SPEAKING
            liveWatchdogJob?.cancel()
            liveWatchdogJob = null
            liveSessionJob?.cancel()
            liveSessionJob = null
            pauseLiveAudioStreaming = false
            usingFallbackAutoVad = true
            voiceAudioController.stopRecordingOnly()
            voiceAudioController.stopPlayback()
            runFallbackVoiceTurn(wavBytes = null, spokenTextFallback = clean)
        }
    }

    @OptIn(PublicPreviewAPI::class)
    fun interruptVoiceSpeaking() {
        liveWatchdogJob?.cancel()
        liveWatchdogJob = null
        pauseLiveAudioStreaming = false
        voiceAudioController.interruptPlaybackNow()
        if (!_voiceLiveState.value.isOpen) return
        if (_voiceLiveState.value.isAutoSttListening) {
            activeVoiceJob?.cancel()
            activeVoiceJob = null
            voiceAudioController.stopPlayback()
            startVoiceAutoSttLoop()
        } else if (usingFallbackAutoVad || liveSession == null) {
            activeVoiceJob?.cancel()
            activeVoiceJob = null
            voiceAudioController.stopPlayback()
            startAutoVadListeningLoop()
        } else {
            _voiceLiveState.update { it.copy(status = VoiceLiveStatus.LISTENING) }
        }
    }

    fun setVoiceLanguage(language: VoiceLanguagePreference) {
        if (_voiceLiveState.value.preferredLanguage == language) return
        val wasAutoStt = _voiceLiveState.value.isAutoSttListening
        _voiceLiveState.update {
            it.copy(
                preferredLanguage = language,
                detectedLanguage = language.label,
                errorMessage = null
            )
        }
        if (_voiceLiveState.value.isOpen && voiceAudioController.hasRecordAudioPermission()) {
            if (wasAutoStt) {
                startVoiceAutoSttLoop()
            } else {
                startLiveVoiceSession()
            }
        }
    }

    @OptIn(PublicPreviewAPI::class)
    fun toggleVoiceMute() {
        val nextMuted = !_voiceLiveState.value.isMuted
        _voiceLiveState.update { it.copy(isMuted = nextMuted) }
        if (_voiceLiveState.value.isAutoSttListening || usingFallbackAutoVad || liveSession == null) {
            if (nextMuted) {
                voiceAudioController.stopRecordingOnly()
                if (_voiceLiveState.value.status == VoiceLiveStatus.LISTENING) {
                    _voiceLiveState.update { it.copy(status = VoiceLiveStatus.IDLE) }
                }
            } else if (_voiceLiveState.value.isOpen &&
                (_voiceLiveState.value.status == VoiceLiveStatus.IDLE || _voiceLiveState.value.status == VoiceLiveStatus.ERROR)
            ) {
                if (_voiceLiveState.value.isAutoSttListening) {
                    startVoiceAutoSttLoop()
                } else {
                    startLiveVoiceSession()
                }
            }
        }
    }

    fun toggleVoiceSpeaker() {
        val nextSpeakerMuted = !_voiceLiveState.value.isSpeakerMuted
        if (nextSpeakerMuted) {
            voiceAudioController.interruptPlaybackNow()
        }
        _voiceLiveState.update { it.copy(isSpeakerMuted = nextSpeakerMuted) }
    }

    private fun runFallbackVoiceTurn(wavBytes: ByteArray?, spokenTextFallback: String?) {
        val keepAutoSttAfterTurn = _voiceLiveState.value.isAutoSttListening
        activeVoiceJob?.cancel()
        activeVoiceJob = viewModelScope.launch(Dispatchers.IO) {
            val preferredLang = _voiceLiveState.value.preferredLanguage
            _voiceLiveState.update {
                it.copy(
                    status = VoiceLiveStatus.THINKING,
                    livePartialTranscript = "",
                    voiceCaptureNotice = null,
                    errorMessage = null
                )
            }
            try {
                val historyPairs = messages.value
                    .filterNot { isUnheardSilenceMessage(it.content) }
                    .map { it.role to it.content }
                val sentenceChannel = Channel<Pair<String, String>>(Channel.UNLIMITED)
                val pcmQueue = Channel<Pair<ByteArray, String>>(capacity = 64)
                val unvoicedSentences = mutableListOf<Pair<String, String>>()
                var streamedAnyCloudAudio = false
                var finalTurnResult: VoiceTurnResult? = null

                coroutineScope {
                    // Stage 3: Continuous gapless AudioTrack playback worker
                    val playerJob = launch(Dispatchers.IO) {
                        for ((pcmBytes, mimeType) in pcmQueue) {
                            if (_voiceLiveState.value.isSpeakerMuted || !_voiceLiveState.value.isOpen) continue
                            voiceAudioController.writePcmAudioChunk(pcmBytes, mimeType)
                        }
                    }

                    // Stage 2: Concurrent TTS synthesizer pulling completed sentences WHILE text tokens still stream
                    val synthJob = launch(Dispatchers.IO) {
                        for ((sentence, sentenceLang) in sentenceChannel) {
                            if (_voiceLiveState.value.isSpeakerMuted || !_voiceLiveState.value.isOpen) continue
                            var spoken = aiRepository.streamTtsAudio(
                                text = sentence,
                                preferredLanguage = preferredLang,
                                detectedLanguage = sentenceLang,
                                onPcmChunk = { pcmBytes, mimeType ->
                                    streamedAnyCloudAudio = true
                                    pcmQueue.send(pcmBytes to mimeType)
                                }
                            )
                            if (!spoken && _voiceLiveState.value.isOpen && !_voiceLiveState.value.isSpeakerMuted) {
                                delay(250)
                                spoken = aiRepository.streamTtsAudio(
                                    text = sentence,
                                    preferredLanguage = preferredLang,
                                    detectedLanguage = sentenceLang,
                                    onPcmChunk = { pcmBytes, mimeType ->
                                        streamedAnyCloudAudio = true
                                        pcmQueue.send(pcmBytes to mimeType)
                                    }
                                )
                            }
                            if (!spoken) {
                                synchronized(unvoicedSentences) {
                                    unvoicedSentences.add(sentence to sentenceLang)
                                }
                            }
                        }
                        pcmQueue.close()
                    }

                    // Stage 1: Real-time LLM token stream feeding UI + concurrent TTS queue
                    var unheardSilenceDetected = false
                    try {
                        aiRepository.streamVoiceTurn(
                            wavBytes = wavBytes,
                            spokenTextFallback = spokenTextFallback,
                            history = historyPairs,
                            mode = _selectedMode.value,
                            preferredLanguage = preferredLang
                        ).collect { event ->
                            when (event) {
                                is VoiceTurnStreamEvent.Header -> {
                                    if (isUnheardSilenceMessage(event.userTranscript)) {
                                        unheardSilenceDetected = true
                                    } else {
                                        unheardSilenceDetected = false
                                        _voiceLiveState.update {
                                            it.copy(
                                                detectedLanguage = event.detectedLanguage,
                                                lastUserTranscript = event.userTranscript
                                            )
                                        }
                                    }
                                }
                                is VoiceTurnStreamEvent.ReplyToken -> {
                                    if (isUnheardSilenceTurn(event.userTranscript, event.accumulatedReply)) {
                                        unheardSilenceDetected = true
                                    } else {
                                        unheardSilenceDetected = false
                                        _voiceLiveState.update { state ->
                                            state.copy(
                                                detectedLanguage = event.detectedLanguage,
                                                lastUserTranscript = event.userTranscript,
                                                lastAssistantReply = event.accumulatedReply,
                                                status = if (state.isSpeakerMuted) VoiceLiveStatus.IDLE else VoiceLiveStatus.SPEAKING
                                            )
                                        }
                                    }
                                }
                                is VoiceTurnStreamEvent.CompletedSentence -> {
                                    if (isUnheardSilenceMessage(event.sentence)) {
                                        unheardSilenceDetected = true
                                    } else if (!unheardSilenceDetected && !_voiceLiveState.value.isSpeakerMuted && _voiceLiveState.value.isOpen) {
                                        _voiceLiveState.update { it.copy(status = VoiceLiveStatus.SPEAKING) }
                                        sentenceChannel.send(event.sentence to event.detectedLanguage)
                                    }
                                }
                                is VoiceTurnStreamEvent.CompletedTurn -> {
                                    finalTurnResult = event.result
                                }
                            }
                        }
                    } finally {
                        sentenceChannel.close()
                    }

                    synthJob.join()
                    playerJob.join()
                }

                val resolvedResult = finalTurnResult
                    ?: throw IllegalStateException("ቀለም ምላሽ ማግኘት አልቻለም።")

                if (isUnheardSilenceTurn(resolvedResult.userTranscript, resolvedResult.assistantReply)) {
                    // Never pollute chat history or speak repetitive apology loops on silent/noisy mic captures
                    voiceAudioController.stopPlayback()
                    consecutiveUnheardTurns++
                    val shouldPauseAutoLoop = consecutiveUnheardTurns >= 2
                    val trySttNow = !shouldPauseAutoLoop &&
                        !keepAutoSttAfterTurn &&
                        !autoSttFallbackTriedInSession &&
                        !sttUnavailableInSession &&
                        voiceAudioController.isSpeechRecognitionAvailable()
                    _voiceLiveState.update {
                        it.copy(
                            status = if (shouldPauseAutoLoop) VoiceLiveStatus.IDLE else VoiceLiveStatus.LISTENING,
                            voiceCaptureNotice = if (shouldPauseAutoLoop) {
                                "ማይኩ ግልጽ ድምፅ እየሰጠ አይደለም — ክቡን ነክተው እንደገና ይሞክሩ ወይም በጽሑፍ ይጻፉ።"
                            } else {
                                "ድምፅዎ በግልጽ አልተሰማም — ቀረብ ብለው እንደገና ይናገሩ ወይም በጽሑፍ ይጻፉ።"
                            },
                            errorMessage = null
                        )
                    }
                    if (!shouldPauseAutoLoop &&
                        _voiceLiveState.value.isOpen &&
                        !_voiceLiveState.value.isMuted &&
                        voiceAudioController.hasRecordAudioPermission()
                    ) {
                        delay(if (trySttNow) 350L else 1_200L)
                        if (_voiceLiveState.value.isOpen && !_voiceLiveState.value.isMuted) {
                            if (trySttNow) {
                                autoSttFallbackTriedInSession = true
                                startVoiceAutoSttLoop()
                            } else if (keepAutoSttAfterTurn || _voiceLiveState.value.isAutoSttListening) {
                                startVoiceAutoSttLoop()
                            } else {
                                startAutoVadListeningLoop(
                                    initialNotice = "ድምፅዎ በግልጽ አልተሰማም — ቀረብ ብለው እንደገና ይናገሩ ወይም በጽሑፍ ይጻፉ።"
                                )
                            }
                        }
                    }
                    return@launch
                }

                consecutiveUnheardTurns = 0

                persistVoiceTurnToHistory(
                    userText = resolvedResult.userTranscript,
                    assistantReply = resolvedResult.assistantReply
                )

                _voiceLiveState.update {
                    it.copy(
                        detectedLanguage = resolvedResult.detectedLanguage,
                        lastUserTranscript = resolvedResult.userTranscript,
                        lastAssistantReply = resolvedResult.assistantReply,
                        status = if (it.isSpeakerMuted) VoiceLiveStatus.IDLE else VoiceLiveStatus.SPEAKING
                    )
                }

                if (!_voiceLiveState.value.isSpeakerMuted && _voiceLiveState.value.isOpen) {
                    if (streamedAnyCloudAudio) {
                        voiceAudioController.finishPcmPlayback(releaseTrack = true)
                    }
                    val missedCopy = synchronized(unvoicedSentences) { unvoicedSentences.toList() }
                    if (!streamedAnyCloudAudio && missedCopy.isEmpty()) {
                        voiceAudioController.speakWithDeviceTtsIfLanguageSupported(
                            text = resolvedResult.assistantReply,
                            languageName = resolvedResult.detectedLanguage
                        )
                    } else if (missedCopy.isNotEmpty()) {
                        for ((missedText, missedLang) in missedCopy) {
                            if (_voiceLiveState.value.isSpeakerMuted || !_voiceLiveState.value.isOpen) break
                            voiceAudioController.speakWithDeviceTtsIfLanguageSupported(
                                text = missedText,
                                languageName = missedLang
                            )
                        }
                    }
                }

                if (_voiceLiveState.value.isOpen) {
                    if (!_voiceLiveState.value.isMuted && voiceAudioController.hasRecordAudioPermission()) {
                        delay(260)
                        if (_voiceLiveState.value.isOpen) {
                            if (keepAutoSttAfterTurn || _voiceLiveState.value.isAutoSttListening) {
                                startVoiceAutoSttLoop()
                            } else {
                                startAutoVadListeningLoop()
                            }
                        }
                    } else {
                        _voiceLiveState.update { it.copy(status = VoiceLiveStatus.IDLE) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice Live fallback turn failed", e)
                val friendly = FirebaseQelemAiRepository.formatFriendlyAiError(e)
                val msgLower = "${e.message.orEmpty()} ${e.cause?.message.orEmpty()}".lowercase()
                _voiceLiveState.update {
                    it.copy(
                        status = VoiceLiveStatus.ERROR,
                        errorMessage = friendly
                    )
                }
                if ("app check" !in msgLower && "403" !in msgLower) {
                    delay(1_800L)
                    val cur = _voiceLiveState.value
                    if (cur.isOpen &&
                        !cur.isMuted &&
                        cur.status == VoiceLiveStatus.ERROR &&
                        voiceAudioController.hasRecordAudioPermission()
                    ) {
                        if (keepAutoSttAfterTurn || cur.isAutoSttListening) {
                            startVoiceAutoSttLoop()
                        } else {
                            startAutoVadListeningLoop()
                        }
                    }
                }
            }
        }
    }

    private fun isUnheardSilenceMessage(text: String): Boolean {
        val clean = text.trim()
        return clean.contains("ድምፁ በግልጽ አልተሰማም") ||
            clean.contains("ድምጽዎን በግልጽ መስማት አልቻልኩም") ||
            clean.equals("(no speech)", ignoreCase = true) ||
            clean.equals("(silence)", ignoreCase = true)
    }

    private fun isUnheardSilenceTurn(userText: String, assistantReply: String): Boolean =
        isUnheardSilenceMessage(userText) || isUnheardSilenceMessage(assistantReply)

    private suspend fun persistVoiceTurnToHistory(userText: String, assistantReply: String) {
        if (isUnheardSilenceTurn(userText, assistantReply)) return
        val sessionId = _activeSessionId.value ?: run {
            val title = userText.take(40)
            val createdId = historyRepository.createSession(title = "🎙 $title")
            _activeSessionId.value = createdId
            createdId
        }
        historyRepository.addMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = "user",
                content = userText
            )
        )
        historyRepository.addMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = "assistant",
                content = assistantReply
            )
        )
    }

    private fun inferDisplayLanguage(sample: String, preference: VoiceLanguagePreference): String {
        if (preference != VoiceLanguagePreference.AUTO) return preference.label
        return when {
            sample.any { it.code in 0x1200..0x137F } -> "አማርኛ"
            sample.any { it.code in 0x0600..0x06FF } -> "العربية"
            sample.any { it in 'a'..'z' || it in 'A'..'Z' } -> "English / Auto"
            else -> "ሁሉም ቋንቋ • Auto"
        }
    }

    @OptIn(PublicPreviewAPI::class)
    override fun onCleared() {
        liveWatchdogJob?.cancel()
        liveSessionJob?.cancel()
        activeVoiceJob?.cancel()
        val s = liveSession
        liveSession = null
        if (s != null) {
            try {
                // Close happens safely alongside audio cleanup
                kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                    try {
                        s.close()
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            }
        }
        voiceAudioController.release()
        super.onCleared()
    }

    companion object {
        fun provideFactory(context: Context): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val appContext = context.applicationContext
                val db = QelemDatabase.getInstance(appContext)
                QelemViewModel(
                    aiRepository = FirebaseQelemAiRepository(appContext),
                    historyRepository = QelemHistoryRepository(db.qelemDao()),
                    videoQuotaManager = VideoQuotaManager(appContext),
                    voiceAudioController = VoiceAudioController(appContext)
                )
            }
        }
    }
}
