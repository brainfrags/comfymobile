package sh.hnet.comfychair.viewmodel

import sh.hnet.comfychair.repository.GalleryRepository
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import sh.hnet.comfychair.R
import sh.hnet.comfychair.gallery.GalleryItem
import sh.hnet.comfychair.WorkflowManager
import sh.hnet.comfychair.WorkflowType
import sh.hnet.comfychair.cache.MediaStateHolder
import sh.hnet.comfychair.connection.ConnectionFailure
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.model.LoraSelection
import sh.hnet.comfychair.model.WorkflowCapabilities
import sh.hnet.comfychair.ui.components.config.CommonGenerationState
import sh.hnet.comfychair.model.WorkflowValues
import sh.hnet.comfychair.storage.AppSettings
import sh.hnet.comfychair.ui.components.shared.WorkflowItemBase
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.util.GenerationMetadata
import sh.hnet.comfychair.util.LoraChainManager
import sh.hnet.comfychair.util.Obfuscator
import sh.hnet.comfychair.util.SeasonalPrompts
import sh.hnet.comfychair.util.ValidationUtils
import sh.hnet.comfychair.viewmodel.base.BaseGenerationViewModel
import java.io.File
import java.io.IOException

/**
 * Represents a workflow item in the unified workflow dropdown
 */
data class WorkflowItem(
    val id: String,             // Workflow ID for editor (e.g., "tti_checkpoint_sdxl")
    override val name: String,           // User-friendly workflow name (e.g., "SDXL")
    override val displayName: String,    // Display name with type prefix (e.g., "[Checkpoint] SDXL")
    val type: WorkflowType      // Workflow type for mode detection
) : WorkflowItemBase

/**
 * UI state for the Text-to-Image screen
 *
 * Architecture: Unified Field Visibility
 * - ALL workflows use the SAME set of fields
 * - Field VISIBILITY is controlled by WorkflowCapabilities (derived from placeholders)
 * - No separate checkpoint/UNET field sets - a QuadrupleCLIPLoader checkpoint workflow
 *   can use clip1-4 just like a UNET workflow
 */
data class TextToImageUiState(
    // Workflow selection
    val selectedWorkflow: String = "",
    val selectedWorkflowId: String = "",  // Workflow ID for storage
    val availableWorkflows: List<WorkflowItem> = emptyList(),

    // Workflow placeholders - detected from {{placeholder}} patterns in workflow JSON
    // Used to determine which fields should be visible in the UI
    val workflowPlaceholders: Set<String> = emptySet(),

    // Workflow capabilities (unified flags derived from placeholders)
    // Controls field visibility - ANY workflow can use ANY field if placeholder exists
    override val capabilities: WorkflowCapabilities = WorkflowCapabilities(),

    // Prompts
    val positivePrompt: String = "",
    val negativePrompt: String = "",

    // Model selections - visibility driven by capabilities (hasCheckpointName, hasUnetName, etc.)
    override val selectedCheckpoint: String = "",
    override val selectedUnet: String = "",
    override val selectedVae: String = "",
    override val selectedClip: String = "",   // For single CLIP (clip_name placeholder)
    override val selectedClip1: String = "",  // For multi-CLIP slot 1 (clip_name1 placeholder)
    override val selectedClip2: String = "",  // For multi-CLIP slot 2 (clip_name2 placeholder)
    override val selectedClip3: String = "",  // For multi-CLIP slot 3 (clip_name3 placeholder)
    override val selectedClip4: String = "",  // For multi-CLIP slot 4 (clip_name4 placeholder)
    override val selectedTextEncoder: String = "",  // For text encoder (text_encoder_name placeholder)
    override val selectedLatentUpscaleModel: String = "",  // For latent upscale model (latent_upscale_model placeholder)

    // Unified generation parameters - single set, visibility controlled by capabilities
    val width: String = "1024",
    val height: String = "1024",
    override val steps: String = "20",
    override val cfg: String = "7.0",
    override val sampler: String = "euler",
    override val scheduler: String = "normal",
    override val randomSeed: Boolean = true,
    override val seed: String = "0",
    override val denoise: String = "1.0",
    override val batchSize: String = "1",
    override val upscaleMethod: String = "nearest-exact",
    override val scaleBy: String = "1.5",
    override val stopAtClipLayer: String = "-1",

    // Unified LoRA chain - visibility controlled by capabilities.hasLora
    override val loraChain: List<LoraSelection> = emptyList(),

    // Mandatory LoRA (single selection dropdown) - visibility controlled by capabilities.hasLoraName
    override val selectedLoraName: String = "",
    val deferredLoraName: String? = null,
    override val filteredLoras: List<String>? = null,

    // Deferred model selections (for restoring after models load)
    val deferredCheckpoint: String? = null,
    val deferredUnet: String? = null,
    val deferredVae: String? = null,
    val deferredClip: String? = null,
    val deferredClip1: String? = null,
    val deferredClip2: String? = null,
    val deferredClip3: String? = null,
    val deferredClip4: String? = null,
    val deferredTextEncoder: String? = null,
    val deferredLatentUpscaleModel: String? = null,

    // Available models (loaded from server)
    override val availableCheckpoints: List<String> = emptyList(),
    override val availableUnets: List<String> = emptyList(),
    override val availableVaes: List<String> = emptyList(),
    override val availableClips: List<String> = emptyList(),
    override val availableLoras: List<String> = emptyList(),
    override val availableUpscaleMethods: List<String> = emptyList(),
    override val availableTextEncoders: List<String> = emptyList(),
    override val availableLatentUpscaleModels: List<String> = emptyList(),
    override val availableSamplers: List<String> = emptyList(),
    override val availableSchedulers: List<String> = emptyList(),

    // Workflow-specific filtered options (from actual node type)
    override val filteredCheckpoints: List<String>? = null,
    override val filteredUnets: List<String>? = null,
    override val filteredVaes: List<String>? = null,
    override val filteredClips: List<String>? = null,      // For single CLIP
    override val filteredClips1: List<String>? = null,     // For multi-CLIP slot 1
    override val filteredClips2: List<String>? = null,     // For multi-CLIP slot 2
    override val filteredClips3: List<String>? = null,     // For multi-CLIP slot 3
    override val filteredClips4: List<String>? = null,     // For multi-CLIP slot 4
    override val filteredTextEncoders: List<String>? = null,
    override val filteredLatentUpscaleModels: List<String>? = null,

    // Generated image (preview)
    val previewBitmap: Bitmap? = null,

    // Current image file info (for metadata extraction)
    /** Prompt that made the shown image, null for a live preview */
    val currentImagePromptId: String? = null,
    val currentImageFilename: String? = null,
    val currentImageSubfolder: String? = null,
    val currentImageType: String? = null,

    // Loading states
    val isLoadingModels: Boolean = false,
    val modelsLoaded: Boolean = false,
    val isFetching: Boolean = false,

    // Validation errors
    val widthError: String? = null,
    val heightError: String? = null,
    override val stepsError: String? = null,
    override val cfgError: String? = null,
    override val seedError: String? = null,
    override val denoiseError: String? = null,
    override val batchSizeError: String? = null,
    override val scaleByError: String? = null,
    override val stopAtClipLayerError: String? = null
) : CommonGenerationState

