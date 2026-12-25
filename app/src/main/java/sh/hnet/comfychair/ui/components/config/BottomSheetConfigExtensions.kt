package sh.hnet.comfychair.ui.components.config

import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.LoraSelection
import sh.hnet.comfychair.ui.components.shared.WorkflowItemBase
import sh.hnet.comfychair.model.SamplerOptions
import sh.hnet.comfychair.viewmodel.ImageToImageMode
import sh.hnet.comfychair.viewmodel.ImageToImageUiState
import sh.hnet.comfychair.viewmodel.ImageToVideoUiState
import sh.hnet.comfychair.viewmodel.TextToImageUiState
import sh.hnet.comfychair.viewmodel.TextToVideoUiState

/**
 * Extension functions to convert UiState classes to BottomSheetConfig.
 *
 * These functions use shared helpers from BottomSheetConfigHelpers.kt to reduce duplication.
 * All screens now use UnifiedCallbacks instead of screen-specific callback classes.
 */

/**
 * Convert TextToImageUiState to BottomSheetConfig.
 *
 * Uses unified fields - field visibility is controlled by capabilities (derived from placeholders).
 */
fun TextToImageUiState.toBottomSheetConfig(callbacks: UnifiedCallbacks): BottomSheetConfig {
    return BottomSheetConfig(
        workflow = WorkflowConfig(
            selectedWorkflow = selectedWorkflow,
            availableWorkflows = availableWorkflows,
            onWorkflowChange = callbacks.onWorkflowChange,
            onViewWorkflow = callbacks.onViewWorkflow
        ),
        prompts = PromptConfig(
            negativePrompt = negativePrompt,
            onNegativePromptChange = callbacks.onNegativePromptChange,
            hasNegativePrompt = capabilities.hasNegativePrompt
        ),
        itiConfig = null,
        models = buildCommonModelConfig(this, callbacks),
        parameters = buildCommonParameterConfig(
            state = this,
            callbacks = callbacks,
            widthField = NumericField(
                value = width,
                onValueChange = callbacks.onWidthChange ?: noOpString,
                error = widthError,
                isVisible = capabilities.hasWidth
            ),
            heightField = NumericField(
                value = height,
                onValueChange = callbacks.onHeightChange ?: noOpString,
                error = heightError,
                isVisible = capabilities.hasHeight
            )
        ),
        lora = buildCommonLoraConfig(this, callbacks)
    )
}

/**
 * Convert TextToVideoUiState to BottomSheetConfig.
 *
 * Video screens have additional dual-model patterns (highnoise/lownoise).
 */
fun TextToVideoUiState.toBottomSheetConfig(callbacks: UnifiedCallbacks): BottomSheetConfig =
    buildVideoBottomSheetConfig(
        state = this,
        callbacks = callbacks,
        selectedWorkflow = selectedWorkflow,
        availableWorkflows = availableWorkflows,
        negativePrompt = negativePrompt,
        selectedHighnoiseUnet = selectedHighnoiseUnet,
        selectedLownoiseUnet = selectedLownoiseUnet,
        selectedHighnoiseLora = selectedHighnoiseLora,
        selectedLownoiseLora = selectedLownoiseLora,
        width = width,
        widthError = widthError,
        height = height,
        heightError = heightError,
        megapixels = megapixels,
        megapixelsError = megapixelsError,
        length = length,
        lengthError = lengthError,
        fps = fps,
        fpsError = fpsError,
        highnoiseLoraChain = highnoiseLoraChain,
        lownoiseLoraChain = lownoiseLoraChain
    )

/**
 * Convert ImageToVideoUiState to BottomSheetConfig.
 *
 * Very similar to TextToVideoUiState - shares dual-model patterns.
 */
fun ImageToVideoUiState.toBottomSheetConfig(callbacks: UnifiedCallbacks): BottomSheetConfig =
    buildVideoBottomSheetConfig(
        state = this,
        callbacks = callbacks,
        selectedWorkflow = selectedWorkflow,
        availableWorkflows = availableWorkflows,
        negativePrompt = negativePrompt,
        selectedHighnoiseUnet = selectedHighnoiseUnet,
        selectedLownoiseUnet = selectedLownoiseUnet,
        selectedHighnoiseLora = selectedHighnoiseLora,
        selectedLownoiseLora = selectedLownoiseLora,
        width = width,
        widthError = widthError,
        height = height,
        heightError = heightError,
        megapixels = megapixels,
        megapixelsError = megapixelsError,
        length = length,
        lengthError = lengthError,
        fps = fps,
        fpsError = fpsError,
        highnoiseLoraChain = highnoiseLoraChain,
        lownoiseLoraChain = lownoiseLoraChain
    )

