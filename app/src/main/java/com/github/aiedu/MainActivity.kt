package com.github.aiedu

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.aiedu.data.AppContainer
import com.github.aiedu.data.ConnectionMode
import com.github.aiedu.data.LearningRepository
import com.github.aiedu.data.PhysicsCurriculum
import com.github.aiedu.ui.AppDestination
import com.github.aiedu.ui.AppViewModel
import com.github.aiedu.ui.AppViewModelFactory
import com.github.aiedu.ui.components.AppIcons
import com.github.aiedu.ui.screens.ChatScreen
import com.github.aiedu.ui.screens.CoreFormulasScreen
import com.github.aiedu.ui.screens.ErrorNotebookScreen
import com.github.aiedu.ui.screens.KnowledgeGraphScreen
import com.github.aiedu.ui.screens.OfflineModelCatalogScreen
import com.github.aiedu.ui.screens.SettingsScreen
import com.github.aiedu.ui.screens.VoiceTutorOverlay
import com.github.aiedu.ui.theme.AIEduTheme
import com.github.aiedu.ui.theme.MasteryHigh
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels {
        val db = AppContainer.database(applicationContext)
        val settings = AppContainer.settings(applicationContext)
        val preferences = AppContainer.preferences(applicationContext)
        val (kgDoc, ragCorpus) = AppContainer.knowledgeAssets(applicationContext)
        AppViewModelFactory(
            appContext = applicationContext,
            repository = LearningRepository(
                appContext = applicationContext,
                db = db,
                settings = settings,
                preferences = preferences,
                kgDocument = kgDoc,
                ragCorpus = ragCorpus,
                byokClient = AppContainer.byokClient()
            ),
            settings = settings
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            AIEduTheme {
                AIEduApp(viewModel)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AIEduApp(vm: AppViewModel) {
    val context = LocalContext.current
    val ui by vm.ui.collectAsStateWithLifecycle()
    val mastery by vm.mastery.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()
    val savedFormulas by vm.savedFormulas.collectAsStateWithLifecycle()
    val distinctSavedFormulas = remember(savedFormulas) { savedFormulas.distinctBy { it.canonicalKey } }
    val offlineModelSettings by vm.offlineModelSettings.collectAsStateWithLifecycle()
    val offlineModels by vm.offlineModels.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val voiceState by vm.voiceState.collectAsStateWithLifecycle()

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var pendingVoiceOverlayLaunch by remember { mutableStateOf(false) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            vm.attachImage(uri.toString(), "Ảnh bài tập từ thư viện")
        }
    }

    val offlineModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importOfflineModel(uri)
    }

    val cameraPreviewLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val file = File(context.cacheDir, "capture_${System.currentTimeMillis()}.png")
            runCatching {
                FileOutputStream(file).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                vm.attachImage(Uri.fromFile(file).toString(), "Ảnh chụp đề bài")
            }
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.let { spoken ->
                val prefix = if (ui.input.isBlank()) "" else "${ui.input.trim()} "
                vm.input(prefix + spoken)
            }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.voiceController.onPermissionResult(granted)
        if (pendingVoiceOverlayLaunch) {
            pendingVoiceOverlayLaunch = false
            vm.openLiveVoiceTutor()
        } else if (granted) {
            runCatching {
                speechLauncher.launch(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                    }
                )
            }
        }
    }

    val badgeColor = when (ui.connectionStatus.mode) {
        ConnectionMode.ON_DEVICE -> MasteryHigh
        ConnectionMode.BYOK_DIRECT -> MaterialTheme.colorScheme.primary
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "AI Edu · Vật lí 12",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )

                    Button(
                        onClick = {
                            vm.startNewConversation()
                            scope.launch { drawerState.close() }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Cuộc trò chuyện mới")
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    NavigationDrawerItem(
                        label = { Text("Gia sư") },
                        selected = ui.destination == AppDestination.CHAT,
                        onClick = {
                            vm.navigate(AppDestination.CHAT)
                            scope.launch { drawerState.close() }
                        },
                        icon = { Icon(AppIcons.ChatBubble, contentDescription = null, modifier = Modifier.size(20.dp)) }
                    )
                    NavigationDrawerItem(
                        label = { Text("Đồ thị kiến thức") },
                        selected = ui.destination == AppDestination.GRAPH,
                        onClick = {
                            vm.navigate(AppDestination.GRAPH)
                            scope.launch { drawerState.close() }
                        },
                        icon = { Icon(AppIcons.Graph, contentDescription = null, modifier = Modifier.size(20.dp)) }
                    )
                    NavigationDrawerItem(
                        label = { Text("Sổ lỗi (${errors.size})") },
                        selected = ui.destination == AppDestination.ERRORS,
                        onClick = {
                            vm.navigate(AppDestination.ERRORS)
                            scope.launch { drawerState.close() }
                        },
                        icon = { Icon(AppIcons.Notebook, contentDescription = null, modifier = Modifier.size(20.dp)) }
                    )
                    NavigationDrawerItem(
                        label = { Text("Công thức (${distinctSavedFormulas.size})") },
                        selected = ui.destination == AppDestination.FORMULAS,
                        onClick = {
                            vm.navigate(AppDestination.FORMULAS)
                            scope.launch { drawerState.close() }
                        },
                        icon = { Icon(AppIcons.Notebook, contentDescription = null, modifier = Modifier.size(20.dp)) }
                    )
                    NavigationDrawerItem(
                        label = { Text("Kết nối & BYOK") },
                        selected = ui.destination == AppDestination.SETTINGS,
                        onClick = {
                            vm.navigate(AppDestination.SETTINGS)
                            scope.launch { drawerState.close() }
                        },
                        icon = { Icon(AppIcons.Settings, contentDescription = null, modifier = Modifier.size(20.dp)) }
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Text(
                        text = "Lịch sử hội thoại",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )

                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(conversations, key = { it.sessionId }) { conv ->
                            val isSelected = conv.sessionId == ui.activeSessionId
                            val nodeTitle = PhysicsCurriculum.getNode(conv.nodeId).title
                            Surface(
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                } else {
                                    Color.Transparent
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        vm.openConversation(conv)
                                        scope.launch { drawerState.close() }
                                    }
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Text(
                                        text = "${conv.nodeId} • $nodeTitle",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = conv.preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(AppIcons.Menu, contentDescription = "Mở menu")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = when (ui.destination) {
                                    AppDestination.CHAT -> "Gia sư Vật lí"
                                    AppDestination.GRAPH -> "Đồ thị kiến thức"
                                    AppDestination.ERRORS -> "Sổ lỗi"
                                    AppDestination.FORMULAS -> "Công thức"
                                    AppDestination.SETTINGS -> "Cài đặt"
                                    AppDestination.BROWSE_MODELS -> "Duyệt & tải model"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    color = badgeColor.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.clickable { vm.navigate(AppDestination.SETTINGS) }
                                ) {
                                    Text(
                                        text = if (ui.connectionStatus.mode == ConnectionMode.BYOK_DIRECT) "BYOK" else "Offline",
                                        color = badgeColor,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val next = if (ui.destination == AppDestination.SETTINGS) AppDestination.CHAT else AppDestination.SETTINGS
                                vm.navigate(next)
                            }
                        ) {
                            Icon(
                                imageVector = AppIcons.Settings,
                                contentDescription = "Cài đặt & BYOK",
                                tint = if (ui.destination == AppDestination.SETTINGS) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                )
            }
        ) { padding ->
            Box(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
            ) {
                when (ui.destination) {
                    AppDestination.CHAT -> ChatScreen(
                        ui = ui,
                        messages = messages,
                        masteryList = mastery,
                        voiceState = voiceState,
                        onInputChange = vm::input,
                        onSend = vm::send,
                        onPickGallery = { imagePicker.launch("image/*") },
                        onCaptureCamera = { cameraPreviewLauncher.launch(null) },
                        onClearAttachment = vm::clearAttachment,
                        onQuickVoiceToText = {
                            if (vm.voiceController.checkMicPermission()) {
                                runCatching {
                                    speechLauncher.launch(
                                        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "vi-VN")
                                        }
                                    )
                                }
                            } else {
                                pendingVoiceOverlayLaunch = false
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onOpenLiveVoiceTutor = {
                            if (vm.voiceController.checkMicPermission()) {
                                vm.openLiveVoiceTutor()
                            } else {
                                pendingVoiceOverlayLaunch = true
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onToggleSpeakMessage = { msg ->
                            vm.voiceController.toggleSpeakMessage(msg.id, msg.content)
                        },
                        onInstallVietnameseTts = {
                            runCatching { context.startActivity(vm.voiceController.buildInstallTtsDataIntent()) }
                                .onFailure {
                                    runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                }
                        },
                        onDismissTtsWarning = {
                            vm.voiceController.dismissTtsWarning()
                        },
                        onSaveFormula = vm::saveFormula,
                        savedFormulas = savedFormulas
                    )

                    AppDestination.GRAPH -> KnowledgeGraphScreen(
                        masteryList = mastery,
                        activeNodeId = ui.selectedNode,
                        onSelectNode = vm::selectNodeAndStartLesson
                    )

                    AppDestination.ERRORS -> ErrorNotebookScreen(
                        errors = errors,
                        onPracticeError = vm::practiceError,
                        onToggleResolved = vm::toggleErrorResolved
                    )

                    AppDestination.FORMULAS -> CoreFormulasScreen(
                        formulas = distinctSavedFormulas,
                        onRemove = vm::removeFormula
                    )

                    AppDestination.SETTINGS -> SettingsScreen(
                        config = ui.byok,
                        connectionStatus = ui.connectionStatus,
                        testingConnection = ui.testingConnection,
                        offlineModelSettings = offlineModelSettings,
                        offlineModelBusy = ui.offlineModelBusy,
                        offlineModelReadiness = ui.offlineModelReadiness,
                        bannerMessage = ui.bannerMessage,
                        onSaveAndTest = vm::saveByokAndTest,
                        onImportOfflineModel = { offlineModelPicker.launch(arrayOf("*/*")) },
                        onBrowseOfflineModels = { vm.navigate(AppDestination.BROWSE_MODELS) },
                        onOfflineModelEnabledChange = vm::setOfflineModelEnabled,
                        onRemoveOfflineModel = vm::removeOfflineModel
                    )

                    AppDestination.BROWSE_MODELS -> OfflineModelCatalogScreen(
                        state = offlineModels,
                        modelSettings = offlineModelSettings,
                        modelBusy = ui.offlineModelBusy,
                        onBack = { vm.navigate(AppDestination.SETTINGS) },
                        onRefreshCatalog = vm::refreshOfflineModelCatalog,
                        onDownload = vm::downloadOfflineModel,
                        onCancelDownload = vm::cancelOfflineModelDownload,
                        onEnableModel = vm::setOfflineModelEnabled,
                        onRemoveModel = vm::removeOfflineModel
                    )
                }
            }
        }
    }

    if (voiceState.isOverlayOpen) {
        VoiceTutorOverlay(
            nodeId = ui.selectedNode,
            voiceState = voiceState,
            onDismiss = { vm.voiceController.closeOverlay() },
            onInterruptAndListen = {
                if (vm.voiceController.checkMicPermission()) {
                    vm.voiceController.interruptAndListen()
                } else {
                    pendingVoiceOverlayLaunch = true
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onStopListeningAndSubmit = { vm.voiceController.stopListeningAndSubmitPartial() },
            onResumeLecture = { vm.voiceController.resumeRemainingLecture() },
            onReplayLatest = { vm.openLiveVoiceTutor() },
            onToggleHandsFreeBargeIn = { vm.voiceController.toggleHandsFreeBargeIn(it) },
            onManualSubmit = { vm.voiceController.submitManualOverlayQuestion(it) },
            onInstallVietnameseTts = {
                runCatching { context.startActivity(vm.voiceController.buildInstallTtsDataIntent()) }
                    .onFailure {
                        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                    }
            }
        )
    }
}
