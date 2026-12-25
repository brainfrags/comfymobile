package sh.hnet.comfychair.ui.components.config

import sh.hnet.comfychair.R
import sh.hnet.comfychair.model.SamplerOptions

/**
 * Shared helper functions for building BottomSheetConfig components.
 *
 * These functions extract common patterns from the 4 separate toBottomSheetConfig()
 * extension functions, reducing code duplication from ~1,333 lines to ~600 lines.
 */

// No-op callbacks for when a callback is not provided
internal val noOpString: (String) -> Unit = {}
internal val noOpUnit: () -> Unit = {}
internal val noOpInt: (Int) -> Unit = {}
internal val noOpIntString: (Int, String) -> Unit = { _, _ -> }
internal val noOpIntFloat: (Int, Float) -> Unit = { _, _ -> }

/**
 * A model dropdown that is only shown when the workflow has the matching placeholder
 * ([isVisible]); null otherwise.
 */
internal fun modelFieldIf(
    isVisible: Boolean,
    label: Int,
    selectedValue: String,
    options: List<String>,
    filteredOptions: List<String>?,
    onValueChange: ((String) -> Unit)?
): ModelField? {
    if (!isVisible) return null
    return ModelField(
        label = label,
        selectedValue = selectedValue,
        options = options,
        filteredOptions = filteredOptions,
        onValueChange = onValueChange ?: noOpString,
        isVisible = true
    )
}

/**
 * Build the common ModelConfig from CommonGenerationState.
 *
 * Handles: checkpoint, unet, vae, clip, clip1-4, textEncoder, latentUpscaleModel
 * Does NOT handle: highnoise/lownoise variants (video-specific)
 */
internal fun buildCommonModelConfig(
    state: CommonGenerationState,
    callbacks: UnifiedCallbacks
): ModelConfig {
    val caps = state.capabilities
    return ModelConfig(
        checkpoint = modelFieldIf(
            caps.hasCheckpointName,
            R.string.label_checkpoint,
            state.selectedCheckpoint,
            state.availableCheckpoints,
            state.filteredCheckpoints,
            callbacks.onCheckpointChange
        ),

        unet = modelFieldIf(
            caps.hasUnetName,
            R.string.label_unet,
            state.selectedUnet,
            state.availableUnets,
            state.filteredUnets,
            callbacks.onUnetChange
        ),

        vae = modelFieldIf(
            caps.hasVaeName,
            R.string.label_vae,
            state.selectedVae,
            state.availableVaes,
            state.filteredVaes,
            callbacks.onVaeChange
        ),

        clip = modelFieldIf(
            caps.hasClipName,
            R.string.label_clip,
            state.selectedClip,
            state.availableClips,
            state.filteredClips,
            callbacks.onClipChange
        ),

        clip1 = modelFieldIf(
            caps.hasClipName1,
            R.string.label_clip1,
            state.selectedClip1,
            state.availableClips,
            state.filteredClips1,
            callbacks.onClip1Change
        ),

        clip2 = modelFieldIf(
            caps.hasClipName2,
            R.string.label_clip2,
            state.selectedClip2,
            state.availableClips,
            state.filteredClips2,
            callbacks.onClip2Change
        ),

        clip3 = modelFieldIf(
            caps.hasClipName3,
            R.string.label_clip3,
            state.selectedClip3,
            state.availableClips,
            state.filteredClips3,
            callbacks.onClip3Change
        ),

        clip4 = modelFieldIf(
            caps.hasClipName4,
            R.string.label_clip4,
            state.selectedClip4,
            state.availableClips,
            state.filteredClips4,
            callbacks.onClip4Change
        ),

        textEncoder = modelFieldIf(
            caps.hasTextEncoderName,
            R.string.label_text_encoder,
            state.selectedTextEncoder,
            state.availableTextEncoders,
            state.filteredTextEncoders,
            callbacks.onTextEncoderChange
        ),

        latentUpscaleModel = modelFieldIf(
            caps.hasLatentUpscaleModel,
            R.string.label_latent_upscale_model,
            state.selectedLatentUpscaleModel,
            state.availableLatentUpscaleModels,
            state.filteredLatentUpscaleModels,
            callbacks.onLatentUpscaleModelChange
        )
    )
}

/**
 * Build the common ParameterConfig from CommonGenerationState.
 *
 * Handles: steps, cfg, sampler, scheduler, seed, denoise, batchSize, upscaleMethod, scaleBy, stopAtClipLayer
 * Does NOT handle: width, height, megapixels, length, fps (screen-specific, passed as overrides)
 *
 * @param widthField Optional width field (TTI/TTV have different error fields)
 * @param heightField Optional height field
 * @param megapixelsField Optional megapixels field (video screens)
 * @param lengthField Optional length field (video screens)
 * @param fpsField Optional fps field (video screens)
 */