/**
 * One-time events for Text-to-Image screen
 */
sealed class TextToImageEvent {
    data class ShowToast(val messageResId: Int) : TextToImageEvent()
    data class ShowToastMessage(val message: String) : TextToImageEvent()
}

/**
 * ViewModel for the Text-to-Image screen.
 * Manages configuration state, model selection, and image generation.
 */
class TextToImageViewModel : BaseGenerationViewModel<TextToImageUiState, TextToImageEvent>() {

    override val initialState = TextToImageUiState()

    override val eventOwnerId: String
        get() = OWNER_ID

    // Constants
    companion object {
        private const val TAG = "TextToImage"
        const val OWNER_ID = "TEXT_TO_IMAGE"
        private const val PREFS_NAME = "TextToImageFragmentPrefs"

        // Global preferences (camelCase keys for BackupManager compatibility)
        private const val PREF_POSITIVE_PROMPT = "positivePrompt"
        private const val PREF_SELECTED_WORKFLOW_ID = "selectedWorkflowId"
    }

    init {
        observeTrash()

        // Observe model cache from ConnectionManager
        viewModelScope.launch {
            ConnectionManager.modelCache.collect { cache ->
                _uiState.update { state ->
                    // Apply deferred selections first, then validate or fall back to first available
                    val checkpoint = resolveModel(state.deferredCheckpoint, state.selectedCheckpoint, cache.checkpoints)
                    val unet = resolveModel(state.deferredUnet, state.selectedUnet, cache.unets)
                    val vae = resolveModel(state.deferredVae, state.selectedVae, cache.vaes)
                    val clip = resolveModel(state.deferredClip, state.selectedClip, cache.clips)
                    val clip1 = resolveModel(state.deferredClip1, state.selectedClip1, cache.clips)
                    val clip2 = resolveModel(state.deferredClip2, state.selectedClip2, cache.clips)
                    val clip3 = resolveModel(state.deferredClip3, state.selectedClip3, cache.clips)
                    val clip4 = resolveModel(state.deferredClip4, state.selectedClip4, cache.clips)
                    val textEncoder = resolveModel(state.deferredTextEncoder, state.selectedTextEncoder, cache.textEncoders)
                    val latentUpscaleModel = resolveModel(state.deferredLatentUpscaleModel, state.selectedLatentUpscaleModel, cache.latentUpscaleModels)
                    val loraName = resolveModel(state.deferredLoraName, state.selectedLoraName, cache.loras)

                    state.copy(
                        availableCheckpoints = cache.checkpoints,
                        availableUnets = cache.unets,
                        availableVaes = cache.vaes,
                        availableClips = cache.clips,
                        availableLoras = cache.loras,
                        availableUpscaleMethods = cache.upscaleMethods,
                        availableTextEncoders = cache.textEncoders,
                        availableLatentUpscaleModels = cache.latentUpscaleModels,
                        availableSamplers = cache.samplers,
                        availableSchedulers = cache.schedulers,
                        isLoadingModels = cache.isLoading,
                        modelsLoaded = cache.isLoaded,
                        // Apply validated model selections
                        selectedCheckpoint = checkpoint,
                        selectedUnet = unet,
                        selectedVae = vae,
                        selectedClip = clip,
                        selectedClip1 = clip1,
                        selectedClip2 = clip2,
                        selectedClip3 = clip3,
                        selectedClip4 = clip4,
                        selectedTextEncoder = textEncoder,
                        selectedLatentUpscaleModel = latentUpscaleModel,
                        selectedLoraName = loraName,
                        // Clear deferred values once applied
                        deferredCheckpoint = null,
                        deferredUnet = null,
                        deferredVae = null,
                        deferredClip = null,
                        deferredClip1 = null,
                        deferredClip2 = null,
                        deferredClip3 = null,
                        deferredClip4 = null,
                        deferredTextEncoder = null,
                        deferredLatentUpscaleModel = null,
                        deferredLoraName = null,
                        loraChain = LoraChainManager.filterUnavailable(state.loraChain, cache.loras)
                    )
                }
            }
        }

        // Observe workflow changes to refresh list when workflows are added/updated/deleted
        viewModelScope.launch {
            WorkflowManager.workflowsVersion.collect {
                loadWorkflows()
            }
        }
    }

    /**
     * Called after base initialization is complete.
     */
    override fun onInitialize() {
        DebugLogger.i(TAG, "Initializing")

        // Load workflows from resources
        loadWorkflows()

        // Load saved configuration
        restorePreferences()

        // Restore last generated image
        restoreLastGeneratedImage()
    }

