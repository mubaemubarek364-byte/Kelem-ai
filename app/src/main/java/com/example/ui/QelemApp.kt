package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WavingHand
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.domain.AssistantMode
import com.example.ui.components.AboutQelemBottomSheet
import com.example.ui.components.QelemEmblemAvatar
import com.example.ui.components.VoiceLiveOverlay
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.viewmodel.QelemViewModel
import kotlinx.coroutines.launch

const val ROUTE_CHAT = "chat"
const val ROUTE_STUDIO = "studio"
const val ROUTE_HISTORY = "history"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QelemApp(
    viewModel: QelemViewModel = viewModel(
        factory = QelemViewModel.provideFactory(LocalContext.current)
    )
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: ROUTE_CHAT

    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val savedPrompts by viewModel.savedPrompts.collectAsStateWithLifecycle()
    val activeSessionId by viewModel.activeSessionId.collectAsStateWithLifecycle()
    val streamingReply by viewModel.streamingReply.collectAsStateWithLifecycle()
    val isGeneratingChat by viewModel.isGeneratingChat.collectAsStateWithLifecycle()
    val chatError by viewModel.chatError.collectAsStateWithLifecycle()
    val selectedMode by viewModel.selectedMode.collectAsStateWithLifecycle()
    val pendingImageUri by viewModel.pendingImageUri.collectAsStateWithLifecycle()
    val studioState by viewModel.studioState.collectAsStateWithLifecycle()
    val searchQuery by viewModel.historySearchQuery.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val voiceLiveState by viewModel.voiceLiveState.collectAsStateWithLifecycle()
    val voiceMicAmplitude by viewModel.voiceMicAmplitude.collectAsStateWithLifecycle()
    val voiceSpeakingAmplitude by viewModel.voiceSpeakingAmplitude.collectAsStateWithLifecycle()
    val voiceMicSignalMissing by viewModel.voiceMicSignalMissing.collectAsStateWithLifecycle()
    val isChatDictating by viewModel.isChatDictating.collectAsStateWithLifecycle()
    val chatDictationDraft by viewModel.chatDictationDraft.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    var showAboutSheet by remember { mutableStateOf(false) }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    fun navigateToTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun closeDrawerAnd(action: () -> Unit) {
        coroutineScope.launch {
            drawerState.close()
            action()
        }
    }

    BackHandler(enabled = drawerState.isOpen) {
        coroutineScope.launch { drawerState.close() }
    }

    BackHandler(enabled = !drawerState.isOpen && currentRoute != ROUTE_CHAT && !voiceLiveState.isOpen) {
        navigateToTab(ROUTE_CHAT)
    }

    Box(modifier = Modifier.fillMaxSize()) {
    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .testTag("main_navigation_drawer"),
                drawerContainerColor = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 14.dp)
                ) {
                    // Drawer Brand Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        QelemEmblemAvatar(size = 40.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Qelem AI • ብልህ ረዳት",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    NavigationDrawerItem(
                        label = { Text("አዲስ ውይይት • New Chat", fontWeight = FontWeight.SemiBold) },
                        selected = false,
                        onClick = {
                            closeDrawerAnd {
                                viewModel.startNewChat()
                                navigateToTab(ROUTE_CHAT)
                            }
                        },
                        icon = { Icon(Icons.Outlined.AddComment, contentDescription = null) },
                        colors = NavigationDrawerItemDefaults.colors(
                            unselectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            unselectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_new_chat_button")
                    )

                    Spacer(modifier = Modifier.height(6.dp))

                    NavigationDrawerItem(
                        label = { Text(stringResource(R.string.nav_chat)) },
                        selected = currentRoute == ROUTE_CHAT,
                        onClick = { closeDrawerAnd { navigateToTab(ROUTE_CHAT) } },
                        icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null) },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_nav_chat")
                    )

                    NavigationDrawerItem(
                        label = { Text(stringResource(R.string.nav_studio)) },
                        selected = currentRoute == ROUTE_STUDIO,
                        onClick = { closeDrawerAnd { navigateToTab(ROUTE_STUDIO) } },
                        icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_nav_studio")
                    )

                    NavigationDrawerItem(
                        label = { Text(stringResource(R.string.nav_history)) },
                        selected = currentRoute == ROUTE_HISTORY,
                        onClick = { closeDrawerAnd { navigateToTab(ROUTE_HISTORY) } },
                        icon = { Icon(Icons.Outlined.History, contentDescription = null) },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_nav_history")
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp))

                    // Recent History Chats Directly Inside the Top-Left Menu
                    Text(
                        text = "ታሪክ • Recent History",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                    )

                    if (sessions.isEmpty()) {
                        Text(
                            text = "ምንም የተቀመጠ ውይይት የለም • No saved chats yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                        )
                    } else {
                        sessions.take(12).forEach { session ->
                            val isSelectedSession = currentRoute == ROUTE_CHAT && activeSessionId == session.id
                            NavigationDrawerItem(
                                label = {
                                    Text(
                                        text = session.title,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                },
                                selected = isSelectedSession,
                                onClick = {
                                    closeDrawerAnd {
                                        viewModel.selectSession(session.id)
                                        navigateToTab(ROUTE_CHAT)
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                badge = {
                                    IconButton(
                                        onClick = { viewModel.deleteSession(session.id) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("delete_drawer_session_${session.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.DeleteOutline,
                                            contentDescription = "Delete chat",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .padding(NavigationDrawerItemDefaults.ItemPadding)
                                    .testTag("drawer_session_${session.id}")
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp))

                    // Assistant Mode Selection Inside Drawer
                    Text(
                        text = "ሁነታ • Assistant Mode",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
                    )

                    AssistantMode.entries.forEach { mode ->
                        NavigationDrawerItem(
                            label = {
                                Column {
                                    Text(
                                        text = "${mode.displayName} • ${mode.amharicTag}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selectedMode == mode) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                    Text(
                                        text = mode.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            },
                            selected = selectedMode == mode,
                            onClick = {
                                closeDrawerAnd {
                                    viewModel.setAssistantMode(mode)
                                }
                            },
                            icon = {
                                Icon(
                                    imageVector = Icons.Outlined.Tune,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            modifier = Modifier
                                .padding(NavigationDrawerItemDefaults.ItemPadding)
                                .testTag("drawer_mode_${mode.name.lowercase()}")
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp, horizontal = 16.dp))

                    NavigationDrawerItem(
                        label = { Text("ፈጣን ሰላምታ • አማርኛ") },
                        selected = false,
                        onClick = {
                            closeDrawerAnd {
                                navigateToTab(ROUTE_CHAT)
                                viewModel.sendMessage("ሰላም ቀለም! ዛሬ በምን ልትረዳኝ ትችላለህ?")
                            }
                        },
                        icon = { Icon(Icons.Outlined.WavingHand, contentDescription = null) },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_quick_greeting")
                    )

                    NavigationDrawerItem(
                        label = { Text("ስለ ቀለም • About Qelem") },
                        selected = false,
                        onClick = {
                            closeDrawerAnd {
                                showAboutSheet = true
                            }
                        },
                        icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                        modifier = Modifier
                            .padding(NavigationDrawerItemDefaults.ItemPadding)
                            .testTag("drawer_about_qelem")
                    )
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    navigationIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (currentRoute != ROUTE_CHAT) {
                                IconButton(
                                    onClick = { navigateToTab(ROUTE_CHAT) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("top_back_to_chat_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                        contentDescription = "ወደ ውይይት ተመለስ"
                                    )
                                }
                            }
                            IconButton(
                                onClick = { coroutineScope.launch { drawerState.open() } },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("main_menu_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Menu,
                                    contentDescription = "ሜኑ • Menu"
                                )
                            }
                        }
                    },
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            QelemEmblemAvatar(size = 30.dp)
                            Text(
                                text = when (currentRoute) {
                                    ROUTE_STUDIO -> "ስቱዲዮ • Studio"
                                    ROUTE_HISTORY -> "ታሪክ • History"
                                    else -> stringResource(R.string.app_name)
                                },
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                viewModel.startNewChat()
                                navigateToTab(ROUTE_CHAT)
                            },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("new_chat_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddComment,
                                contentDescription = stringResource(R.string.chat_new_session)
                            )
                        }
                    }
                )
            }
        ) { innerPadding ->
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                color = MaterialTheme.colorScheme.background
            ) {
                NavHost(
                    navController = navController,
                    startDestination = ROUTE_CHAT,
                    modifier = Modifier.fillMaxSize()
                ) {
                    composable(ROUTE_CHAT) {
                        ChatScreen(
                            messages = messages,
                            streamingReply = streamingReply,
                            isGenerating = isGeneratingChat,
                            chatError = chatError,
                            pendingImageUri = pendingImageUri,
                            onDismissError = viewModel::clearChatError,
                            onAttachImage = viewModel::setPendingImageUri,
                            onSendMessage = viewModel::sendMessage,
                            onOpenVoiceLive = viewModel::openVoiceLive,
                            onOpenInStudio = { promptText, mediaType ->
                                viewModel.prefillStudioFromChat(
                                    promptText = promptText,
                                    mediaType = mediaType,
                                    autoGenerateMedia = true
                                )
                                navigateToTab(ROUTE_STUDIO)
                            },
                            onOpenStudioTab = { navigateToTab(ROUTE_STUDIO) },
                            onShowMessage = viewModel::showMessage,
                            isDictating = isChatDictating,
                            dictationDraft = chatDictationDraft,
                            onConsumeDictationDraft = viewModel::consumeChatDictationDraft,
                            onToggleDictation = viewModel::toggleChatDictation
                        )
                    }

                    composable(ROUTE_STUDIO) {
                        val context = LocalContext.current
                        StudioScreen(
                            state = studioState,
                            onIdeaChange = viewModel::updateStudioIdea,
                            onMediaTypeChange = viewModel::setStudioMediaType,
                            onImageEngineChange = viewModel::setImageEngine,
                            onPhotoQualityChange = viewModel::setPhotoQuality,
                            onStyleChange = viewModel::setStudioStyle,
                            onLightingChange = viewModel::setStudioLighting,
                            onAspectRatioChange = viewModel::setStudioAspectRatio,
                            onCameraMotionChange = viewModel::setStudioCameraMotion,
                            onVideoDurationChange = viewModel::setVideoDurationSeconds,
                            onCraftPrompt = viewModel::craftStudioPrompt,
                            onGenerateImage = viewModel::generateStudioImage,
                            onSaveImageToGallery = { bitmap ->
                                viewModel.saveImageToGallery(context, bitmap)
                            },
                            onShareImage = { bitmap ->
                                viewModel.shareGeneratedImage(context, bitmap)
                            },
                            onGenerateVideo = viewModel::generateStudioVideo,
                            onSaveVideoToGallery = { videoFile ->
                                viewModel.saveVideoToGallery(context, videoFile)
                            },
                            onShareVideo = { videoFile ->
                                viewModel.shareGeneratedVideo(context, videoFile)
                            },
                            onSaveVideoKeys = viewModel::saveVideoKeys,
                            onSavePrompt = viewModel::saveCurrentStudioPrompt,
                            onShowMessage = viewModel::showMessage
                        )
                    }

                    composable(ROUTE_HISTORY) {
                        HistoryScreen(
                            sessions = sessions,
                            savedPrompts = savedPrompts,
                            searchQuery = searchQuery,
                            onSearchChange = viewModel::updateHistorySearch,
                            onOpenSession = { sessionId ->
                                viewModel.selectSession(sessionId)
                                navigateToTab(ROUTE_CHAT)
                            },
                            onDeleteSession = viewModel::deleteSession,
                            onOpenPromptInStudio = { promptText, mediaType ->
                                viewModel.prefillStudioFromChat(promptText, mediaType)
                                navigateToTab(ROUTE_STUDIO)
                            },
                            onDeletePrompt = viewModel::deleteSavedPrompt,
                            onShowMessage = viewModel::showMessage
                        )
                    }
                }
            }
        }
    }

    if (showAboutSheet) {
        AboutQelemBottomSheet(onDismiss = { showAboutSheet = false })
    }

    if (voiceLiveState.isOpen) {
        VoiceLiveOverlay(
            state = voiceLiveState,
            micAmplitude = voiceMicAmplitude,
            speakingAmplitude = voiceSpeakingAmplitude,
            isMicSignalMissing = voiceMicSignalMissing,
            onClose = viewModel::closeVoiceLive,
            onStartSession = viewModel::startLiveVoiceSession,
            onInterruptSpeaking = viewModel::interruptVoiceSpeaking,
            onSubmitTextTurn = viewModel::submitVoiceTextTurn,
            onSelectLanguage = viewModel::setVoiceLanguage,
            onToggleMute = viewModel::toggleVoiceMute,
            onToggleSpeaker = viewModel::toggleVoiceSpeaker,
            onFlushVoiceNow = viewModel::flushVoiceRecordingNow,
            onToggleAutoStt = viewModel::toggleVoiceAutoStt
        )
    }
    }
}
