package sh.hnet.comfychair.ui.screens

import sh.hnet.comfychair.ui.components.generate.PromptPresetButton
import sh.hnet.comfychair.ui.components.generate.PromptPresetDialogs
import sh.hnet.comfychair.ui.components.generate.PromptPresetEffects
import sh.hnet.comfychair.ui.components.generate.clearQueueWithToast
import sh.hnet.comfychair.ui.components.generate.handleGenerationResult
import sh.hnet.comfychair.ui.components.generate.openGalleryItemInViewer
import sh.hnet.comfychair.ui.components.generate.openWorkflowEditor
import sh.hnet.comfychair.ui.components.generate.rememberExpandPrompt
import sh.hnet.comfychair.ui.components.generate.rememberPromptSpellCheckEnabled
import sh.hnet.comfychair.ui.components.generate.ratioOf
import sh.hnet.comfychair.ui.components.generate.WorkflowSplitDropdown
import sh.hnet.comfychair.ui.components.generate.SmallActionIcon
import sh.hnet.comfychair.ui.components.generate.PromptCardContent
import sh.hnet.comfychair.ui.components.generate.ProgressPill
import sh.hnet.comfychair.ui.components.generate.MetaActionsRow
import sh.hnet.comfychair.ui.components.generate.GenerationScreenLayout
import sh.hnet.comfychair.ui.components.generate.GenerateWithGalleryRow
import sh.hnet.comfychair.ui.components.generate.AlbumDropdown
import sh.hnet.comfychair.repository.AlbumRepository
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sh.hnet.comfychair.MediaViewerActivity
import sh.hnet.comfychair.R
import sh.hnet.comfychair.WorkflowEditorActivity
import sh.hnet.comfychair.model.ScreenType
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.queue.JobRegistry
import sh.hnet.comfychair.ui.components.AppMenuDropdown
import sh.hnet.comfychair.ui.theme.Dimensions
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.ui.components.GenerationButton
import sh.hnet.comfychair.ui.components.PromptLibraryDialog
import sh.hnet.comfychair.ui.components.PromptPresetDialog
import sh.hnet.comfychair.ui.components.shared.PromptPresetDropdown
import sh.hnet.comfychair.ui.components.shared.rememberSpellCheckVisualTransformation
import sh.hnet.comfychair.ui.components.config.ConfigBottomSheetContent
import sh.hnet.comfychair.ui.components.config.UnifiedCallbacks
import sh.hnet.comfychair.ui.components.config.toBottomSheetConfig
import sh.hnet.comfychair.ui.components.VideoPlayer
import sh.hnet.comfychair.util.VideoUtils
import sh.hnet.comfychair.viewmodel.ContentType
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import sh.hnet.comfychair.viewmodel.PromptPresetEvent
import sh.hnet.comfychair.viewmodel.PromptPresetViewModel
import sh.hnet.comfychair.viewmodel.TextToVideoEvent
import sh.hnet.comfychair.viewmodel.TextToVideoViewModel
import sh.hnet.comfychair.viewmodel.MediaViewerItem
import sh.hnet.comfychair.ui.components.generate.RecentResultsStrip
import sh.hnet.comfychair.ui.components.generate.ModeMenuButton

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextToVideoScreen(
    generationViewModel: GenerationViewModel,
    textToVideoViewModel: TextToVideoViewModel,
    onNavigateToSettings: () -> Unit,
    onLogout: () -> Unit,
    presetViewModel: PromptPresetViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    // State and effects
    // Collect state
    val generationState by generationViewModel.generationState.collectAsState()
    val uiState by textToVideoViewModel.uiState.collectAsState()
    val presetUiState by presetViewModel.uiState.collectAsState()
    val queueState by JobRegistry.queueState.collectAsState()
    val isConnecting by ConnectionManager.isConnecting.collectAsState()

    // Check if THIS screen owns the currently executing job (for progress bar)
    val isThisScreenExecuting = queueState.executingOwnerId == TextToVideoViewModel.OWNER_ID

    // Check offline mode
    val isOfflineMode = remember { AppSettings.isOfflineMode(context) }
    val spellCheckEnabled = rememberPromptSpellCheckEnabled()
    val positivePromptTransformation = rememberSpellCheckVisualTransformation(
        text = uiState.positivePrompt,
        enabled = spellCheckEnabled
    )
    var promptFocused by remember { mutableStateOf(false) }
    val expandPrompt = rememberExpandPrompt(promptFocused)

    var showOptionsSheet by remember { mutableStateOf(false) }

    // Track screen visibility for video playback control
    // This prevents video from rendering over navigation transitions
    var isScreenVisible by remember { mutableStateOf(true) }

    // Video URI from ViewModel state
    val videoUri = uiState.currentVideoUri

    val configSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Observe lifecycle to control video playback during navigation transitions
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            isScreenVisible = event.targetState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // Initialize ViewModel
    LaunchedEffect(Unit) {
        generationViewModel.getClient()?.let { client ->
            textToVideoViewModel.initialize(context, client)
        }
        presetViewModel.initialize(context, ScreenType.TEXT_TO_VIDEO)

        // Check if there's a pending generation that may have completed while we were away
        if (generationViewModel.generationState.value.isGenerating &&
            generationViewModel.generationState.value.ownerId == TextToVideoViewModel.OWNER_ID) {
            generationViewModel.checkServerForCompletion { _, _ -> }
        }
    }

    // Register event handler when screen is active
    DisposableEffect(Unit) {
        textToVideoViewModel.startListening(generationViewModel)
        onDispose {
            textToVideoViewModel.stopListening(generationViewModel)
        }
    }

    // Handle when a NEW job starts executing for this screen
    // Using both executingPromptId and executingOwnerId as keys handles the race condition
    // where execution_start arrives before job registration (owner becomes known later)
    LaunchedEffect(queueState.executingPromptId, queueState.executingOwnerId) {
        val promptId = queueState.executingPromptId
        if (queueState.executingOwnerId == TextToVideoViewModel.OWNER_ID && promptId != null) {
            textToVideoViewModel.clearPreviewForExecution(promptId)
            textToVideoViewModel.startListening(generationViewModel)
        }
    }

    // Event handling
    LaunchedEffect(Unit) {
        textToVideoViewModel.events.collect { event ->
            when (event) {
                is TextToVideoEvent.ShowToast -> {
                    Toast.makeText(context, context.getString(event.messageResId), Toast.LENGTH_SHORT).show()
                }
                is TextToVideoEvent.ShowToastMessage -> {
                    Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Preset refresh on resume + preset event handling
    PromptPresetEffects(
        presetViewModel = presetViewModel,
        onPresetApplied = { textToVideoViewModel.onPositivePromptChange(it) },
        onResetPrompt = { textToVideoViewModel.resetPromptToDefault() }
    )

    // ---------- Pieces ----------

    // Album new videos go into (shared with the other modes and the gallery)
    LaunchedEffect(Unit) { AlbumRepository.ensureLoaded(context) }
    val albums by AlbumRepository.albums.collectAsState()
    val currentAlbumId by AlbumRepository.targetAlbumId.collectAsState()
    val currentAlbum = albums.firstOrNull { it.id == currentAlbumId }

    val progressVisible = isThisScreenExecuting && generationState.maxProgress > 0 && generationState.progress > 0
    val batchLabel = if (queueState.batchTotal > 0) "${queueState.completedInBatch}/${queueState.batchTotal}" else null

    fun generate(front: Boolean) {
        val workflowJson = textToVideoViewModel.prepareWorkflow()
        if (workflowJson == null) {
            Toast.makeText(context, context.getString(R.string.error_failed_load_workflow), Toast.LENGTH_SHORT).show()
            return
        }
        generationViewModel.startGeneration(
            workflowJson,
            TextToVideoViewModel.OWNER_ID,
            ContentType.VIDEO,
            front = front
        ) { success, promptId, errorMessage ->
            handleGenerationResult(context, success, promptId, errorMessage)
        }
    }

    // Preview card follows the video size (falls back to the live preview, then 16:9)
    val previewRatio = ratioOf(uiState.width, uiState.height)
        ?: uiState.previewBitmap?.let { it.width.toFloat() / it.height }
        ?: (16f / 9f)
    val videoInfo = "${uiState.width}×${uiState.height} · ${uiState.length}f · ${uiState.fps}fps"

    // ---------- Layout ----------

    GenerationScreenLayout(
        expandPrompt = expandPrompt,
        previewRatio = previewRatio,
        onPreviewClick = videoUri?.let { uri ->
            {
                context.startActivity(
                    MediaViewerActivity.createSingleVideoIntent(
                        context = context,
                        videoUri = uri,
                        hostname = generationViewModel.getHostname(),
                        port = generationViewModel.getPort()
                    )
                )
            }
        },
        progress = { m, translucent ->
            ProgressPill(
                generationState.progress, generationState.maxProgress, m,
                translucent = translucent, active = progressVisible, label = batchLabel
            )
        },
        workflowDropdown = { m ->
            WorkflowSplitDropdown(
                workflows = uiState.availableWorkflows.map { it.name },
                selected = uiState.selectedWorkflow,
                onSelect = textToVideoViewModel::onWorkflowChange,
                onSettings = { showOptionsSheet = true },
                settingsDescription = stringResource(R.string.button_options),
                modifier = m
            )
        },
        albumDropdown = {
            AlbumDropdown(albums = albums, selectedId = currentAlbumId, onSelect = { AlbumRepository.selectTarget(it) })
        },
        serverMenu = {
            AppMenuDropdown(onSettings = onNavigateToSettings, onLogout = onLogout)
        },
        previewContent = {
            when {
                // Live preview during generation
                uiState.previewBitmap != null -> Image(
                    bitmap = uiState.previewBitmap!!.asImageBitmap(),
                    contentDescription = stringResource(R.string.content_description_preview),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
                videoUri != null -> VideoPlayer(
                    videoUri = videoUri,
                    modifier = Modifier.fillMaxSize(),
                    isActive = isScreenVisible
                )
            }
        },
        belowPreview = {
            MetaActionsRow(info = videoInfo) {
                SmallActionIcon(Icons.Default.Save, stringResource(R.string.button_save_to_gallery), videoUri != null) {
                    videoUri?.let { uri ->
                        scope.launch { VideoUtils.saveVideoToGallery(context, uri, VideoUtils.GalleryPrefix.TEXT_TO_VIDEO) }
                    }
                }
                SmallActionIcon(Icons.Default.Share, stringResource(R.string.button_share), videoUri != null) {
                    videoUri?.let { VideoUtils.shareVideo(context, it) }
                }
            }
            RecentResultsStrip(
                selectedKey = null,
                onSelect = { item -> openGalleryItemInViewer(context, generationViewModel, item) },
                showGalleryButton = false,
                album = currentAlbum
            )
        },
        prompt = { fill ->
            PromptCardContent(
                value = uiState.positivePrompt,
                onValueChange = {
                    textToVideoViewModel.onPositivePromptChange(it)
                    presetViewModel.clearActivePreset()
                },
                fill = fill,
                onFocusChanged = { promptFocused = it },
                autoCorrect = spellCheckEnabled,
                visualTransformation = positivePromptTransformation,
                presetButton = { PromptPresetButton(presetViewModel, presetUiState, uiState.positivePrompt) }
            )
        },
        generateRow = {
            GenerateWithGalleryRow {
                GenerationButton(
                    queueSize = queueState.totalQueueSize,
                    isExecuting = queueState.isExecuting,
                    isEnabled = textToVideoViewModel.hasValidConfiguration() && uiState.positivePrompt.isNotBlank(),
                    isOfflineMode = isOfflineMode,
                    isFetching = uiState.isFetching,
                    isConnecting = isConnecting,
                    onGenerate = { generate(front = false) },
                    onCancelCurrent = { generationViewModel.cancelGeneration { } },
                    onAddToFrontOfQueue = { generate(front = true) },
                    onClearQueue = { clearQueueWithToast(context, generationViewModel) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    )

    // Options bottom sheet
    if (showOptionsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showOptionsSheet = false },
            sheetState = configSheetState,
            contentWindowInsets = { WindowInsets.safeDrawing }
        ) {
            val callbacks = remember(textToVideoViewModel) {
                UnifiedCallbacks(
                    onWorkflowChange = textToVideoViewModel::onWorkflowChange,
                    onViewWorkflow = {
                        openWorkflowEditor(context, uiState.availableWorkflows.find { it.name == uiState.selectedWorkflow }?.id)
                    },
                    onNegativePromptChange = textToVideoViewModel::onNegativePromptChange,
                    // Single-model patterns
                    onCheckpointChange = textToVideoViewModel::onCheckpointChange,
                    onUnetChange = textToVideoViewModel::onUnetChange,
                    onMandatoryLoraChange = textToVideoViewModel::onMandatoryLoraChange,
                    // Dual-model patterns
                    onHighnoiseUnetChange = textToVideoViewModel::onHighnoiseUnetChange,
                    onLownoiseUnetChange = textToVideoViewModel::onLownoiseUnetChange,
                    onHighnoiseLoraChange = textToVideoViewModel::onHighnoiseLoraChange,
                    onLownoiseLoraChange = textToVideoViewModel::onLownoiseLoraChange,
                    onVaeChange = textToVideoViewModel::onVaeChange,
                    onClipChange = textToVideoViewModel::onClipChange,
                    onClip1Change = textToVideoViewModel::onClip1Change,
                    onClip2Change = textToVideoViewModel::onClip2Change,
                    onClip3Change = textToVideoViewModel::onClip3Change,
                    onClip4Change = textToVideoViewModel::onClip4Change,
                    onTextEncoderChange = textToVideoViewModel::onTextEncoderChange,
                    onLatentUpscaleModelChange = textToVideoViewModel::onLatentUpscaleModelChange,
                    onWidthChange = textToVideoViewModel::onWidthChange,
                    onHeightChange = textToVideoViewModel::onHeightChange,
                    onMegapixelsChange = textToVideoViewModel::onMegapixelsChange,
                    onLengthChange = textToVideoViewModel::onLengthChange,
                    onFpsChange = textToVideoViewModel::onFpsChange,
                    onStepsChange = textToVideoViewModel::onStepsChange,
                    onCfgChange = textToVideoViewModel::onCfgChange,
                    onSamplerChange = textToVideoViewModel::onSamplerChange,
                    onSchedulerChange = textToVideoViewModel::onSchedulerChange,
                    onRandomSeedToggle = textToVideoViewModel::onRandomSeedToggle,
                    onSeedChange = textToVideoViewModel::onSeedChange,
                    onRandomizeSeed = textToVideoViewModel::onRandomizeSeed,
                    onDenoiseChange = textToVideoViewModel::onDenoiseChange,
                    onBatchSizeChange = textToVideoViewModel::onBatchSizeChange,
                    onUpscaleMethodChange = textToVideoViewModel::onUpscaleMethodChange,
                    onScaleByChange = textToVideoViewModel::onScaleByChange,
                    onStopAtClipLayerChange = textToVideoViewModel::onStopAtClipLayerChange,
                    // Primary LoRA chain (for single-model workflows like LTX 2.0)
                    onAddLora = textToVideoViewModel::onAddLora,
                    onRemoveLora = textToVideoViewModel::onRemoveLora,
                    onLoraNameChange = textToVideoViewModel::onLoraNameChange,
                    onLoraStrengthChange = textToVideoViewModel::onLoraStrengthChange,
                    // Dual-model LoRA chains
                    onAddHighnoiseLora = textToVideoViewModel::onAddHighnoiseLora,
                    onRemoveHighnoiseLora = textToVideoViewModel::onRemoveHighnoiseLora,
                    onHighnoiseLoraNameChange = textToVideoViewModel::onHighnoiseLoraChainNameChange,
                    onHighnoiseLoraStrengthChange = textToVideoViewModel::onHighnoiseLoraChainStrengthChange,
                    onAddLownoiseLora = textToVideoViewModel::onAddLownoiseLora,
                    onRemoveLownoiseLora = textToVideoViewModel::onRemoveLownoiseLora,
                    onLownoiseLoraNameChange = textToVideoViewModel::onLownoiseLoraChainNameChange,
                    onLownoiseLoraStrengthChange = textToVideoViewModel::onLownoiseLoraChainStrengthChange
                )
            }
            val bottomSheetConfig = remember(uiState, callbacks) {
                uiState.toBottomSheetConfig(callbacks)
            }
            ConfigBottomSheetContent(
                config = bottomSheetConfig,
                workflowName = uiState.selectedWorkflow,
                spellCheckEnabled = spellCheckEnabled
            )
        }
    }

    // Prompt library and preset save/edit dialogs
    PromptPresetDialogs(presetViewModel, presetUiState)
}