/**
 * Shared by Text-to-Video and Image-to-Video: the common fields plus the dual-model
 * (highnoise/lownoise, e.g. Wan 2.2) patterns and the video size/length/fps fields.
 */
private fun buildVideoBottomSheetConfig(
    state: CommonGenerationState,
    callbacks: UnifiedCallbacks,
    selectedWorkflow: String,
    availableWorkflows: List<WorkflowItemBase>,
    negativePrompt: String,
    selectedHighnoiseUnet: String,
    selectedLownoiseUnet: String,
    selectedHighnoiseLora: String,
    selectedLownoiseLora: String,
    width: String,
    widthError: String?,
    height: String,
    heightError: String?,
    megapixels: String,
    megapixelsError: String?,
    length: String,
    lengthError: String?,
    fps: String,
    fpsError: String?,
    highnoiseLoraChain: List<LoraSelection>,
    lownoiseLoraChain: List<LoraSelection>
): BottomSheetConfig {
    val capabilities = state.capabilities
    return BottomSheetConfig(
        workflow = WorkflowConfig(
            selectedWorkflow = selectedWorkflow,
            availableWorkflows = availableWorkflows,
            onWorkflowChange = callbacks.onWorkflowChange,
            onViewWorkflow = callbacks.onViewWorkflow
        ),
        prompts = PromptConfig(
            negativePrompt = negativePrompt,
            onNegativePromptChange = callbacks.onNegativePromptChange,
            hasNegativePrompt = capabilities.hasNegativePrompt
        ),
        itiConfig = null,
        models = buildCommonModelConfig(state, callbacks).copy(
            // Add dual-model patterns (e.g., Wan 2.2)
            highnoiseUnet = modelFieldIf(
                capabilities.hasHighnoiseUnetName,
                R.string.label_highnoise_unet,
                selectedHighnoiseUnet,
                state.availableUnets,
                state.filteredUnets,
                callbacks.onHighnoiseUnetChange
            ),
            lownoiseUnet = modelFieldIf(
                capabilities.hasLownoiseUnetName,
                R.string.label_lownoise_unet,
                selectedLownoiseUnet,
                state.availableUnets,
                state.filteredUnets,
                callbacks.onLownoiseUnetChange
            ),
            highnoiseLora = modelFieldIf(
                capabilities.hasHighnoiseLoraName,
                R.string.label_highnoise_lora,
                selectedHighnoiseLora,
                state.availableLoras,
                state.filteredLoras,
                callbacks.onHighnoiseLoraChange
            ),
            lownoiseLora = modelFieldIf(
                capabilities.hasLownoiseLoraName,
                R.string.label_lownoise_lora,
                selectedLownoiseLora,
                state.availableLoras,
                state.filteredLoras,
                callbacks.onLownoiseLoraChange
            )
        ),
        parameters = buildCommonParameterConfig(
            state = state,
            callbacks = callbacks,
            widthField = NumericField(
                value = width,
                onValueChange = callbacks.onWidthChange ?: noOpString,
                error = widthError,
                isVisible = capabilities.hasWidth
            ),
            heightField = NumericField(
                value = height,
                onValueChange = callbacks.onHeightChange ?: noOpString,
                error = heightError,
                isVisible = capabilities.hasHeight
            ),
            megapixelsField = NumericField(
                value = megapixels,
                onValueChange = callbacks.onMegapixelsChange ?: noOpString,
                error = megapixelsError,
                isVisible = capabilities.hasMegapixels
            ),
            lengthField = NumericField(
                value = length,
                onValueChange = callbacks.onLengthChange ?: noOpString,
                error = lengthError,
                isVisible = capabilities.hasLength
            ),
            fpsField = NumericField(
                value = fps,
                onValueChange = callbacks.onFpsChange ?: noOpString,
                error = fpsError,
                isVisible = capabilities.hasFrameRate
            )
        ),
        // Mandatory LoRA + primary chain (single-model workflows like LTX 2.0),
        // plus the dual-model chains (Wan 2.2 style workflows)
        lora = buildCommonLoraConfig(state, callbacks).copy(
            highnoiseChain = buildLoraChainField(
                titleResId = R.string.title_highnoise_lora_chain,
                chain = highnoiseLoraChain,
                availableLoras = state.availableLoras,
                isVisible = capabilities.hasHighnoiseLora,
                onAdd = callbacks.onAddHighnoiseLora,
                onRemove = callbacks.onRemoveHighnoiseLora,
                onNameChange = callbacks.onHighnoiseLoraNameChange,
                onStrengthChange = callbacks.onHighnoiseLoraStrengthChange
            ),
            lownoiseChain = buildLoraChainField(
                titleResId = R.string.title_lownoise_lora_chain,
                chain = lownoiseLoraChain,
                availableLoras = state.availableLoras,
                isVisible = capabilities.hasLownoiseLora,
                onAdd = callbacks.onAddLownoiseLora,
                onRemove = callbacks.onRemoveLownoiseLora,
                onNameChange = callbacks.onLownoiseLoraNameChange,
                onStrengthChange = callbacks.onLownoiseLoraStrengthChange
            )
        )
    )
}