    /**
     * Load available workflows from WorkflowManager and create unified list
     */
    private fun loadWorkflows() {
        val ctx = applicationContext ?: run {
            DebugLogger.w(TAG, "loadWorkflows: Context not available")
            return
        }

        val showBuiltIn = AppSettings.isShowBuiltInWorkflows(ctx)
        val workflows = WorkflowManager.getWorkflowsByType(WorkflowType.TTI)
            .filter { showBuiltIn || !it.isBuiltIn }

        // Create workflow list
        val unifiedWorkflows = workflows.map { workflow ->
            WorkflowItem(
                id = workflow.id,
                name = workflow.name,
                displayName = workflow.name,
                type = WorkflowType.TTI
            )
        }

        val sortedWorkflows = unifiedWorkflows.sortedBy { it.displayName }
        val currentSelection = _uiState.value.selectedWorkflow
        val selectedWorkflowItem = if (currentSelection.isEmpty())
            sortedWorkflows.firstOrNull()
        else
            sortedWorkflows.find { it.name == currentSelection } ?: sortedWorkflows.firstOrNull()

        _uiState.value = _uiState.value.copy(
            availableWorkflows = sortedWorkflows,
            selectedWorkflow = selectedWorkflowItem?.name ?: "",
            selectedWorkflowId = selectedWorkflowItem?.id ?: ""
        )

        // Reload workflow values to refresh capability flags from WorkflowDefaults
        // This is important after backup restore when workflowsVersion triggers this function
        if (selectedWorkflowItem != null) {
            loadWorkflowValues(selectedWorkflowItem)
        }
    }

    /**
     * Fetch models from the server.
     * Models are now loaded automatically via ConnectionManager on connection.
     * This method is kept for API compatibility but is effectively a no-op.
     */
    @Suppress("unused")
    fun fetchModels() {
        // Models are now loaded automatically via ConnectionManager.modelCache
        // which is observed in the init block above.
    }

    // State management

    fun onPositivePromptChange(positivePrompt: String) {
        _uiState.value = _uiState.value.copy(positivePrompt = positivePrompt)
        saveConfiguration()
    }

    fun onNegativePromptChange(negativePrompt: String) {
        _uiState.value = _uiState.value.copy(negativePrompt = negativePrompt)
        saveConfiguration()
    }

    /**
     * Reset prompt to seasonal default.
     * Clears saved positive prompt and reloads with seasonal default.
     */
    fun resetPromptToDefault() {
        val ctx = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return

        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                // Clear saved positive prompt
                val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                prefs.edit().remove("${serverId}_$PREF_POSITIVE_PROMPT").apply()
            }

            // Set prompt to seasonal default
            val defaultPrompt = SeasonalPrompts.getTextToImagePrompt()
            _uiState.update { it.copy(positivePrompt = defaultPrompt) }

