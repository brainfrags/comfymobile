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
import sh.hnet.comfychair.ui.components.generate.GenerateWithGalleryRow
import sh.hnet.comfychair.ui.components.generate.GenerationScreenLayout
import sh.hnet.comfychair.ui.components.generate.MetaActionsRow
import sh.hnet.comfychair.ui.components.generate.PromptCardContent
import sh.hnet.comfychair.repository.GalleryRepository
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import sh.hnet.comfychair.ui.components.generate.SmallActionIcon
import sh.hnet.comfychair.ui.components.generate.LocalMainNav
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import sh.hnet.comfychair.MediaViewerActivity
import sh.hnet.comfychair.ui.components.generate.AlbumDropdown
import sh.hnet.comfychair.ui.components.generate.WorkflowSplitDropdown
import sh.hnet.comfychair.repository.AlbumRepository
import sh.hnet.comfychair.viewmodel.ViewerHandoff
import sh.hnet.comfychair.R
import sh.hnet.comfychair.ui.components.generate.ratioOf
import sh.hnet.comfychair.ui.components.generate.FitAspectBox
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.runtime.saveable.rememberSaveable
import sh.hnet.comfychair.ui.components.shared.ResolutionPresetRow
import sh.hnet.comfychair.WorkflowEditorActivity
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.model.ScreenType
import sh.hnet.comfychair.queue.JobRegistry
import sh.hnet.comfychair.ui.components.AppMenuDropdown
import sh.hnet.comfychair.ui.components.PromptLibraryDialog
import sh.hnet.comfychair.ui.components.PromptPresetDialog
import sh.hnet.comfychair.ui.components.shared.PromptPresetDropdown
import sh.hnet.comfychair.ui.components.shared.rememberSpellCheckVisualTransformation
import sh.hnet.comfychair.ui.theme.Dimensions
import sh.hnet.comfychair.ui.components.config.ConfigBottomSheetContent
import sh.hnet.comfychair.ui.components.config.UnifiedCallbacks
import sh.hnet.comfychair.ui.components.config.toBottomSheetConfig
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.ui.components.GenerationButton
import sh.hnet.comfychair.viewmodel.ConnectionStatus
import sh.hnet.comfychair.viewmodel.GenerationViewModel
import sh.hnet.comfychair.viewmodel.PromptPresetEvent
import sh.hnet.comfychair.viewmodel.PromptPresetViewModel
import sh.hnet.comfychair.viewmodel.TextToImageEvent
import sh.hnet.comfychair.viewmodel.TextToImageViewModel
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.comfychair.cache.MediaCache
import sh.hnet.comfychair.storage.LocalGalleryStore
import sh.hnet.comfychair.util.MetadataParser
import sh.hnet.comfychair.util.PngMetadataExtractor
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.viewmodel.MediaViewerItem
import sh.hnet.comfychair.ui.components.generate.Brand
import sh.hnet.comfychair.ui.components.generate.GenCard
import sh.hnet.comfychair.ui.components.generate.ModeMenuButton
import sh.hnet.comfychair.ui.components.generate.ModeTabs
import sh.hnet.comfychair.ui.components.generate.PillChip
import sh.hnet.comfychair.ui.components.generate.ProgressPill
import sh.hnet.comfychair.ui.components.generate.RecentResultsStrip
import sh.hnet.comfychair.ui.components.generate.StatusDot
import sh.hnet.comfychair.ui.components.generate.metaText