/**
 * Convert ImageToImageUiState to BottomSheetConfig.
 *
 * Image-to-Image has two modes (Editing and Inpainting) with different workflows and parameters.
 * Note: Editing mode uses the same capabilities field as inpainting mode for field visibility.
 */
fun ImageToImageUiState.toBottomSheetConfig(callbacks: UnifiedCallbacks): BottomSheetConfig {
    val isEditing = mode == ImageToImageMode.EDITING

    return BottomSheetConfig(
        workflow = WorkflowConfig(
            selectedWorkflow = if (isEditing) selectedEditingWorkflow else selectedWorkflow,
            // One merged list; selecting a workflow switches the mode (see onAnyWorkflowChange)
            availableWorkflows = availableWorkflows + editingWorkflows,
            onWorkflowChange = if (isEditing) {
                callbacks.onEditingWorkflowChange ?: noOpString
            } else callbacks.onWorkflowChange,
            onViewWorkflow = if (isEditing) {
                callbacks.onViewEditingWorkflow ?: noOpUnit
            } else callbacks.onViewWorkflow
        ),
        prompts = PromptConfig(
            negativePrompt = if (isEditing) editingNegativePrompt else negativePrompt,
            onNegativePromptChange = callbacks.onNegativePromptChange,
            hasNegativePrompt = capabilities.hasNegativePrompt
        ),
        itiConfig = ItiConfig(
            mode = mode,
            onModeChange = callbacks.onModeChange ?: {},
            referenceImage1 = referenceImage1,
            onReferenceImage1Change = callbacks.onReferenceImage1Change ?: {},
            onClearReferenceImage1 = callbacks.onClearReferenceImage1 ?: noOpUnit,
            referenceImage2 = referenceImage2,
            onReferenceImage2Change = callbacks.onReferenceImage2Change ?: {},
            onClearReferenceImage2 = callbacks.onClearReferenceImage2 ?: noOpUnit,
            hasReferenceImage1 = capabilities.hasReferenceImage1,
            hasReferenceImage2 = capabilities.hasReferenceImage2
        ),
        models = if (isEditing) {
            // Editing mode models
            buildEditingModeModelConfig(this, capabilities, callbacks)
        } else {
            // Inpainting mode - use common helper
            buildCommonModelConfig(this, callbacks)
        },
        parameters = if (isEditing) {
            // Editing mode parameters
            buildEditingModeParameterConfig(this, capabilities, callbacks)
        } else {
            // Inpainting mode - use common helper
            buildCommonParameterConfig(
                state = this,
                callbacks = callbacks,
                megapixelsField = NumericField(
                    value = megapixels,
                    onValueChange = callbacks.onMegapixelsChange ?: noOpString,
                    error = megapixelsError,
                    isVisible = capabilities.hasMegapixels
                )
            )
        },
        lora = if (isEditing) {
            // Editing mode LoRA
            buildEditingModeLoraConfig(this, capabilities, callbacks)
        } else {
            // Inpainting mode - use common helper
            buildCommonLoraConfig(this, callbacks)
        }
    )
}

// ========== ITI Editing Mode Helper Functions ==========

/**
 * Build ModelConfig for ITI editing mode.
 */