            // Emit toast event
            _events.emit(TextToImageEvent.ShowToast(R.string.msg_prompt_preset_reset_success))
        }
    }

    /**
     * Unified workflow change - loads values for the new workflow
     */
    fun onWorkflowChange(workflowName: String) {
        val state = _uiState.value

        // Find workflow item
        val workflowItem = state.availableWorkflows.find { it.name == workflowName } ?: return

        DebugLogger.d(TAG, "onWorkflowChange: ${Obfuscator.workflowName(workflowName)}")

        // Save current workflow values before switching (using workflow ID)
        if (state.selectedWorkflowId.isNotEmpty()) {
            saveWorkflowValues(state.selectedWorkflowId)
        }

        // Load new workflow values (single source of truth)
        loadWorkflowValues(workflowItem)

        saveConfiguration()
    }

    // Unified model selection callbacks

    fun onCheckpointChange(checkpoint: String) {
        _uiState.value = _uiState.value.copy(selectedCheckpoint = checkpoint)
        saveConfiguration()
    }

    fun onUnetChange(unet: String) {
        _uiState.value = _uiState.value.copy(selectedUnet = unet)
        saveConfiguration()
    }

    fun onVaeChange(vae: String) {
        _uiState.value = _uiState.value.copy(selectedVae = vae)
        saveConfiguration()
    }

    fun onClipChange(clip: String) {
        _uiState.value = _uiState.value.copy(selectedClip = clip)
        saveConfiguration()
    }

    fun onClip1Change(clip: String) {
        _uiState.value = _uiState.value.copy(selectedClip1 = clip)
        saveConfiguration()
    }

    fun onClip2Change(clip: String) {
        _uiState.value = _uiState.value.copy(selectedClip2 = clip)
        saveConfiguration()
    }

    fun onClip3Change(clip: String) {
        _uiState.value = _uiState.value.copy(selectedClip3 = clip)
        saveConfiguration()
    }

    fun onClip4Change(clip: String) {
        _uiState.value = _uiState.value.copy(selectedClip4 = clip)
        saveConfiguration()
    }

    fun onTextEncoderChange(textEncoder: String) {
        _uiState.value = _uiState.value.copy(selectedTextEncoder = textEncoder)
        saveConfiguration()
    }

    fun onLatentUpscaleModelChange(model: String) {
        _uiState.value = _uiState.value.copy(selectedLatentUpscaleModel = model)
        saveConfiguration()
    }

    fun onMandatoryLoraChange(loraName: String) {
        _uiState.value = _uiState.value.copy(selectedLoraName = loraName)
        saveConfiguration()
    }

    // Unified parameter callbacks

    fun onWidthChange(width: String) {
        val error = ValidationUtils.validateDimension(width, applicationContext)
        _uiState.value = _uiState.value.copy(width = width, widthError = error)
        saveConfiguration()
    }

    fun onHeightChange(height: String) {
        val error = ValidationUtils.validateDimension(height, applicationContext)
        _uiState.value = _uiState.value.copy(height = height, heightError = error)
        saveConfiguration()
    }

    fun onStepsChange(steps: String) {
        val error = ValidationUtils.validateSteps(steps, applicationContext)
        _uiState.value = _uiState.value.copy(steps = steps, stepsError = error)
        saveConfiguration()
    }

    fun onCfgChange(cfg: String) {
        val error = ValidationUtils.validateCfg(cfg, applicationContext)
        _uiState.value = _uiState.value.copy(cfg = cfg, cfgError = error)
        saveConfiguration()
    }

    fun onSamplerChange(sampler: String) {
        _uiState.value = _uiState.value.copy(sampler = sampler)
        saveConfiguration()
    }

    fun onSchedulerChange(scheduler: String) {
        _uiState.value = _uiState.value.copy(scheduler = scheduler)
        saveConfiguration()
    }

    fun onRandomSeedToggle() {
        _uiState.value = _uiState.value.copy(randomSeed = !_uiState.value.randomSeed)
        saveConfiguration()
    }

    fun onSeedChange(seed: String) {
        val error = ValidationUtils.validateSeed(seed, applicationContext)
        _uiState.value = _uiState.value.copy(seed = seed, seedError = error)
        saveConfiguration()
    }

    fun onRandomizeSeed() {
        val randomSeed = kotlin.random.Random.nextLong(0, Long.MAX_VALUE).toString()
        _uiState.value = _uiState.value.copy(seed = randomSeed, seedError = null)
        saveConfiguration()
    }

    fun onDenoiseChange(denoise: String) {
        val error = ValidationUtils.validateDenoise(denoise, applicationContext)
        _uiState.value = _uiState.value.copy(denoise = denoise, denoiseError = error)
        saveConfiguration()
    }

    fun onBatchSizeChange(batchSize: String) {
        val error = ValidationUtils.validateBatchSize(batchSize, applicationContext)
        _uiState.value = _uiState.value.copy(batchSize = batchSize, batchSizeError = error)
        saveConfiguration()
    }

    fun onUpscaleMethodChange(method: String) {
        _uiState.value = _uiState.value.copy(upscaleMethod = method)
        saveConfiguration()
    }

    fun onScaleByChange(scaleBy: String) {
        val error = ValidationUtils.validateScaleBy(scaleBy, applicationContext)
        _uiState.value = _uiState.value.copy(scaleBy = scaleBy, scaleByError = error)
        saveConfiguration()
    }

    fun onStopAtClipLayerChange(layer: String) {
        val error = ValidationUtils.validateStopAtClipLayer(layer, applicationContext)
        _uiState.value = _uiState.value.copy(stopAtClipLayer = layer, stopAtClipLayerError = error)
        saveConfiguration()
    }

    /**
     * Use a picture's prompt and settings ("Reuse all" in the viewer): models, LoRAs, seed
     * (fixed, not random), size, steps, CFG, sampler, scheduler, denoise. A model not on the
     * server is left as it is. The workflow stays the current one.
     */
    fun applyGenerationMetadata(meta: GenerationMetadata) {
        _uiState.update { s ->
            // First name of [names] the server has (any, if the list is not loaded yet)
            fun pick(names: List<String>, options: List<String>?, current: String): String {
                val opts = options ?: emptyList()
                return names.firstOrNull { opts.isEmpty() || it in opts } ?: current
            }

            // LoRAs: the workflow's own LoRA slot takes the one it offers, the rest go in the chain
            val loraOptions = s.filteredLoras ?: s.availableLoras
            var mandatory = s.selectedLoraName
            var chainSource = meta.loras
            if (s.capabilities.hasLoraName && meta.loras.isNotEmpty()) {
                val m = meta.loras.firstOrNull { it.name == s.selectedLoraName }
                    ?: meta.loras.firstOrNull { s.filteredLoras?.contains(it.name) == true }
                if (m != null) {
                    mandatory = m.name
                    chainSource = meta.loras - m
                }
            }
            val chain = chainSource
                .filter { s.availableLoras.isEmpty() || it.name in s.availableLoras }
                .map { LoraSelection(it.name, it.strength.toFloat().coerceIn(LoraSelection.MIN_STRENGTH, LoraSelection.MAX_STRENGTH)) }

            s.copy(
                positivePrompt = meta.positivePrompt ?: s.positivePrompt,
                negativePrompt = meta.negativePrompt ?: s.negativePrompt,
                selectedCheckpoint = pick(meta.models, s.filteredCheckpoints ?: s.availableCheckpoints, s.selectedCheckpoint),
                selectedUnet = pick(meta.unets, s.filteredUnets ?: s.availableUnets, s.selectedUnet),
                selectedVae = pick(meta.vaes, s.filteredVaes ?: s.availableVaes, s.selectedVae),
                selectedLoraName = mandatory.takeIf { loraOptions.isEmpty() || it in loraOptions || it == s.selectedLoraName } ?: s.selectedLoraName,
                loraChain = if (s.capabilities.hasLora) chain else s.loraChain,
                width = meta.width?.toString() ?: s.width,
                height = meta.height?.toString() ?: s.height,
                steps = meta.steps?.toString() ?: s.steps,
                cfg = meta.cfg?.toString() ?: s.cfg,
                sampler = meta.sampler ?: s.sampler,
                scheduler = meta.scheduler ?: s.scheduler,
                denoise = meta.denoise?.toString() ?: s.denoise,
                // Same seed as the picture
                seed = meta.seed?.toString() ?: s.seed,
                randomSeed = if (meta.seed != null) false else s.randomSeed,
                widthError = null, heightError = null, stepsError = null, cfgError = null,
                seedError = null, denoiseError = null
            )
        }
        saveConfiguration()
    }

    // Unified LoRA chain management

    private fun editLoraChain(edit: (TextToImageUiState, List<LoraSelection>) -> List<LoraSelection>) {
        if (updateLoraChain({ it.loraChain }, { s, c -> s.copy(loraChain = c) }, edit)) saveConfiguration()
    }

    fun onAddLora() {
        editLoraChain { s, c -> LoraChainManager.addLora(c, s.availableLoras) }
    }

    fun onRemoveLora(index: Int) {
        editLoraChain { _, c -> LoraChainManager.removeLora(c, index) }
    }

    fun onLoraNameChange(index: Int, name: String) {
        editLoraChain { _, c -> LoraChainManager.updateLoraName(c, index, name) }
    }

    fun onLoraStrengthChange(index: Int, strength: Float) {
        editLoraChain { _, c -> LoraChainManager.updateLoraStrength(c, index, strength) }
    }

    /**
     * Update the current bitmap (e.g., from preview or final image)
     */
    fun onPreviewBitmapChange(bitmap: Bitmap?) {
        _uiState.value = _uiState.value.copy(previewBitmap = bitmap)
        bitmap?.let { saveLastGeneratedImage(it) }
    }

    // Preview management
    /**
     * Clear the preview image when starting a new generation.
     */
    /**
     * Clear preview for a specific execution. Only clears if this is a new promptId
     * to prevent duplicate clears when navigating back to the screen.
     */
    fun clearPreviewForExecution(promptId: String) {
        if (promptId == lastClearedForPromptId) {
            return // Already handled for this promptId
        }
        lastClearedForPromptId = promptId
        // Keep showing the last image until the first live preview (or the result) arrives
    }

    /**
     * Clear the preview when the image it shows is deleted from the gallery
     * (moved to the trash), so a deleted image does not stay on this screen.
     */
    private fun observeTrash() {
        viewModelScope.launch {
            GalleryRepository.getInstance().trashedItems.collect { trashed ->
                val state = _uiState.value
                val name = state.currentImageFilename ?: return@collect
                if (trashed.any { it.promptId == state.currentImagePromptId && it.filename == name }) {
                    MediaStateHolder.evict(MediaStateHolder.MediaKey.TtiPreview)
                    clearPreview()
                }
            }
        }
    }

    /** A recent result is shown: live previews of a running generation don't replace it */
    private var showingRecent = false

    /** Show an image from the gallery (recent results) in the preview. */
    fun showGalleryImage(bitmap: Bitmap, item: GalleryItem) {
        showingRecent = true
        setCurrentImage(bitmap, item.promptId, item.filename, item.subfolder, item.type)
    }

    /** Show live previews again (a new generation was started). */
    fun showLivePreview() {
        showingRecent = false
    }

    fun clearPreview() {
        lastClearedForPromptId = null // Reset tracking when manually clearing
        showingRecent = false
        _uiState.value = _uiState.value.copy(
            previewBitmap = null,
            currentImagePromptId = null,
            currentImageFilename = null,
            currentImageSubfolder = null,
            currentImageType = null
        )
    }

    /**
     * Update the current bitmap with file info for metadata extraction.
     */
    private fun setCurrentImage(bitmap: Bitmap, promptId: String, filename: String, subfolder: String, type: String) {
        _uiState.value = _uiState.value.copy(
            previewBitmap = bitmap,
            currentImagePromptId = promptId,
            currentImageFilename = filename,
            currentImageSubfolder = subfolder,
            currentImageType = type
        )
        saveLastGeneratedImage(bitmap)
    }

    // Event handling

    /**
     * Start listening for generation events from the GenerationViewModel.
     * This registers this ViewModel as the active event handler.
     */
    fun startListening(generationViewModel: GenerationViewModel) {
        generationViewModelRef = generationViewModel
        generationViewModel.registerEventHandler(OWNER_ID) { event ->
            handleGenerationEvent(event)
        }
    }

    private fun handleGenerationEvent(event: GenerationEvent) {
        when (event) {
            is GenerationEvent.PreviewImage -> {
                if (showingRecent) return
                // A live preview replaces the last image, so its file info no longer applies
                _uiState.value = _uiState.value.copy(
                    currentImagePromptId = null,
                    currentImageFilename = null,
                    currentImageSubfolder = null,
                    currentImageType = null
                )
                onPreviewBitmapChange(event.bitmap)
            }
            is GenerationEvent.ImageGenerated -> {
                val promptId = event.promptId
                DebugLogger.i(TAG, "ImageGenerated: ${Obfuscator.promptId(promptId)}")
                fetchGeneratedImage(promptId) { success ->
                    if (success) {
                        generationViewModelRef?.completeGeneration(promptId)
                    }
                }
            }
            is GenerationEvent.ConnectionLostDuringGeneration -> {
                DebugLogger.w(TAG, "ConnectionLostDuringGeneration")
                viewModelScope.launch {
                    val message = connectionLostMessage()
                    _events.emit(TextToImageEvent.ShowToastMessage(message))
                }
            }
            is GenerationEvent.Error -> {
                DebugLogger.e(TAG, "Generation error")
                viewModelScope.launch {
                    _events.emit(TextToImageEvent.ShowToastMessage(event.message))
                }
            }
            is GenerationEvent.ClearPreviewForResume -> {
                // Don't clear - keep the preview visible during navigation
                // New live previews will naturally replace the current one
            }
            else -> {}
        }
    }

    // Validation

    /**
     * Validate current configuration before generation.
     * Only checks for validation errors - model selections are optional.
     */
    override fun hasValidConfiguration(): Boolean {
        val state = _uiState.value

        if (state.positivePrompt.isBlank()) {
            return false
        }

        // Only check for validation errors in numeric fields
        return state.widthError == null &&
               state.heightError == null &&
               state.stepsError == null &&
               state.cfgError == null &&
               state.seedError == null &&
               state.denoiseError == null &&
               state.batchSizeError == null &&
               state.scaleByError == null &&
               state.stopAtClipLayerError == null
    }

    /**
     * Prepare workflow JSON for generation.
     *
     * Uses unified fields - WorkflowManager.prepareWorkflowById() only substitutes
     * placeholders that exist in the workflow JSON, so we can pass ALL selections
     * and let the placeholder replacement handle which ones are actually used.
     */
    fun prepareWorkflowJson(): String? {
        val state = _uiState.value

        DebugLogger.i(TAG, "Preparing workflow: ${Obfuscator.workflowName(state.selectedWorkflow)}")

        // Pass ALL model selections and parameters - only those with matching
        // placeholders in the workflow will be substituted
        val baseWorkflow = WorkflowManager.prepareWorkflowById(
            workflowId = state.selectedWorkflowId,
            positivePrompt = state.positivePrompt,
            negativePrompt = state.negativePrompt,
            // Model selections - workflow placeholders determine which are used
            checkpoint = state.selectedCheckpoint,
            unet = state.selectedUnet,
            vae = state.selectedVae,
            clip = state.selectedClip.takeIf { it.isNotEmpty() },
            clip1 = state.selectedClip1.takeIf { it.isNotEmpty() },
            clip2 = state.selectedClip2.takeIf { it.isNotEmpty() },
            clip3 = state.selectedClip3.takeIf { it.isNotEmpty() },
            clip4 = state.selectedClip4.takeIf { it.isNotEmpty() },
            textEncoder = state.selectedTextEncoder.takeIf { it.isNotEmpty() },
            latentUpscaleModel = state.selectedLatentUpscaleModel.takeIf { it.isNotEmpty() },
            lora = state.selectedLoraName.takeIf { it.isNotEmpty() },
            // Unified generation parameters
            width = state.width.toIntOrNull() ?: 1024,
            height = state.height.toIntOrNull() ?: 1024,
            steps = state.steps.toIntOrNull() ?: 20,
            cfg = state.cfg.toFloatOrNull() ?: 7.0f,
            samplerName = state.sampler,
            scheduler = state.scheduler,
            seed = state.seed.toLongOrNull(),
            randomSeed = state.randomSeed,
            denoise = state.denoise.toFloatOrNull(),
            batchSize = state.batchSize.toIntOrNull(),
            upscaleMethod = state.upscaleMethod.takeIf { it.isNotEmpty() },
            scaleBy = state.scaleBy.toFloatOrNull(),
            stopAtClipLayer = state.stopAtClipLayer.toIntOrNull()
        ) ?: return null

        // Inject LoRA chain if present
        return WorkflowManager.injectLoraChain(baseWorkflow, state.loraChain, WorkflowType.TTI)
    }

    /**
     * Fetch the generated image after completion
     * @param promptId The prompt ID to fetch
     * @param onComplete Callback with success boolean (true if image was fetched and set)
     */
    fun fetchGeneratedImage(promptId: String, onComplete: (success: Boolean) -> Unit) {
        val client = comfyUIClient ?: run {
            onComplete(false)
            return
        }

        _uiState.update { it.copy(isFetching = true) }

        client.fetchHistory(promptId) { historyJson ->
            if (historyJson != null) {
                try {
                    val promptData = historyJson.optJSONObject(promptId)
                    val outputs = promptData?.optJSONObject("outputs")

                    outputs?.keys()?.forEach { nodeId ->
                        val nodeOutput = outputs.getJSONObject(nodeId)
                        val images = nodeOutput.optJSONArray("images")

                        if (images != null && images.length() > 0) {
                            val imageInfo = images.getJSONObject(0)
                            val filename = imageInfo.optString("filename")
                            val subfolder = imageInfo.optString("subfolder", "")
                            val type = imageInfo.optString("type", "output")

                            // It may have been moved into its folder already
                            val file = GalleryRepository.getInstance()
                                .locate(GalleryItem(promptId, filename, subfolder, type, isVideo = false))
                            client.fetchImage(file.filename, file.subfolder, file.type) { bitmap, failureType ->
                                viewModelScope.launch {
                                    _uiState.update { it.copy(isFetching = false) }
                                    if (bitmap != null) {
                                        showingRecent = false
                                        setCurrentImage(bitmap, promptId, filename, subfolder, type)
                                        onComplete(true)
                                    } else if (failureType == ConnectionFailure.STALLED) {
                                        applicationContext?.let { ctx ->
                                            ConnectionManager.showConnectionAlert(ctx, failureType)
                                        }
                                        onComplete(false)
                                    } else {
                                        onComplete(false)
                                    }
                                }
                            }
                            return@fetchHistory
                        }
                    }
                    _uiState.update { it.copy(isFetching = false) }
                    onComplete(false)
                } catch (_: Exception) {
                    _uiState.update { it.copy(isFetching = false) }
                    onComplete(false)
                }
            } else {
                _uiState.update { it.copy(isFetching = false) }
                onComplete(false)
            }
        }
    }

    // Persistence

    /**
     * Save current workflow values to per-workflow storage.
     *
     * Saves ALL field values unconditionally - WorkflowValues is the unified storage format.
     * Uses checkpoint OR unet model field based on which is set (capabilities determine which
     * is visible in UI, so only one should be populated at a time).
     */
    private fun saveWorkflowValues(workflowId: String) {
        val storage = workflowValuesStorage ?: return
        val state = _uiState.value

        // Use workflow ID as storage key (UUID-based)
        val serverId = ConnectionManager.currentServerId ?: return

        // Load existing values to preserve nodeAttributeEdits from Workflow Editor
        val existingValues = storage.loadValues(serverId, workflowId)

        // Save unified field values - model is whichever one is set (checkpoint or unet)
        val values = WorkflowValues(
            width = state.width.toIntOrNull(),
            height = state.height.toIntOrNull(),
            steps = state.steps.toIntOrNull(),
            cfg = state.cfg.toFloatOrNull(),
            samplerName = state.sampler,
            scheduler = state.scheduler,
            negativePrompt = state.negativePrompt.takeIf { it.isNotEmpty() },
            // Save checkpoint OR unet - whichever is set (capabilities control which is visible)
            model = state.selectedCheckpoint.takeIf { it.isNotEmpty() }
                ?: state.selectedUnet.takeIf { it.isNotEmpty() },
            // Save ALL model selections unconditionally
            vaeModel = state.selectedVae.takeIf { it.isNotEmpty() },
            clipModel = state.selectedClip.takeIf { it.isNotEmpty() },
            clip1Model = state.selectedClip1.takeIf { it.isNotEmpty() },
            clip2Model = state.selectedClip2.takeIf { it.isNotEmpty() },
            clip3Model = state.selectedClip3.takeIf { it.isNotEmpty() },
            clip4Model = state.selectedClip4.takeIf { it.isNotEmpty() },
            textEncoderModel = state.selectedTextEncoder.takeIf { it.isNotEmpty() },
            latentUpscaleModel = state.selectedLatentUpscaleModel.takeIf { it.isNotEmpty() },
            // Mandatory LoRA (single selection dropdown)
            loraModel = state.selectedLoraName.takeIf { it.isNotEmpty() },
            // Unified LoRA chain
            loraChain = LoraSelection.toJsonString(state.loraChain).takeIf { state.loraChain.isNotEmpty() },
            // Unified generation parameters
            seed = state.seed.toLongOrNull(),
            randomSeed = state.randomSeed,
            denoise = state.denoise.toFloatOrNull(),
            batchSize = state.batchSize.toIntOrNull(),
            upscaleMethod = state.upscaleMethod.takeIf { it.isNotEmpty() },
            scaleBy = state.scaleBy.toFloatOrNull(),
            stopAtClipLayer = state.stopAtClipLayer.toIntOrNull(),
            nodeAttributeEdits = existingValues?.nodeAttributeEdits
        )

        storage.saveValues(serverId, workflowId, values)
    }

    private fun saveConfiguration() {
        val ctx = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return
        val state = _uiState.value
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // Save global preferences with serverId prefix
        prefs.edit().apply {
            putString("${serverId}_$PREF_POSITIVE_PROMPT", state.positivePrompt)
            putString("${serverId}_$PREF_SELECTED_WORKFLOW_ID", state.selectedWorkflowId)
            apply()
        }

        // Save per-workflow values for the currently selected workflow (using workflow ID)
        if (state.selectedWorkflowId.isNotEmpty()) {
            saveWorkflowValues(state.selectedWorkflowId)
        }
    }

    private fun restorePreferences() {
        val ctx = applicationContext ?: return
        val serverId = ConnectionManager.currentServerId ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        val defaultPositivePrompt = SeasonalPrompts.getTextToImagePrompt()

        // Load global preferences with serverId prefix
        val positivePrompt = prefs.getString("${serverId}_$PREF_POSITIVE_PROMPT", null) ?: defaultPositivePrompt
        val savedWorkflowId = prefs.getString("${serverId}_$PREF_SELECTED_WORKFLOW_ID", null)

        // Update positive prompt first
        _uiState.value = _uiState.value.copy(positivePrompt = positivePrompt)

        // Determine which workflow to select (by ID)
        val state = _uiState.value
        val workflowToLoad = when {
            // Use saved workflow if it exists in available workflows (by ID)
            savedWorkflowId != null && state.availableWorkflows.any { it.id == savedWorkflowId } ->
                state.availableWorkflows.find { it.id == savedWorkflowId }
            // Otherwise use the current selection (set by loadWorkflows)
            state.selectedWorkflow.isNotEmpty() ->
                state.availableWorkflows.find { it.name == state.selectedWorkflow }
            // Fallback to first available
            state.availableWorkflows.isNotEmpty() -> state.availableWorkflows.first()
            else -> null
        }

        // Load workflow and its values (this sets mode, capability flags, and values)
        if (workflowToLoad != null) {
            // Load workflow values without saving (to avoid circular save)
            loadWorkflowValues(workflowToLoad)
        }
    }

    /**
     * Load workflow values without triggering save (used during initialization).
     *
     * Uses unified fields - capabilities (derived from placeholders) control which
     * fields are visible in the UI. The saved model value is loaded into the appropriate
     * selection field (checkpoint OR unet) based on capabilities.
     */
    private fun loadWorkflowValues(workflow: WorkflowItem) {
        val storage = workflowValuesStorage ?: return
        val serverId = ConnectionManager.currentServerId ?: return

        // Load saved values and defaults by workflow ID (not name, to avoid duplicate name issues)
        val savedValues = storage.loadValues(serverId, workflow.id)
        val defaults = WorkflowManager.getWorkflowDefaultsById(workflow.id)

        // Get workflow placeholders - these determine field visibility via capabilities
        val placeholders = WorkflowManager.getWorkflowPlaceholders(workflow.id)
        val capabilities = WorkflowCapabilities.fromPlaceholders(placeholders)

        val state = _uiState.value

        // Get current model cache to validate saved selections
        val cache = ConnectionManager.modelCache.value

        // Get saved model selections
        val savedModel = savedValues?.model
        val savedVae = savedValues?.vaeModel
        val savedClip = savedValues?.clipModel
        val savedClip1 = savedValues?.clip1Model
        val savedClip2 = savedValues?.clip2Model
        val savedClip3 = savedValues?.clip3Model
        val savedClip4 = savedValues?.clip4Model
        val savedTextEncoder = savedValues?.textEncoderModel
        val savedLatentUpscaleModel = savedValues?.latentUpscaleModel
        val savedLoraName = savedValues?.loraModel

        // Load model into appropriate field based on capabilities
        // If workflow has ckpt_name placeholder, savedModel is a checkpoint
        // If workflow has unet_name placeholder, savedModel is a UNET
        val selectedCheckpoint = if (capabilities.hasCheckpointName) {
            resolveModel(savedModel, "", cache.checkpoints)
        } else ""

        val selectedUnet = if (capabilities.hasUnetName) {
            resolveModel(savedModel, "", cache.unets)
        } else ""

        _uiState.value = state.copy(
            // Workflow info
            selectedWorkflow = workflow.name,
            selectedWorkflowId = workflow.id,
            workflowPlaceholders = placeholders,
            capabilities = capabilities,

            // Unified generation parameters
            width = savedValues?.width?.toString()
                ?: defaults?.width?.toString() ?: "1024",
            height = savedValues?.height?.toString()
                ?: defaults?.height?.toString() ?: "1024",
            steps = savedValues?.steps?.toString()
                ?: defaults?.steps?.toString() ?: "20",
            cfg = savedValues?.cfg?.toString()
                ?: defaults?.cfg?.toString() ?: "7.0",
            sampler = savedValues?.samplerName
                ?: defaults?.samplerName ?: "euler",
            scheduler = savedValues?.scheduler
                ?: defaults?.scheduler ?: "normal",
            negativePrompt = savedValues?.negativePrompt
                ?: defaults?.negativePrompt ?: "",

            // Model selections - load into appropriate fields based on capabilities
            selectedCheckpoint = selectedCheckpoint,
            selectedUnet = selectedUnet,
            selectedVae = resolveModel(savedVae, "", cache.vaes),
            selectedClip = resolveModel(savedClip, "", cache.clips),
            selectedClip1 = resolveModel(savedClip1, "", cache.clips),
            selectedClip2 = resolveModel(savedClip2, "", cache.clips),
            selectedClip3 = resolveModel(savedClip3, "", cache.clips),
            selectedClip4 = resolveModel(savedClip4, "", cache.clips),
            selectedTextEncoder = resolveModel(savedTextEncoder, "", cache.textEncoders),
            selectedLatentUpscaleModel = resolveModel(savedLatentUpscaleModel, "", cache.latentUpscaleModels),
            selectedLoraName = resolveModel(savedLoraName, "", cache.loras),

            // Deferred values - applied when model cache updates
            deferredCheckpoint = if (capabilities.hasCheckpointName) savedModel else null,
            deferredUnet = if (capabilities.hasUnetName) savedModel else null,
            deferredVae = savedVae,
            deferredClip = savedClip,
            deferredClip1 = savedClip1,
            deferredClip2 = savedClip2,
            deferredClip3 = savedClip3,
            deferredClip4 = savedClip4,
            deferredTextEncoder = savedTextEncoder,
            deferredLatentUpscaleModel = savedLatentUpscaleModel,
            deferredLoraName = savedLoraName,

            // Unified LoRA chain
            loraChain = savedValues?.loraChain?.let { LoraSelection.fromJsonString(it) } ?: emptyList(),

            // Unified generation parameters
            randomSeed = savedValues?.randomSeed ?: true,
            seed = savedValues?.seed?.toString()
                ?: defaults?.seed?.toString() ?: "0",
            denoise = savedValues?.denoise?.toString()
                ?: defaults?.denoise?.toString() ?: "1.0",
            batchSize = savedValues?.batchSize?.toString()
                ?: defaults?.batchSize?.toString() ?: "1",
            upscaleMethod = savedValues?.upscaleMethod
                ?: defaults?.upscaleMethod ?: "nearest-exact",
            scaleBy = savedValues?.scaleBy?.toString()
                ?: defaults?.scaleBy?.toString() ?: "1.5",
            stopAtClipLayer = savedValues?.stopAtClipLayer?.toString()
                ?: defaults?.stopAtClipLayer?.toString() ?: "-1",

            // Workflow-specific filtered options (query for ALL possible fields)
            filteredCheckpoints = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "ckpt_name"),
            filteredUnets = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "unet_name"),
            filteredVaes = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "vae_name"),
            filteredClips = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "clip_name"),
            filteredClips1 = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "clip_name1"),
            filteredClips2 = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "clip_name2"),
            filteredClips3 = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "clip_name3"),
            filteredClips4 = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "clip_name4"),
            filteredTextEncoders = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "text_encoder_name"),
            filteredLatentUpscaleModels = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "latent_upscale_model"),
            filteredLoras = WorkflowManager.getNodeSpecificOptionsForField(workflow.id, "lora_name")
        )
    }

    private fun saveLastGeneratedImage(bitmap: Bitmap) {
        // Store in memory (or disk if disk-first mode)
        MediaStateHolder.putBitmap(MediaStateHolder.MediaKey.TtiPreview, bitmap, applicationContext)
    }

    private fun restoreLastGeneratedImage() {
        // Restore from cache (memory in memory-first mode, disk in disk-first mode)
        val bitmap = MediaStateHolder.getBitmap(MediaStateHolder.MediaKey.TtiPreview, applicationContext)
        if (bitmap != null) {
            _uiState.value = _uiState.value.copy(previewBitmap = bitmap)
        }
    }

    // Image operations

    fun saveToGallery(onResult: (success: Boolean) -> Unit) {
        val ctx = applicationContext ?: run { onResult(false); return }
        val bitmap = _uiState.value.previewBitmap ?: run { onResult(false); return }

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ComfyMobile_${System.currentTimeMillis()}.png")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/ComfyMobile")
        }

        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
        uri?.let {
            try {
                ctx.contentResolver.openOutputStream(it)?.use { outputStream ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                }
                DebugLogger.i(TAG, "saveToGallery: Image saved successfully")
                onResult(true)
            } catch (e: IOException) {
                DebugLogger.e(TAG, "saveToGallery: Failed to save image - ${e.message}")
                onResult(false)
            }
        } ?: run {
            DebugLogger.e(TAG, "saveToGallery: Failed to create media URI")
            onResult(false)
        }
    }

    fun getShareIntent(): Intent? {
        val ctx = applicationContext ?: return null
        val bitmap = _uiState.value.previewBitmap ?: return null

        val cachePath = ctx.cacheDir
        val filename = "share_image_${System.currentTimeMillis()}.png"
        val file = File(cachePath, filename)

        return try {
            file.outputStream().use { outputStream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            }

            val uri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                file
            )

            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (e: Exception) {
            null
        }
    }
}
