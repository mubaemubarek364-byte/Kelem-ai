package com.example.ui.screens

import android.net.Uri
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.data.local.VideoQuotaManager
import com.example.domain.CameraMotion
import com.example.domain.ImageEngine
import com.example.domain.MediaType
import com.example.domain.PhotoQuality
import com.example.domain.StudioImageState
import com.example.domain.StudioLighting
import com.example.domain.StudioStyle
import com.example.domain.StudioVideoState
import com.example.ui.components.AmharicFidelKeyboard
import com.example.ui.components.readSystemClipboardText
import com.example.ui.viewmodel.StudioUiState
import java.io.File

private val ASPECT_RATIOS = listOf("1:1", "16:9", "9:16", "4:3")
private val VIDEO_DURATIONS = listOf(4, 6, 8, 10)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StudioScreen(
    state: StudioUiState,
    onIdeaChange: (String) -> Unit,
    onMediaTypeChange: (MediaType) -> Unit,
    onImageEngineChange: (ImageEngine) -> Unit,
    onPhotoQualityChange: (PhotoQuality) -> Unit,
    onStyleChange: (StudioStyle) -> Unit,
    onLightingChange: (StudioLighting) -> Unit,
    onAspectRatioChange: (String) -> Unit,
    onCameraMotionChange: (CameraMotion) -> Unit,
    onVideoDurationChange: (Int) -> Unit,
    onCraftPrompt: () -> Unit,
    onGenerateImage: () -> Unit,
    onSaveImageToGallery: (android.graphics.Bitmap) -> Unit,
    onShareImage: (android.graphics.Bitmap) -> Unit,
    onGenerateVideo: () -> Unit,
    onSaveVideoToGallery: (File) -> Unit,
    onShareVideo: (File) -> Unit,
    onSaveVideoKeys: (String?, String?) -> Unit,
    onSavePrompt: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val copiedLabel = stringResource(R.string.chat_copied)
    var showVideoKeyDialog by remember { mutableStateOf(false) }
    var pollinationsKeyInput by remember { mutableStateOf("") }
    var hfTokenInput by remember { mutableStateOf("") }
    var showAmharicKeyboard by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = stringResource(R.string.studio_title),
                        style = MaterialTheme.typography.headlineSmall
                    )
                    Text(
                        text = stringResource(R.string.studio_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    MediaType.entries.forEachIndexed { index, type ->
                        SegmentedButton(
                            selected = state.mediaType == type,
                            onClick = { onMediaTypeChange(type) },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = MediaType.entries.size
                            ),
                            icon = {
                                Icon(
                                    imageVector = if (type == MediaType.IMAGE) Icons.Outlined.Image else Icons.Outlined.Movie,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("studio_mode_${type.name.lowercase()}")
                        ) {
                            Text("${type.label} (${type.modelHint})")
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = state.idea,
                        onValueChange = onIdeaChange,
                        label = { Text("Your Idea • ሀሳብዎን ይጻፉ") },
                        placeholder = { Text(stringResource(R.string.studio_idea_hint)) },
                        trailingIcon = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                androidx.compose.material3.IconButton(
                                    onClick = { showAmharicKeyboard = !showAmharicKeyboard },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("studio_amharic_keyboard_toggle")
                                ) {
                                    Text(
                                        text = "አማ",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = if (showAmharicKeyboard) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                                if (state.idea.isNotEmpty()) {
                                    androidx.compose.material3.IconButton(
                                        onClick = { onIdeaChange("") },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("studio_clear_idea_button")
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Clear")
                                    }
                                }
                                androidx.compose.material3.IconButton(
                                    onClick = {
                                        val pasted = readSystemClipboardText(context, clipboardManager)
                                        if (!pasted.isNullOrBlank()) {
                                            onIdeaChange(if (state.idea.isBlank()) pasted else "${state.idea} $pasted")
                                        } else {
                                            onShowMessage("ክሊፕቦርዱ ባዶ ነው (መጀመሪያ Copy ያድርጉ)")
                                        }
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("studio_paste_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.ContentPaste,
                                        contentDescription = "Paste",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        },
                        minLines = 3,
                        maxLines = 5,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("studio_idea_input")
                    )

                    AmharicFidelKeyboard(
                        visible = showAmharicKeyboard,
                        text = state.idea,
                        onTextChange = onIdeaChange,
                        onClose = { showAmharicKeyboard = false }
                    )
                }
            }

            if (state.mediaType == MediaType.IMAGE) {
                item {
                    SelectorSection(title = "Photo Engine & Quality • የፎቶ ጥራት") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ImageEngine.entries.forEach { engine ->
                                FilterChip(
                                    selected = state.imageEngine == engine,
                                    onClick = { onImageEngineChange(engine) },
                                    label = { Text(engine.label) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("engine_chip_${engine.name.lowercase()}")
                                )
                            }
                            PhotoQuality.entries.forEach { quality ->
                                FilterChip(
                                    selected = state.photoQuality == quality,
                                    onClick = { onPhotoQualityChange(quality) },
                                    label = { Text(quality.label) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("quality_chip_${quality.name.lowercase()}")
                                )
                            }
                        }
                    }
                }
            }

            item {
                SelectorSection(title = "Visual Style • ስታይል") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioStyle.entries.forEach { style ->
                            FilterChip(
                                selected = state.style == style,
                                onClick = { onStyleChange(style) },
                                label = { Text(style.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
            }

            item {
                SelectorSection(title = "Lighting & Atmosphere • ብርሃን") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StudioLighting.entries.forEach { lighting ->
                            FilterChip(
                                selected = state.lighting == lighting,
                                onClick = { onLightingChange(lighting) },
                                label = { Text(lighting.label) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
            }

            item {
                SelectorSection(title = "Aspect Ratio • መጠን") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ASPECT_RATIOS.forEach { ratio ->
                            FilterChip(
                                selected = state.aspectRatio == ratio,
                                onClick = { onAspectRatioChange(ratio) },
                                label = { Text(ratio) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            )
                        }
                    }
                }
            }

            if (state.mediaType == MediaType.VIDEO) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (state.remainingFreeVideosToday > 0) {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
                        },
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier.testTag("studio_video_quota_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Free Daily Quota: ${state.remainingFreeVideosToday} / ${VideoQuotaManager.MAX_DAILY_VIDEOS} videos left (max 10s)",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                Text(
                                    text = "በቀን ${state.remainingFreeVideosToday}/${VideoQuotaManager.MAX_DAILY_VIDEOS} ነጻ ቪዲዮዎች (እስከ 10 ሰከንድ) ቀሪ አሉዎት",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                                )
                            }
                            TextButton(
                                onClick = {
                                    pollinationsKeyInput = ""
                                    hfTokenInput = ""
                                    showVideoKeyDialog = true
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("studio_hf_token_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Key,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    if (state.hasPollinationsKey || state.hasHfToken) "Key ✓" else "Video Key"
                                )
                            }
                        }
                    }
                }

                item {
                    SelectorSection(title = "Veo 3.1 / Video Duration • የቪዲዮ ርዝመት") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            VIDEO_DURATIONS.forEach { sec ->
                                FilterChip(
                                    selected = state.videoDurationSeconds == sec,
                                    onClick = { onVideoDurationChange(sec) },
                                    label = { Text("${sec}s") },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("video_duration_$sec")
                                )
                            }
                        }
                    }
                }

                item {
                    SelectorSection(title = "Camera Movement (Veo 3.1) • የካሜራ እንቅስቃሴ") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CameraMotion.entries.forEach { motion ->
                                FilterChip(
                                    selected = state.cameraMotion == motion,
                                    onClick = { onCameraMotionChange(motion) },
                                    label = { Text(motion.label) },
                                    modifier = Modifier.minimumInteractiveComponentSize()
                                )
                            }
                        }
                    }
                }
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.mediaType == MediaType.IMAGE) {
                        Button(
                            onClick = onGenerateImage,
                            enabled = state.imageState !is StudioImageState.Loading,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("studio_generate_image_button")
                        ) {
                            if (state.imageState is StudioImageState.Loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Outlined.Image, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                if (state.imageEngine == ImageEngine.FREE_FLUX) {
                                    "Generate HD Photo • ከፍተኛ ጥራት ፎቶ ፍጠር"
                                } else {
                                    stringResource(R.string.studio_generate_image)
                                }
                            )
                        }

                        OutlinedButton(
                            onClick = onCraftPrompt,
                            enabled = !state.isCrafting,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("craft_prompt_button")
                        ) {
                            if (state.isCrafting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.studio_generate_prompt))
                        }
                    } else {
                        Button(
                            onClick = onGenerateVideo,
                            enabled = state.videoState !is StudioVideoState.Loading && state.remainingFreeVideosToday > 0,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("studio_generate_video_button")
                        ) {
                            if (state.videoState is StudioVideoState.Loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Outlined.Movie, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                if (state.remainingFreeVideosToday <= 0) {
                                    "Daily Limit Reached (4/4) • የዛሬ ገደብ ተሟልቷል"
                                } else {
                                    "Generate Free Video (${state.videoDurationSeconds}s) • በነጻ ቪዲዮ ፍጠር"
                                }
                            )
                        }

                        OutlinedButton(
                            onClick = onCraftPrompt,
                            enabled = !state.isCrafting,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("craft_prompt_button")
                        ) {
                            if (state.isCrafting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(stringResource(R.string.studio_generate_prompt))
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                        ) {
                            Text(
                                text = stringResource(R.string.studio_veo_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            item {
                AnimatedVisibility(visible = !state.promptError.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = state.promptError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }

            if (state.mediaType == MediaType.VIDEO && state.videoState !is StudioVideoState.Idle) {
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("studio_video_output_card")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when (val vidState = state.videoState) {
                                is StudioVideoState.Loading -> {
                                    Column(
                                        modifier = Modifier.padding(vertical = 28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        CircularProgressIndicator()
                                        Text(
                                            text = vidState.statusMessage,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                is StudioVideoState.Success -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${vidState.engineLabel} • ${vidState.durationSeconds}s MP4",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            TextButton(
                                                onClick = onGenerateVideo,
                                                enabled = state.remainingFreeVideosToday > 0,
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_regenerate_video_button")
                                            ) {
                                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("እንደገና ፍጠር")
                                            }
                                        }

                                        GeneratedVideoPlayer(
                                            videoFile = vidState.videoFile,
                                            aspectRatio = state.aspectRatio
                                        )

                                        if (vidState.engineLabel.contains("3D Motion")) {
                                            Text(
                                                text = "በ 3D AI ትዕይንቶች የተቀናበረ MP4 ቪዲዮ ነው። ለ Cloud Veo 3.1 Fast ቪዲዮ ከላይ «Video Key» ላይ ነጻ Pollinations Key ያስገቡ።",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.secondary
                                            )
                                        }

                                        Text(
                                            text = vidState.usedPrompt,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = { onShareVideo(vidState.videoFile) },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_share_video_button")
                                            ) {
                                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Share • አጋራ")
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Button(
                                                onClick = { onSaveVideoToGallery(vidState.videoFile) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_save_video_button")
                                            ) {
                                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Save • አስቀምጥ")
                                            }
                                        }
                                    }
                                }
                                is StudioVideoState.Error -> {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = vidState.message,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    pollinationsKeyInput = ""
                                                    hfTokenInput = ""
                                                    showVideoKeyDialog = true
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_error_video_key_button")
                                            ) {
                                                Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Video Key")
                                            }
                                            if (state.remainingFreeVideosToday > 0) {
                                                OutlinedButton(
                                                    onClick = onGenerateVideo,
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("studio_retry_video_button")
                                                ) {
                                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text("Retry • እንደገና ሞክር")
                                                }
                                            }
                                        }
                                    }
                                }
                                StudioVideoState.Idle -> Unit
                            }
                        }
                    }
                }
            }

            if (state.mediaType == MediaType.IMAGE && state.imageState !is StudioImageState.Idle) {
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("studio_image_output_card")
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            when (val imgState = state.imageState) {
                                is StudioImageState.Loading -> {
                                    Column(
                                        modifier = Modifier.padding(vertical = 28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        CircularProgressIndicator()
                                        Text(
                                            text = "ከፍተኛ ጥራት ያለው ፎቶ በመፈጠር ላይ ነው… Crafting HD photo",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                is StudioImageState.Success -> {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = imgState.resolutionLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold
                                            )
                                            TextButton(
                                                onClick = onGenerateImage,
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_regenerate_button")
                                            ) {
                                                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("እንደገና ፍጠር")
                                            }
                                        }

                                        Image(
                                            bitmap = imgState.bitmap.asImageBitmap(),
                                            contentDescription = stringResource(R.string.cd_generated_image),
                                            contentScale = ContentScale.FillWidth,
                                            filterQuality = FilterQuality.High,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                        )

                                        Text(
                                            text = imgState.usedPrompt,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = { onShareImage(imgState.bitmap) },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_share_image_button")
                                            ) {
                                                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Share • አጋራ")
                                            }
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Button(
                                                onClick = { onSaveImageToGallery(imgState.bitmap) },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("studio_save_image_button")
                                            ) {
                                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Save • አስቀምጥ")
                                            }
                                        }
                                    }
                                }
                                is StudioImageState.Error -> {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = imgState.message,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                        OutlinedButton(
                                            onClick = onGenerateImage,
                                            modifier = Modifier.minimumInteractiveComponentSize()
                                        ) {
                                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Retry • እንደገና ሞክር")
                                        }
                                    }
                                }
                                StudioImageState.Idle -> Unit
                            }
                        }
                    }
                }
            }

            state.result?.let { result ->
                item {
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                        modifier = Modifier.testTag("studio_result_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = result.breakdownTitle,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = result.craftedPrompt,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            Text(
                                text = result.guidanceNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = {
                                        clipboardManager.setText(AnnotatedString(result.craftedPrompt))
                                        onShowMessage(copiedLabel)
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("studio_copy_button")
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.chat_copy))
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Button(
                                    onClick = onSavePrompt,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("studio_save_button")
                                ) {
                                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.studio_save_prompt))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showVideoKeyDialog) {
        AlertDialog(
            onDismissRequest = { showVideoKeyDialog = false },
            title = { Text("Video API Keys (Optional)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "ለ Google Veo 3.1 Fast እና LTX-2.3 ቪዲዮ በቀጥታ ለመጠቀም ከ enter.pollinations.ai ነጻ Pollinations Key (pk_... / sk_...) ያስገቡ። ወይም ለ HF Spaces ነጻ Hugging Face Token (hf_...) መጨመር ይችላሉ።",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = pollinationsKeyInput,
                        onValueChange = { pollinationsKeyInput = it },
                        label = {
                            Text(
                                if (state.hasPollinationsKey) "Pollinations Key (Saved ✓)" else "Pollinations Key (pk_... / sk_...)"
                            )
                        },
                        trailingIcon = {
                            androidx.compose.material3.IconButton(
                                onClick = {
                                    val pasted = readSystemClipboardText(context, clipboardManager)
                                    if (!pasted.isNullOrBlank()) {
                                        pollinationsKeyInput = pasted.trim()
                                    } else {
                                        onShowMessage("ክሊፕቦርዱ ባዶ ነው (መጀመሪያ Copy ያድርጉ)")
                                    }
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("pollinations_paste_button")
                            ) {
                                Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste Pollinations key")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pollinations_key_input")
                    )
                    OutlinedTextField(
                        value = hfTokenInput,
                        onValueChange = { hfTokenInput = it },
                        label = {
                            Text(
                                if (state.hasHfToken) "Hugging Face Token (Saved ✓)" else "Hugging Face Token (hf_...)"
                            )
                        },
                        trailingIcon = {
                            androidx.compose.material3.IconButton(
                                onClick = {
                                    val pasted = readSystemClipboardText(context, clipboardManager)
                                    if (!pasted.isNullOrBlank()) {
                                        hfTokenInput = pasted.trim()
                                    } else {
                                        onShowMessage("ክሊፕቦርዱ ባዶ ነው (መጀመሪያ Copy ያድርጉ)")
                                    }
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("hf_paste_button")
                            ) {
                                Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste Hugging Face token")
                            }
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("hf_token_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onSaveVideoKeys(
                            pollinationsKeyInput.takeIf { it.isNotBlank() },
                            hfTokenInput.takeIf { it.isNotBlank() }
                        )
                        showVideoKeyDialog = false
                    },
                    modifier = Modifier.testTag("hf_token_save_button")
                ) {
                    Text("Save • አስቀምጥ")
                }
            },
            dismissButton = {
                Row {
                    if (state.hasHfToken || state.hasPollinationsKey) {
                        TextButton(
                            onClick = {
                                onSaveVideoKeys("", "")
                                showVideoKeyDialog = false
                            },
                            modifier = Modifier.testTag("hf_token_clear_button")
                        ) {
                            Text("Clear • አጥፋ")
                        }
                    }
                    TextButton(onClick = { showVideoKeyDialog = false }) {
                        Text("Cancel")
                    }
                }
            }
        )
    }
}

@Composable
private fun GeneratedVideoPlayer(
    videoFile: File,
    aspectRatio: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val exoPlayer = remember(videoFile.absolutePath) {
        ExoPlayer.Builder(context).build().apply {
            val mediaItem = MediaItem.fromUri(Uri.fromFile(videoFile))
            setMediaItem(mediaItem)
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
            prepare()
        }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.release()
        }
    }

    val ratioValue = when (aspectRatio) {
        "9:16" -> 9f / 16f
        "1:1" -> 1f
        "4:3" -> 4f / 3f
        else -> 16f / 9f
    }

    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                player = exoPlayer
                useController = true
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
        },
        update = { view ->
            if (view.player !== exoPlayer) {
                view.player = exoPlayer
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(ratioValue)
            .clip(RoundedCornerShape(14.dp))
    )
}

@Composable
private fun SelectorSection(
    title: String,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground
        )
        content()
    }
}