private fun buildEditingModeModelConfig(
    state: ImageToImageUiState,
    caps: sh.hnet.comfychair.model.WorkflowCapabilities,
    callbacks: UnifiedCallbacks
): ModelConfig {
    return ModelConfig(
        checkpoint = modelFieldIf(
            caps.hasCheckpointName,
            R.string.label_checkpoint,
            state.selectedEditingCheckpoint,
            state.availableCheckpoints,
            state.filteredCheckpoints,
            callbacks.onEditingCheckpointChange
        ),
        unet = modelFieldIf(
            caps.hasUnetName,
            R.string.label_unet,
            state.selectedEditingUnet,
            state.availableUnets,
            state.filteredUnets,
            callbacks.onEditingUnetChange
        ),
        vae = modelFieldIf(
            caps.hasVaeName,
            R.string.label_vae,
            state.selectedEditingVae,
            state.availableVaes,
            state.filteredVaes,
            callbacks.onEditingVaeChange
        ),
        clip = modelFieldIf(
            caps.hasClipName,
            R.string.label_clip,
            state.selectedEditingClip,
            state.availableClips,
            state.filteredClips,
            callbacks.onEditingClipChange
        ),
        clip1 = modelFieldIf(
            caps.hasClipName1,
            R.string.label_clip1,
            state.selectedEditingClip1,
            state.availableClips,
            state.filteredClips1,
            callbacks.onEditingClip1Change
        ),
        clip2 = modelFieldIf(
            caps.hasClipName2,
            R.string.label_clip2,
            state.selectedEditingClip2,
            state.availableClips,
            state.filteredClips2,
            callbacks.onEditingClip2Change
        ),
        clip3 = modelFieldIf(
            caps.hasClipName3,
            R.string.label_clip3,
            state.selectedEditingClip3,
            state.availableClips,
            state.filteredClips3,
            callbacks.onEditingClip3Change
        ),
        clip4 = modelFieldIf(
            caps.hasClipName4,
            R.string.label_clip4,
            state.selectedEditingClip4,
            state.availableClips,
            state.filteredClips4,
            callbacks.onEditingClip4Change
        ),
        textEncoder = modelFieldIf(
            caps.hasTextEncoderName,
            R.string.label_text_encoder,
            state.selectedEditingTextEncoder,
            state.availableTextEncoders,
            state.filteredTextEncoders,
            callbacks.onEditingTextEncoderChange
        ),
        latentUpscaleModel = modelFieldIf(
            caps.hasLatentUpscaleModel,
            R.string.label_latent_upscale_model,
            state.selectedEditingLatentUpscaleModel,
            state.availableLatentUpscaleModels,
            state.filteredLatentUpscaleModels,
            callbacks.onEditingLatentUpscaleModelChange
        ),
        // Dual-model patterns (for video-style workflows in editing mode)
        highnoiseUnet = modelFieldIf(
            caps.hasHighnoiseUnetName,
            R.string.label_highnoise_unet,
            state.selectedEditingHighnoiseUnet,
            state.availableUnets,
            null,
            callbacks.onEditingHighnoiseUnetChange
        ),
        lownoiseUnet = modelFieldIf(
            caps.hasLownoiseUnetName,
            R.string.label_lownoise_unet,
            state.selectedEditingLownoiseUnet,
            state.availableUnets,
            null,
            callbacks.onEditingLownoiseUnetChange
        ),
        highnoiseLora = modelFieldIf(
            caps.hasHighnoiseLoraName,
            R.string.label_highnoise_lora,
            state.selectedEditingHighnoiseLora,
            state.availableLoras,
            null,
            callbacks.onEditingHighnoiseLoraChange
        ),
        lownoiseLora = modelFieldIf(
            caps.hasLownoiseLoraName,
            R.string.label_lownoise_lora,
            state.selectedEditingLownoiseLora,
            state.availableLoras,
            null,
            callbacks.onEditingLownoiseLoraChange
        )
    )
}

/**
 * Build ParameterConfig for ITI editing mode.
 */
