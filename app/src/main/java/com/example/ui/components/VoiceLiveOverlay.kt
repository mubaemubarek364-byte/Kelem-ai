package com.example.ui.components

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.domain.VoiceLanguagePreference
import com.example.domain.VoiceLiveStatus
import com.example.domain.VoiceLiveUiState
import kotlin.math.cos
import kotlin.math.sin

/**
 * Clean, distraction-free Gemini Live interface for Qelem ("ቀለም").
 * Centered orb + one crisp status line + live speech-to-text captions + compact language menu + circular Mute / Speaker / Close dock.
 */
@Composable
fun VoiceLiveOverlay(
    state: VoiceLiveUiState,
    micAmplitude: Float,
    speakingAmplitude: Float,
    isMicSignalMissing: Boolean = false,
    onClose: () -> Unit,
    onStartSession: () -> Unit,
    onInterruptSpeaking: () -> Unit,
    onSubmitTextTurn: (String) -> Unit,
    onSelectLanguage: (VoiceLanguagePreference) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onFlushVoiceNow: () -> Unit = {},
    onToggleAutoStt: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = state.isOpen) {
        onClose()
    }

    val context = LocalContext.current
    DisposableEffect(state.isOpen) {
        val window = (context as? Activity)?.window
        if (state.isOpen) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDeniedOnce by remember { mutableStateOf(false) }
    var showLanguageMenu by remember { mutableStateOf(false) }
    var showTypedFallback by rememberSaveable { mutableStateOf(false) }
    var showAmharicKeyboard by rememberSaveable { mutableStateOf(false) }
    var typedText by rememberSaveable { mutableStateOf("") }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            permissionDeniedOnce = false
            onStartSession()
        } else {
            permissionDeniedOnce = true
            showTypedFallback = true
        }
    }

    LaunchedEffect(state.isOpen) {
        if (state.isOpen) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            hasMicPermission = granted
            if (!granted) {
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else if (state.status == VoiceLiveStatus.IDLE) {
                onStartSession()
            }
        }
    }

    LaunchedEffect(isMicSignalMissing, state.isMuted, state.status, state.voiceCaptureNotice) {
        if ((isMicSignalMissing && !state.isMuted) ||
            (state.status == VoiceLiveStatus.IDLE && !state.voiceCaptureNotice.isNullOrBlank())
        ) {
            showTypedFallback = true
        }
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surface,
                        primaryColor.copy(alpha = 0.14f)
                    )
                )
            )
            .pointerInput(Unit) {
                detectTapGestures { }
            }
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .testTag("voice_live_overlay")
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Minimal Header: Live Badge + Compact Language Dropdown Menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = primaryColor.copy(alpha = 0.14f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "ቀለም Live",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = primaryColor
                        )
                    }
                }

                Box {
                    Surface(
                        onClick = { showLanguageMenu = true },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("voice_live_language_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Translate,
                                contentDescription = "ቋንቋ ምረጥ",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = state.preferredLanguage.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showLanguageMenu,
                        onDismissRequest = { showLanguageMenu = false }
                    ) {
                        VoiceLanguagePreference.entries.forEach { lang ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (state.preferredLanguage == lang) "✓ ${lang.label}" else lang.label
                                    )
                                },
                                onClick = {
                                    showLanguageMenu = false
                                    onSelectLanguage(lang)
                                }
                            )
                        }
                    }
                }
            }

            val orbInteraction = remember { MutableInteractionSource() }
            val orbSize = if (showTypedFallback) 68.dp else 190.dp
            val centerScrollState = rememberScrollState()
            val isPausedWithNotice =
                state.status == VoiceLiveStatus.IDLE && !state.voiceCaptureNotice.isNullOrBlank()
            val hasTranscriptContent =
                state.livePartialTranscript.isNotBlank() ||
                    state.lastUserTranscript.isNotBlank() ||
                    state.lastAssistantReply.isNotBlank()

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(centerScrollState)
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = if (showTypedFallback) Arrangement.Top else Arrangement.Center
            ) {
                VoiceLiveOrb(
                    status = state.status,
                    isMicMuted = state.isMuted,
                    micAmplitude = micAmplitude,
                    speakingAmplitude = speakingAmplitude,
                    primaryColor = primaryColor,
                    secondaryColor = secondaryColor,
                    tertiaryColor = tertiaryColor,
                    modifier = Modifier
                        .size(orbSize)
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = orbInteraction,
                            indication = ripple(bounded = true)
                        ) {
                            when (state.status) {
                                VoiceLiveStatus.LISTENING -> onFlushVoiceNow()
                                VoiceLiveStatus.SPEAKING -> onInterruptSpeaking()
                                VoiceLiveStatus.ERROR, VoiceLiveStatus.IDLE, VoiceLiveStatus.CONNECTING -> {
                                    if (hasMicPermission) {
                                        onStartSession()
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                }
                                else -> Unit
                            }
                        }
                        .testTag("voice_live_orb")
                )

                Spacer(modifier = Modifier.height(if (showTypedFallback) 8.dp else 14.dp))

                val statusHeadline = when {
                    state.status == VoiceLiveStatus.CONNECTING -> "በመጀመር ላይ…"
                    state.isMuted && state.status == VoiceLiveStatus.LISTENING -> "ማይኩ ዝግ ነው"
                    state.status == VoiceLiveStatus.LISTENING && state.isAutoSttListening ->
                        "ንግግርዎን ከስር እየጻፍኩ ነው…"
                    state.status == VoiceLiveStatus.LISTENING && micAmplitude > 0.04f -> "ድምፅዎ እየተሰማ ነው…"
                    state.status == VoiceLiveStatus.LISTENING -> "ቀለም ሁልጊዜ እያዳመጠች ነው… ይናገሩ"
                    state.status == VoiceLiveStatus.THINKING -> "በመመለስ ላይ…"
                    state.status == VoiceLiveStatus.SPEAKING -> "ቀለም እየተናገረች ነው…"
                    state.status == VoiceLiveStatus.ERROR -> "ክቡን ነክተው እንደገና ይሞክሩ"
                    isPausedWithNotice -> "ማይኩ ቆሟል — ለመቀጠል ክቡን ይንኩ"
                    else -> "ይናገሩ…"
                }

                Text(
                    text = statusHeadline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (state.status == VoiceLiveStatus.ERROR) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onBackground
                    },
                    textAlign = TextAlign.Center
                )

                if (hasMicPermission && !state.isMuted && state.status == VoiceLiveStatus.LISTENING) {
                    Spacer(modifier = Modifier.height(6.dp))
                    LiveMicLevelMeter(
                        amplitude = micAmplitude,
                        color = primaryColor,
                        inactiveColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }

                // Live captions right under the status headline so spoken text & reply are always immediately visible
                if (hasTranscriptContent) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp)
                            .testTag("voice_live_transcript_card"),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (state.livePartialTranscript.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = primaryColor.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, primaryColor.copy(alpha = 0.3f))
                            ) {
                                Text(
                                    text = "«እርስዎ: ${state.livePartialTranscript}…»",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontStyle = FontStyle.Italic,
                                    color = primaryColor,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        } else if (state.lastUserTranscript.isNotBlank()) {
                            Text(
                                text = "«${state.lastUserTranscript}»",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                        if (state.lastAssistantReply.isNotBlank()) {
                            Text(
                                text = state.lastAssistantReply,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.testTag("voice_live_reply_card")
                            )
                        }
                    }
                }

                if (hasMicPermission && !state.isMuted && state.status == VoiceLiveStatus.LISTENING) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            onClick = onToggleAutoStt,
                            shape = RoundedCornerShape(18.dp),
                            color = if (state.isAutoSttListening) {
                                primaryColor.copy(alpha = 0.2f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                            },
                            border = if (state.isAutoSttListening) {
                                BorderStroke(1.dp, primaryColor.copy(alpha = 0.5f))
                            } else null,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_live_stt_toggle")
                        ) {
                            Text(
                                text = if (state.isAutoSttListening) "✓ በድምፅ ጽሑፍ • Auto STT" else "በድምፅ ጻፍ • Auto STT",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (state.isAutoSttListening) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }

                        if (!state.isAutoSttListening || state.livePartialTranscript.isNotBlank()) {
                            Surface(
                                onClick = onFlushVoiceNow,
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("voice_live_flush_button")
                            ) {
                                Text(
                                    text = "ተናግሬ ጨርሻለሁ • መልሺ",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }

                if (permissionDeniedOnce && !hasMicPermission) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text("የማይክሮፎን ፈቃድ ስጥ")
                    }
                } else if (!state.voiceCaptureNotice.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.voiceCaptureNotice,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .testTag("voice_live_capture_notice")
                    )
                    if (isPausedWithNotice && hasMicPermission) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = onStartSession,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_live_retry_listen_button")
                        ) {
                            Text("እንደገና አዳምጪ")
                        }
                    }
                } else if (
                    isMicSignalMissing &&
                    hasMicPermission &&
                    !state.isMuted &&
                    state.status == VoiceLiveStatus.LISTENING
                ) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "የማይክሮፎን ድምፅ አልተገኘም — ማይክዎን ያረጋግጡ ወይም ከታች በኪቦርድ ይጻፉ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .testTag("voice_live_mic_missing_hint")
                    )
                }

                if (!state.errorMessage.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp)
                    )
                }
            }

            // Optional discreet text input for quiet environments or when virtual mic has no signal
            AnimatedVisibility(visible = showTypedFallback) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (state.lastAssistantReply.isBlank() && state.status != VoiceLiveStatus.THINKING) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                        ) {
                            OutlinedButton(
                                onClick = { onSubmitTextTurn("ሰላም ቀለም! በድምጽ መልሺልኝ") },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("voice_live_quick_test_button")
                            ) {
                                Text("«ሰላም ቀለም» ብለሽ መልሺ")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = typedText,
                            onValueChange = { typedText = it },
                            placeholder = { Text("በጽሑፍ ይጠይቁ…") },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showAmharicKeyboard = !showAmharicKeyboard },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("voice_live_amharic_kb_button")
                                ) {
                                    Text(
                                        text = "አማ",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (showAmharicKeyboard) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            },
                            maxLines = 2,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_live_text_input")
                        )

                        FilledIconButton(
                            onClick = {
                                val clean = typedText.trim()
                                if (clean.isNotEmpty()) {
                                    typedText = ""
                                    showAmharicKeyboard = false
                                    onSubmitTextTurn(clean)
                                }
                            },
                            enabled = typedText.isNotBlank() && state.status != VoiceLiveStatus.THINKING,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("voice_live_text_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "ላክ"
                            )
                        }
                    }

                    AmharicFidelKeyboard(
                        visible = showAmharicKeyboard,
                        text = typedText,
                        onTextChange = { typedText = it },
                        onClose = { showAmharicKeyboard = false }
                    )
                }
            }

            // Clean Gemini Live Bottom Call-Style Dock
            Surface(
                shape = RoundedCornerShape(36.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)),
                modifier = Modifier.padding(top = 6.dp, bottom = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalIconButton(
                        onClick = onToggleSpeaker,
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (state.isSpeakerMuted) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        modifier = Modifier
                            .size(54.dp)
                            .testTag("voice_live_speaker_button")
                    ) {
                        Icon(
                            imageVector = if (state.isSpeakerMuted) {
                                Icons.AutoMirrored.Outlined.VolumeOff
                            } else {
                                Icons.AutoMirrored.Outlined.VolumeUp
                            },
                            contentDescription = if (state.isSpeakerMuted) "ድምጽ ክፈት" else "ድምጽ ዝጋ"
                        )
                    }

                    val micVisuallyPaused = state.isMuted || isPausedWithNotice
                    FilledIconButton(
                        onClick = {
                            if (!hasMicPermission) {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            } else if (isPausedWithNotice) {
                                onStartSession()
                            } else {
                                onToggleMute()
                            }
                        },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = when {
                                state.isMuted -> MaterialTheme.colorScheme.errorContainer
                                isPausedWithNotice -> MaterialTheme.colorScheme.surfaceVariant
                                else -> MaterialTheme.colorScheme.primary
                            },
                            contentColor = when {
                                state.isMuted -> MaterialTheme.colorScheme.onErrorContainer
                                isPausedWithNotice -> MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onPrimary
                            }
                        ),
                        modifier = Modifier
                            .size(60.dp)
                            .testTag("voice_live_mic_mute_button")
                    ) {
                        Icon(
                            imageVector = if (micVisuallyPaused) Icons.Filled.MicOff else Icons.Filled.Mic,
                            contentDescription = if (micVisuallyPaused) "ማይክ ክፈት" else "ማይክ ዝጋ",
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    FilledTonalIconButton(
                        onClick = { showTypedFallback = !showTypedFallback },
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = if (showTypedFallback) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        modifier = Modifier
                            .size(54.dp)
                            .testTag("voice_live_type_toggle")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Keyboard,
                            contentDescription = "በጽሑፍ ጠይቅ"
                        )
                    }

                    FilledIconButton(
                        onClick = onClose,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError
                        ),
                        modifier = Modifier
                            .size(60.dp)
                            .testTag("voice_live_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "ዝጋ",
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceLiveOrb(
    status: VoiceLiveStatus,
    isMicMuted: Boolean,
    micAmplitude: Float,
    speakingAmplitude: Float,
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "voice_orb")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orb_phase"
    )
    val breathe by infiniteTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orb_breathe"
    )

    val activeAmp = when (status) {
        VoiceLiveStatus.LISTENING -> if (isMicMuted) 0.04f else micAmplitude
        VoiceLiveStatus.SPEAKING -> speakingAmplitude
        VoiceLiveStatus.CONNECTING, VoiceLiveStatus.THINKING -> 0.42f
        else -> 0.08f
    }
    val smoothAmp by animateFloatAsState(
        targetValue = activeAmp,
        animationSpec = tween(durationMillis = 120),
        label = "smooth_amp"
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val baseRadius = size.minDimension * 0.28f
            val dynamicRadius = baseRadius * (breathe + smoothAmp * 0.44f)

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        primaryColor.copy(alpha = 0.36f + smoothAmp * 0.26f),
                        secondaryColor.copy(alpha = 0.16f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = baseRadius * (1.82f + smoothAmp * 0.55f)
                ),
                radius = baseRadius * (1.82f + smoothAmp * 0.55f),
                center = center
            )

            val ringRadius = dynamicRadius * 1.24f
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(primaryColor, secondaryColor, tertiaryColor, primaryColor),
                    center = center
                ),
                radius = ringRadius,
                center = center,
                style = Stroke(width = 3.5.dp.toPx())
            )

            val orbitX = center.x + cos(phase) * ringRadius
            val orbitY = center.y + sin(phase) * ringRadius
            drawCircle(
                color = secondaryColor,
                radius = 5.dp.toPx(),
                center = Offset(orbitX, orbitY)
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = when (status) {
                        VoiceLiveStatus.LISTENING -> listOf(secondaryColor, primaryColor)
                        VoiceLiveStatus.SPEAKING -> listOf(tertiaryColor, primaryColor)
                        VoiceLiveStatus.CONNECTING, VoiceLiveStatus.THINKING ->
                            listOf(primaryColor.copy(alpha = 0.85f), secondaryColor)
                        else -> listOf(primaryColor.copy(alpha = 0.7f), primaryColor.copy(alpha = 0.35f))
                    },
                    center = Offset(center.x - dynamicRadius * 0.25f, center.y - dynamicRadius * 0.25f),
                    radius = dynamicRadius * 1.3f
                ),
                radius = dynamicRadius,
                center = center
            )
        }

        Icon(
            imageVector = when {
                isMicMuted && status == VoiceLiveStatus.LISTENING -> Icons.Filled.MicOff
                status == VoiceLiveStatus.SPEAKING -> Icons.Filled.GraphicEq
                status == VoiceLiveStatus.LISTENING -> Icons.Filled.Mic
                else -> Icons.Outlined.AutoAwesome
            },
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(36.dp)
        )
    }
}

@Composable
private fun LiveMicLevelMeter(
    amplitude: Float,
    color: Color,
    inactiveColor: Color,
    modifier: Modifier = Modifier
) {
    val weights = remember { listOf(0.42f, 0.72f, 1.0f, 0.72f, 0.42f) }
    val clamped = amplitude.coerceIn(0f, 1f)
    Row(
        modifier = modifier.height(14.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        weights.forEachIndexed { idx, w ->
            val target = (0.22f + clamped * 0.78f * w).coerceIn(0.22f, 1f)
            val animHeightFraction by animateFloatAsState(
                targetValue = target,
                animationSpec = tween(durationMillis = 90),
                label = "mic_bar_$idx"
            )
            Box(
                modifier = Modifier
                    .size(width = 4.dp, height = (14.dp * animHeightFraction))
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (clamped > 0.015f) color else inactiveColor)
            )
        }
    }
}