internal fun buildCommonParameterConfig(
    state: CommonGenerationState,
    callbacks: UnifiedCallbacks,
    widthField: NumericField? = null,
    heightField: NumericField? = null,
    megapixelsField: NumericField? = null,
    lengthField: NumericField? = null,
    fpsField: NumericField? = null
): ParameterConfig {
    val caps = state.capabilities
    return ParameterConfig(
        width = widthField,
        height = heightField,
        megapixels = megapixelsField,
        length = lengthField,
        fps = fpsField,

        steps = NumericField(
            value = state.steps,
            onValueChange = callbacks.onStepsChange ?: noOpString,
            error = state.stepsError,
            isVisible = caps.hasSteps
        ),

        cfg = NumericField(
            value = state.cfg,
            onValueChange = callbacks.onCfgChange ?: noOpString,
            error = state.cfgError,
            isVisible = caps.hasCfg
        ),

        sampler = DropdownField(
            selectedValue = state.sampler,
            options = state.availableSamplers.ifEmpty { SamplerOptions.SAMPLERS },
            onValueChange = callbacks.onSamplerChange ?: noOpString,
            isVisible = caps.hasSamplerName
        ),

        scheduler = DropdownField(
            selectedValue = state.scheduler,
            options = state.availableSchedulers.ifEmpty { SamplerOptions.SCHEDULERS },
            onValueChange = callbacks.onSchedulerChange ?: noOpString,
            isVisible = caps.hasScheduler
        ),

        seed = SeedConfig(
            randomSeed = state.randomSeed,
            onRandomSeedToggle = callbacks.onRandomSeedToggle ?: noOpUnit,
            seed = state.seed,
            onSeedChange = callbacks.onSeedChange ?: noOpString,
            onRandomizeSeed = callbacks.onRandomizeSeed ?: noOpUnit,
            seedError = state.seedError,
            isVisible = caps.hasSeed
        ),

        denoise = NumericField(
            value = state.denoise,
            onValueChange = callbacks.onDenoiseChange ?: noOpString,
            error = state.denoiseError,
            isVisible = caps.hasDenoise
        ),

        batchSize = NumericField(
            value = state.batchSize,
            onValueChange = callbacks.onBatchSizeChange ?: noOpString,
            error = state.batchSizeError,
            isVisible = caps.hasBatchSize
        ),

        upscaleMethod = DropdownField(
            selectedValue = state.upscaleMethod,
            options = state.availableUpscaleMethods,
            onValueChange = callbacks.onUpscaleMethodChange ?: noOpString,
            isVisible = caps.hasUpscaleMethod
        ),

        scaleBy = NumericField(
            value = state.scaleBy,
            onValueChange = callbacks.onScaleByChange ?: noOpString,
            error = state.scaleByError,
            isVisible = caps.hasScaleBy
        ),

        stopAtClipLayer = NumericField(
            value = state.stopAtClipLayer,
            onValueChange = callbacks.onStopAtClipLayerChange ?: noOpString,
            error = state.stopAtClipLayerError,
            isVisible = caps.hasStopAtClipLayer
        )
    )
}

/**
 * Build the common LoraConfig from CommonGenerationState.
 *
 * Handles: loraName (mandatory dropdown), primaryChain
 * Does NOT handle: highnoiseChain, lownoiseChain (video-specific)
 */
internal fun buildCommonLoraConfig(
    state: CommonGenerationState,
    callbacks: UnifiedCallbacks
): LoraConfig {
    val caps = state.capabilities
    return LoraConfig(
        loraName = modelFieldIf(
            caps.hasLoraName,
            R.string.label_lora,
            state.selectedLoraName,
            state.availableLoras,
            state.filteredLoras,
            callbacks.onMandatoryLoraChange
        ),

        primaryChain = buildLoraChainField(
            titleResId = R.string.title_lora_chain,
            chain = state.loraChain,
            availableLoras = state.availableLoras,
            isVisible = caps.hasLora,
            onAdd = callbacks.onAddLora,
            onRemove = callbacks.onRemoveLora,
            onNameChange = callbacks.onLoraNameChange,
            onStrengthChange = callbacks.onLoraStrengthChange
        )
    )
}

/**
 * Build a LoraChainField that is only shown when [isVisible]; null otherwise.
 *
 * Used for the primary chain and the video dual-model (highnoise/lownoise) chains.
 */
internal fun buildLoraChainField(
    titleResId: Int,
    chain: List<sh.hnet.comfychair.model.LoraSelection>,
    availableLoras: List<String>,
    isVisible: Boolean,
    onAdd: (() -> Unit)?,
    onRemove: ((Int) -> Unit)?,
    onNameChange: ((Int, String) -> Unit)?,
    onStrengthChange: ((Int, Float) -> Unit)?
): LoraChainField? {
    if (!isVisible) return null
    return LoraChainField(
        title = titleResId,
        chain = chain,
        availableLoras = availableLoras,
        onAdd = onAdd ?: noOpUnit,
        onRemove = onRemove ?: noOpInt,
        onNameChange = onNameChange ?: noOpIntString,
        onStrengthChange = onStrengthChange ?: noOpIntFloat,
        isVisible = true
    )
}