private fun buildEditingModeParameterConfig(
    state: ImageToImageUiState,
    caps: sh.hnet.comfychair.model.WorkflowCapabilities,
    callbacks: UnifiedCallbacks
): ParameterConfig {
    return ParameterConfig(
        megapixels = NumericField(
            value = state.editingMegapixels,
            onValueChange = callbacks.onEditingMegapixelsChange ?: noOpString,
            error = state.megapixelsError,
            isVisible = caps.hasMegapixels
        ),
        steps = NumericField(
            value = state.editingSteps,
            onValueChange = callbacks.onEditingStepsChange ?: noOpString,
            error = state.stepsError,
            isVisible = caps.hasSteps
        ),
        cfg = NumericField(
            value = state.editingCfg,
            onValueChange = callbacks.onEditingCfgChange ?: noOpString,
            error = state.cfgError,
            isVisible = caps.hasCfg
        ),
        sampler = DropdownField(
            selectedValue = state.editingSampler,
            options = state.availableSamplers.ifEmpty { SamplerOptions.SAMPLERS },
            onValueChange = callbacks.onEditingSamplerChange ?: noOpString,
            isVisible = caps.hasSamplerName
        ),
        scheduler = DropdownField(
            selectedValue = state.editingScheduler,
            options = state.availableSchedulers.ifEmpty { SamplerOptions.SCHEDULERS },
            onValueChange = callbacks.onEditingSchedulerChange ?: noOpString,
            isVisible = caps.hasScheduler
        ),
        seed = SeedConfig(
            randomSeed = state.editingRandomSeed,
            onRandomSeedToggle = callbacks.onEditingRandomSeedToggle ?: noOpUnit,
            seed = state.editingSeed,
            onSeedChange = callbacks.onEditingSeedChange ?: noOpString,
            onRandomizeSeed = callbacks.onEditingRandomizeSeed ?: noOpUnit,
            seedError = state.seedError,
            isVisible = caps.hasSeed
        ),
        denoise = NumericField(
            value = state.editingDenoise,
            onValueChange = callbacks.onEditingDenoiseChange ?: noOpString,
            error = state.denoiseError,
            isVisible = caps.hasDenoise
        ),
        batchSize = NumericField(
            value = state.editingBatchSize,
            onValueChange = callbacks.onEditingBatchSizeChange ?: noOpString,
            error = state.batchSizeError,
            isVisible = caps.hasBatchSize
        ),
        upscaleMethod = DropdownField(
            selectedValue = state.editingUpscaleMethod,
            options = state.availableUpscaleMethods,
            onValueChange = callbacks.onEditingUpscaleMethodChange ?: noOpString,
            isVisible = caps.hasUpscaleMethod
        ),
        scaleBy = NumericField(
            value = state.editingScaleBy,
            onValueChange = callbacks.onEditingScaleByChange ?: noOpString,
            error = state.scaleByError,
            isVisible = caps.hasScaleBy
        ),
        stopAtClipLayer = NumericField(
            value = state.editingStopAtClipLayer,
            onValueChange = callbacks.onEditingStopAtClipLayerChange ?: noOpString,
            error = state.stopAtClipLayerError,
            isVisible = caps.hasStopAtClipLayer
        )
    )
}

/**
 * Build LoraConfig for ITI editing mode.
 */
private fun buildEditingModeLoraConfig(
    state: ImageToImageUiState,
    caps: sh.hnet.comfychair.model.WorkflowCapabilities,
    callbacks: UnifiedCallbacks
): LoraConfig {
    return LoraConfig(
        loraName = modelFieldIf(
            caps.hasLoraName,
            R.string.label_lora,
            state.selectedEditingLora,
            state.availableLoras,
            state.filteredLoras,
            callbacks.onEditingLoraChange
        ),
        primaryChain = buildLoraChainField(
            titleResId = R.string.title_lora_chain,
            chain = state.editingLoraChain,
            availableLoras = state.availableLoras,
            isVisible = caps.hasLora,
            onAdd = callbacks.onAddEditingLora,
            onRemove = callbacks.onRemoveEditingLora,
            onNameChange = callbacks.onEditingLoraNameChange,
            onStrengthChange = callbacks.onEditingLoraStrengthChange
        ),
        // Dual LoRA chains (for video-style workflows in editing mode)
        highnoiseChain = buildLoraChainField(
            titleResId = R.string.title_highnoise_lora_chain,
            chain = state.editingHighnoiseLoraChain,
            availableLoras = state.availableLoras,
            isVisible = caps.hasHighnoiseLora,
            onAdd = callbacks.onAddEditingHighnoiseLora,
            onRemove = callbacks.onRemoveEditingHighnoiseLora,
            onNameChange = callbacks.onEditingHighnoiseLoraNameChange,
            onStrengthChange = callbacks.onEditingHighnoiseLoraStrengthChange
        ),
        lownoiseChain = buildLoraChainField(
            titleResId = R.string.title_lownoise_lora_chain,
            chain = state.editingLownoiseLoraChain,
            availableLoras = state.availableLoras,
            isVisible = caps.hasLownoiseLora,
            onAdd = callbacks.onAddEditingLownoiseLora,
            onRemove = callbacks.onRemoveEditingLownoiseLora,
            onNameChange = callbacks.onEditingLownoiseLoraNameChange,
            onStrengthChange = callbacks.onEditingLownoiseLoraStrengthChange
        )
    )
}