/**
 * Text-to-Image generation screen
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextToImageScreen(
    generationViewModel: GenerationViewModel,
    textToImageViewModel: TextToImageViewModel,
    onNavigateToSettings: () -> Unit,
    onLogout: () -> Unit
) {
    val context = LocalContext.current

    // Prompt preset ViewModel
    val presetViewModel: PromptPresetViewModel = viewModel()

    // State and effects
    // Initialize ViewModels
    LaunchedEffect(Unit) {
        val client = generationViewModel.getClient()
        if (client != null) {
            textToImageViewModel.initialize(context, client)
        }
        presetViewModel.initialize(context, ScreenType.TEXT_TO_IMAGE)
    }

    // Collect state
    val generationState by generationViewModel.generationState.collectAsState()
    val connectionStatus by generationViewModel.connectionStatus.collectAsState()
    val uiState by textToImageViewModel.uiState.collectAsState()
    val queueState by JobRegistry.queueState.collectAsState()
    val isConnecting by ConnectionManager.isConnecting.collectAsState()
    val presetUiState by presetViewModel.uiState.collectAsState()

    // Check if THIS screen owns the currently executing job (for progress bar)
    val isThisScreenExecuting = queueState.executingOwnerId == TextToImageViewModel.OWNER_ID

    // Check offline mode
    val isOfflineMode = remember { AppSettings.isOfflineMode(context) }
    val spellCheckEnabled = rememberPromptSpellCheckEnabled()
    val positivePromptTransformation = rememberSpellCheckVisualTransformation(
        text = uiState.positivePrompt,
        enabled = spellCheckEnabled
    )
    var promptFocused by remember { mutableStateOf(false) }
    val expandPrompt = rememberExpandPrompt(promptFocused)

    // Fetch models when connected
    LaunchedEffect(connectionStatus) {
        if (connectionStatus == ConnectionStatus.CONNECTED) {
            textToImageViewModel.fetchModels()
        }
    }

    // Register event handler when screen is active
    DisposableEffect(Unit) {
        textToImageViewModel.startListening(generationViewModel)
        onDispose {
            textToImageViewModel.stopListening(generationViewModel)
        }
    }

    // Handle when a NEW job starts executing for this screen
    // Using both executingPromptId and executingOwnerId as keys handles the race condition
    // where execution_start arrives before job registration (owner becomes known later)
    LaunchedEffect(queueState.executingPromptId, queueState.executingOwnerId) {
        val promptId = queueState.executingPromptId
        if (queueState.executingOwnerId == TextToImageViewModel.OWNER_ID && promptId != null) {
            textToImageViewModel.clearPreviewForExecution(promptId)
            textToImageViewModel.startListening(generationViewModel)
        }
    }

    // Event handling
    LaunchedEffect(Unit) {
        textToImageViewModel.events.collect { event ->
            when (event) {
                is TextToImageEvent.ShowToast -> {
                    Toast.makeText(context, context.getString(event.messageResId), Toast.LENGTH_SHORT).show()
                }
                is TextToImageEvent.ShowToastMessage -> {
                    Toast.makeText(context, event.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Preset refresh on resume + preset event handling
    PromptPresetEffects(
        presetViewModel = presetViewModel,
        onPresetApplied = { textToImageViewModel.onPositivePromptChange(it) },
        onResetPrompt = { textToImageViewModel.resetPromptToDefault() }
    )

    // UI composition
    var showOptionsBottomSheet by remember { mutableStateOf(false) }
    val optionsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    // Settings (shared by the options sheet and the wide-screen side panel)
    val callbacks = remember(textToImageViewModel) {
        UnifiedCallbacks(
            onWorkflowChange = textToImageViewModel::onWorkflowChange,
            onViewWorkflow = {
                openWorkflowEditor(
                    context,
                    textToImageViewModel.uiState.value.availableWorkflows
                        .find { it.name == textToImageViewModel.uiState.value.selectedWorkflow }?.id
                )
            },
            onNegativePromptChange = textToImageViewModel::onNegativePromptChange,
            onCheckpointChange = textToImageViewModel::onCheckpointChange,
            onUnetChange = textToImageViewModel::onUnetChange,
            onVaeChange = textToImageViewModel::onVaeChange,
            onClipChange = textToImageViewModel::onClipChange,
            onClip1Change = textToImageViewModel::onClip1Change,
            onClip2Change = textToImageViewModel::onClip2Change,
            onClip3Change = textToImageViewModel::onClip3Change,
            onClip4Change = textToImageViewModel::onClip4Change,
            onTextEncoderChange = textToImageViewModel::onTextEncoderChange,
            onLatentUpscaleModelChange = textToImageViewModel::onLatentUpscaleModelChange,
            onMandatoryLoraChange = textToImageViewModel::onMandatoryLoraChange,
            onWidthChange = textToImageViewModel::onWidthChange,
            onHeightChange = textToImageViewModel::onHeightChange,
            onStepsChange = textToImageViewModel::onStepsChange,
            onCfgChange = textToImageViewModel::onCfgChange,
            onSamplerChange = textToImageViewModel::onSamplerChange,
            onSchedulerChange = textToImageViewModel::onSchedulerChange,
            onRandomSeedToggle = textToImageViewModel::onRandomSeedToggle,
            onSeedChange = textToImageViewModel::onSeedChange,
            onRandomizeSeed = textToImageViewModel::onRandomizeSeed,
            onDenoiseChange = textToImageViewModel::onDenoiseChange,
            onBatchSizeChange = textToImageViewModel::onBatchSizeChange,
            onUpscaleMethodChange = textToImageViewModel::onUpscaleMethodChange,
            onScaleByChange = textToImageViewModel::onScaleByChange,
            onStopAtClipLayerChange = textToImageViewModel::onStopAtClipLayerChange,
            onAddLora = textToImageViewModel::onAddLora,
            onRemoveLora = textToImageViewModel::onRemoveLora,
            onLoraNameChange = textToImageViewModel::onLoraNameChange,
            onLoraStrengthChange = textToImageViewModel::onLoraStrengthChange
        )
    }
    val bottomSheetConfig = remember(uiState, callbacks) { uiState.toBottomSheetConfig(callbacks) }

    // "Reuse prompt" from the media viewer
    LaunchedEffect(Unit) {
        ViewerHandoff.pending.collect { request ->
            if (request is ViewerHandoff.Request.ReusePrompt) {
                textToImageViewModel.onPositivePromptChange(request.positive)
                request.negative?.let { textToImageViewModel.onNegativePromptChange(it) }
                presetViewModel.clearActivePreset()
                ViewerHandoff.consume(request)
            } else if (request is ViewerHandoff.Request.ReuseAll) {
                textToImageViewModel.applyGenerationMetadata(request.metadata)
                presetViewModel.clearActivePreset()
                ViewerHandoff.consume(request)
            }
        }
    }

    // Album new images go into (shared with the gallery)
    LaunchedEffect(Unit) { AlbumRepository.ensureLoaded(context) }
    val albums by AlbumRepository.albums.collectAsState()
    val currentAlbumId by AlbumRepository.targetAlbumId.collectAsState()
    val currentAlbum = albums.firstOrNull { it.id == currentAlbumId }

    // Which recent result is shown in the preview (null = latest generation)
    var selectedRecent by remember { mutableStateOf<GalleryItem?>(null) }
    var recentJob by remember { mutableStateOf<Job?>(null) }

    fun generate(front: Boolean) {
        if (!textToImageViewModel.hasValidConfiguration()) return
        val workflowJson = textToImageViewModel.prepareWorkflowJson()
        if (workflowJson == null) {
            Toast.makeText(context, context.getString(R.string.error_failed_load_workflow), Toast.LENGTH_SHORT).show()
            return
        }
        selectedRecent = null
        textToImageViewModel.showLivePreview()
        generationViewModel.startGeneration(workflowJson, TextToImageViewModel.OWNER_ID, front = front) { success, promptId, errorMessage ->
            handleGenerationResult(context, success, promptId, errorMessage)
        }
    }

    fun showRecent(item: GalleryItem) {
        if (item.isVideo) {
            openGalleryItemInViewer(context, generationViewModel, item)
            return
        }
        selectedRecent = item
        // Only the last one tapped: an earlier one that loads slower must not replace it
        recentJob?.cancel()
        recentJob = scope.launch {
            val bitmap = MediaCache.fetchImage(item.toCacheKey(), item.subfolder, item.type)
            if (selectedRecent != item) return@launch
            if (bitmap != null) {
                textToImageViewModel.showGalleryImage(bitmap, item)
            } else {
                selectedRecent = null
                Toast.makeText(context, R.string.error_image_not_ready, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // A new result replaced the shown one: that one is no longer selected
    LaunchedEffect(uiState.currentImagePromptId) {
        val shown = uiState.currentImagePromptId ?: return@LaunchedEffect
        if (selectedRecent != null && selectedRecent?.promptId != shown) selectedRecent = null
    }

    // A recent result deleted from the gallery must not stay selected
    val trashedItems by GalleryRepository.getInstance().trashedItems.collectAsState()
    LaunchedEffect(trashedItems) {
        val shown = selectedRecent ?: return@LaunchedEffect
        if (trashedItems.any { it.toCacheKey() == shown.toCacheKey() }) selectedRecent = null
    }

    // "Copy settings": load the generation record of the shown image back into the form
    fun copySettings() {
        scope.launch {
            val meta = withContext(Dispatchers.IO) {
                val serverId = ConnectionManager.currentServerId
                // By prompt: the file may have been moved, and its name given to another image
                val item = selectedRecent ?: uiState.currentImagePromptId?.let { id ->
                    GalleryRepository.getInstance().galleryItems.value.firstOrNull { it.promptId == id }
                }
                val json: String? = if (item != null) {
                    LocalGalleryStore.localFile(context, serverId, item.toCacheKey())
                        ?.let { PngMetadataExtractor.extractPromptMetadata(it.readBytes()) }
                        ?: LocalGalleryStore.loadGenerationRecord(context, serverId, item.promptId)
                } else {
                    val name = uiState.currentImageFilename
                    val client = ConnectionManager.clientOrNull
                    if (name != null && client != null) {
                        kotlin.coroutines.suspendCoroutine { cont ->
                            client.fetchRawBytes(name, uiState.currentImageSubfolder ?: "", uiState.currentImageType ?: "output") { b, _ ->
                                cont.resumeWith(Result.success(b?.let { PngMetadataExtractor.extractPromptMetadata(it) }))
                            }
                        }
                    } else null
                }
                json?.let { MetadataParser.parseWorkflowJson(it) }
            }
            if (meta == null) {
                Toast.makeText(context, R.string.msg_no_generation_info, Toast.LENGTH_SHORT).show()
                return@launch
            }
            meta.positivePrompt?.let { textToImageViewModel.onPositivePromptChange(it) }
            meta.negativePrompt?.let { textToImageViewModel.onNegativePromptChange(it) }
            meta.steps?.let { textToImageViewModel.onStepsChange(it.toString()) }
            meta.cfg?.let { textToImageViewModel.onCfgChange(it.toString()) }
            meta.sampler?.let { textToImageViewModel.onSamplerChange(it) }
            meta.seed?.let {
                if (textToImageViewModel.uiState.value.randomSeed) textToImageViewModel.onRandomSeedToggle()
                textToImageViewModel.onSeedChange(it.toString())
            }
            Toast.makeText(context, R.string.msg_settings_copied, Toast.LENGTH_SHORT).show()
        }
    }

    val caps = uiState.capabilities
    val connected = connectionStatus == ConnectionStatus.CONNECTED
    val progressVisible = isThisScreenExecuting && generationState.maxProgress > 0 && generationState.progress > 0

    val metaInfo = metaText(uiState.previewBitmap, if (uiState.randomSeed) null else uiState.seed, uiState.selectedWorkflow.ifEmpty { null })

    // ---------- Pieces ----------

    val serverMenu: @Composable () -> Unit = {
        Box {
            AppMenuDropdown(onSettings = onNavigateToSettings, onLogout = onLogout)
            StatusDot(connected, Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp))
        }
    }

    // Workflow name + chevron, with the workflow settings button as the right part
    val workflowDropdown: @Composable (Modifier) -> Unit = { m ->
        WorkflowSplitDropdown(
            workflows = uiState.availableWorkflows.map { it.name },
            selected = uiState.selectedWorkflow,
            onSelect = textToImageViewModel::onWorkflowChange,
            onSettings = { showOptionsBottomSheet = true },
            settingsDescription = stringResource(R.string.button_options),
            modifier = m
        )
    }

    val albumDropdown: @Composable () -> Unit = {
        AlbumDropdown(
            albums = albums,
            selectedId = currentAlbumId,
            onSelect = { AlbumRepository.selectTarget(it) }
        )
    }

    // Loading UI: ring = steps of the running image; text = finished images / images in this batch
    val batchLabel = if (queueState.batchTotal > 0) "${queueState.completedInBatch}/${queueState.batchTotal}" else null

    // Save / share / copy settings as small icons; always shown, greyed out until there is an image
    val imageActions: @Composable () -> Unit = {
        val hasImage = uiState.previewBitmap != null
        SmallActionIcon(Icons.Default.Save, stringResource(R.string.button_save), hasImage) {
            textToImageViewModel.saveToGallery { success ->
                val messageRes = if (success) R.string.msg_image_saved_to_gallery else R.string.error_save_image
                Toast.makeText(context, context.getString(messageRes), Toast.LENGTH_SHORT).show()
            }
        }
        SmallActionIcon(Icons.Default.Share, stringResource(R.string.button_share), hasImage) {
            textToImageViewModel.getShareIntent()?.let { intent ->
                context.startActivity(android.content.Intent.createChooser(intent, context.getString(R.string.share_image)))
            }
        }
        SmallActionIcon(Icons.Default.ContentCopy, stringResource(R.string.button_copy_settings), hasImage) { copySettings() }
    }


    // Portrait / Square / Landscape
    val ratioRow: @Composable () -> Unit = {
        if (caps.hasWidth && caps.hasHeight) {
            ResolutionPresetRow(
                width = uiState.width,
                height = uiState.height,
                onSelect = { w, h ->
                    textToImageViewModel.onWidthChange(w.toString())
                    textToImageViewModel.onHeightChange(h.toString())
                }
            )
        }
    }

    // Opens the preview full screen; swipe to move through the gallery.
    // While generating, the preview is a live image, so it is not matched to a gallery item.
    val openPreviewViewer: () -> Unit = {
        uiState.previewBitmap?.let { bitmap ->
            val live = isThisScreenExecuting && selectedRecent == null
            context.startActivity(
                MediaViewerActivity.createPreviewIntent(
                    context = context,
                    hostname = generationViewModel.getHostname(),
                    port = generationViewModel.getPort(),
                    bitmap = bitmap,
                    promptId = if (live) null else selectedRecent?.promptId ?: uiState.currentImagePromptId,
                    filename = if (live) null else selectedRecent?.filename ?: uiState.currentImageFilename,
                    subfolder = if (live) null else selectedRecent?.subfolder ?: uiState.currentImageSubfolder,
                    type = selectedRecent?.type ?: uiState.currentImageType
                )
            )
        }
    }

    // Preview card shape: the selected resolution (falls back to the shown image, then square)
    val previewRatio = (if (caps.hasWidth && caps.hasHeight) ratioOf(uiState.width, uiState.height) else null)
        ?: uiState.previewBitmap?.let { it.width.toFloat() / it.height }
        ?: 1f


    // ---------- Layout ----------

    GenerationScreenLayout(
        expandPrompt = expandPrompt,
        previewRatio = previewRatio,
        onPreviewClick = if (uiState.previewBitmap != null) openPreviewViewer else null,
        progress = { m, translucent ->
            ProgressPill(
                generationState.progress, generationState.maxProgress, m,
                translucent = translucent, active = progressVisible, label = batchLabel
            )
        },
        workflowDropdown = workflowDropdown,
        albumDropdown = albumDropdown,
        serverMenu = serverMenu,
        previewContent = {
            // Preview; its card shape follows the selected resolution
            uiState.previewBitmap?.let { bmp ->
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = stringResource(R.string.content_description_generated_image),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
            }
        },
        belowPreview = {
            // Resolution / seed / workflow info on the left, image actions on the right
            MetaActionsRow(info = if (uiState.previewBitmap != null) metaInfo else "") { imageActions() }
            RecentResultsStrip(
                selectedKey = selectedRecent?.toCacheKey()?.keyString,
                onSelect = { showRecent(it) },
                showGalleryButton = false,
                album = currentAlbum
            )
        },
        prompt = { fill ->
            PromptCardContent(
                value = uiState.positivePrompt,
                onValueChange = {
                    textToImageViewModel.onPositivePromptChange(it)
                    presetViewModel.clearActivePreset()
                },
                fill = fill,
                onFocusChanged = { promptFocused = it },
                autoCorrect = spellCheckEnabled,
                visualTransformation = positivePromptTransformation,
                presetButton = { PromptPresetButton(presetViewModel, presetUiState, uiState.positivePrompt) }
            )
        },
        settingsRow = { ratioRow() },
        generateRow = {
            GenerateWithGalleryRow {
                GenerationButton(
                    queueSize = queueState.totalQueueSize,
                    isExecuting = queueState.isExecuting,
                    isEnabled = uiState.positivePrompt.isNotBlank(),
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

    if (showOptionsBottomSheet) {
        ModalBottomSheet(
            onDismissRequest = { showOptionsBottomSheet = false },
            sheetState = optionsSheetState,
            contentWindowInsets = { WindowInsets.safeDrawing }
        ) {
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
