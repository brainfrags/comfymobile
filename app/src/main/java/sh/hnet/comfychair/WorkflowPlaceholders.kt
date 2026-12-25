package sh.hnet.comfychair

import org.json.JSONArray
import org.json.JSONObject

/**
 * Placeholder substitution helpers shared by the WorkflowManager.prepare*WorkflowById functions.
 * Pure string/JSON transformations - no workflow storage access.
 */
internal object WorkflowPlaceholders {

    /**
     * Escape special characters in a string for safe JSON insertion
     */
    fun escapeForJson(input: String): String {
        return input
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
            .replace("\b", "\\b")
            .replace("\u000C", "\\f")
    }

    /**
     * Replace all common parameter placeholders in a workflow JSON.
     *
     * This is the SINGLE SOURCE OF TRUTH for common placeholder handling.
     * ALL prepare*WorkflowById functions MUST call this to ensure consistent
     * placeholder replacement across all workflow types.
     *
     * IMPORTANT: Any workflow can use any placeholder. Field visibility is
     * controlled by WorkflowCapabilities, not by screen type. This function
     * must handle ALL possible parameter placeholders uniformly.
     *
     * @param json The workflow JSON string
     * @param seed Random seed for generation
     * @param steps Number of sampling steps
     * @param cfg CFG scale value
     * @param samplerName Sampler algorithm name
     * @param scheduler Scheduler algorithm name
     * @param denoise Denoising strength (0.0-1.0)
     * @param batchSize Number of images to generate
     * @param width Image width in pixels
     * @param height Image height in pixels
     * @param megapixels Target megapixels for resolution
     * @param length Video frame count
     * @param frameRate Video FPS
     * @param upscaleMethod Upscaling algorithm name
     * @param scaleBy Upscale factor
     * @param stopAtClipLayer CLIP skip value
     * @return JSON with all matching placeholders replaced
     */
    fun replaceCommonPlaceholders(
        json: String,
        seed: Long,
        steps: Int? = null,
        cfg: Float? = null,
        samplerName: String? = null,
        scheduler: String? = null,
        denoise: Float? = null,
        batchSize: Int? = null,
        width: Int? = null,
        height: Int? = null,
        megapixels: Float? = null,
        length: Int? = null,
        frameRate: Int? = null,
        upscaleMethod: String? = null,
        scaleBy: Float? = null,
        stopAtClipLayer: Int? = null
    ): String {
        var result = json
        // Seed - always required, support both {{seed}} and {{noise_seed}} placeholders
        result = result.replace("{{seed}}", seed.toString())
        result = result.replace("{{noise_seed}}", seed.toString())
        // Also handle legacy "seed": 0 and "noise_seed": 0 patterns
        result = result.replace("\"seed\": 0", "\"seed\": $seed")
        result = result.replace("\"noise_seed\": 0", "\"noise_seed\": $seed")
        // Optional parameters - only replace if provided
        steps?.let { result = result.replace("{{steps}}", it.toString()) }
        cfg?.let { result = result.replace("{{cfg}}", it.toString()) }
        samplerName?.let { result = result.replace("{{sampler_name}}", it) }
        scheduler?.let { result = result.replace("{{scheduler}}", it) }
        denoise?.let { result = result.replace("{{denoise}}", it.toString()) }
        batchSize?.let { result = result.replace("{{batch_size}}", it.toString()) }
        width?.let { result = result.replace("{{width}}", it.toString()) }
        height?.let { result = result.replace("{{height}}", it.toString()) }
        megapixels?.let { result = result.replace("{{megapixels}}", it.toString()) }
        length?.let { result = result.replace("{{length}}", it.toString()) }
        frameRate?.let { result = result.replace("{{frame_rate}}", it.toString()) }
        upscaleMethod?.let { result = result.replace("{{upscale_method}}", it) }
        scaleBy?.let { result = result.replace("{{scale_by}}", it.toString()) }
        stopAtClipLayer?.let { result = result.replace("{{stop_at_clip_layer}}", it.toString()) }
        return result
    }

    /**
     * Replace the {{positive_prompt}} and {{negative_prompt}} placeholders.
     */
    fun replacePromptPlaceholders(json: String, positivePrompt: String, negativePrompt: String): String {
        var result = json
        result = result.replace("{{positive_prompt}}", escapeForJson(positivePrompt))
        result = result.replace("{{negative_prompt}}", escapeForJson(negativePrompt))
        return result
    }

    /**
     * Replace prompt and model placeholders in the order shared by the TTI, ITI, TTV and ITV
     * prepare functions. Nullable values are only replaced when provided; non-null
     * values are always replaced (an empty string clears the placeholder).
     */
    fun replacePromptAndModelPlaceholders(
        json: String,
        positivePrompt: String,
        negativePrompt: String,
        checkpoint: String,
        unet: String,
        lora: String?,
        highnoiseUnet: String,
        lownoiseUnet: String,
        highnoiseLora: String,
        lownoiseLora: String,
        vae: String,
        clip: String?,
        clip1: String?,
        clip2: String?,
        clip3: String?,
        clip4: String?,
        textEncoder: String?,
        latentUpscaleModel: String?
    ): String {
        // Type-specific placeholders: prompts and models
        var result = replacePromptPlaceholders(json, positivePrompt, negativePrompt)
        // Single-model placeholders
        result = result.replace("{{ckpt_name}}", escapeForJson(checkpoint))
        result = result.replace("{{unet_name}}", escapeForJson(unet))
        lora?.let { result = result.replace("{{lora_name}}", escapeForJson(it)) }
        // Dual-model placeholders
        result = result.replace("{{highnoise_unet_name}}", escapeForJson(highnoiseUnet))
        result = result.replace("{{lownoise_unet_name}}", escapeForJson(lownoiseUnet))
        result = result.replace("{{highnoise_lora_name}}", escapeForJson(highnoiseLora))
        result = result.replace("{{lownoise_lora_name}}", escapeForJson(lownoiseLora))
        // Common model placeholders
        result = result.replace("{{vae_name}}", escapeForJson(vae))
        clip?.let { result = result.replace("{{clip_name}}", escapeForJson(it)) }
        return replaceExtraModelPlaceholders(result, clip1, clip2, clip3, clip4, textEncoder, latentUpscaleModel)
    }

    /**
     * Replace the optional clip1..clip4, text encoder and latent upscale model placeholders
     * (each only when provided).
     */
    fun replaceExtraModelPlaceholders(
        json: String,
        clip1: String?,
        clip2: String?,
        clip3: String?,
        clip4: String?,
        textEncoder: String?,
        latentUpscaleModel: String?
    ): String {
        var result = json
        clip1?.let { result = result.replace("{{clip_name1}}", escapeForJson(it)) }
        clip2?.let { result = result.replace("{{clip_name2}}", escapeForJson(it)) }
        clip3?.let { result = result.replace("{{clip_name3}}", escapeForJson(it)) }
        clip4?.let { result = result.replace("{{clip_name4}}", escapeForJson(it)) }
        textEncoder?.let { result = result.replace("{{text_encoder_name}}", escapeForJson(it)) }
        latentUpscaleModel?.let { result = result.replace("{{latent_upscale_model}}", escapeForJson(it)) }
        return result
    }

    /**
     * Replace the source image placeholder (both template and literal formats)
     * with "<filename> [input]".
     */
    fun replaceSourceImagePlaceholders(json: String, imageFilename: String): String {
        val escapedImageFilename = escapeForJson(imageFilename)
        var result = json
        result = result.replace("{{image_filename}}", "$escapedImageFilename [input]")
        result = result.replace("uploaded_image.png [input]", "$escapedImageFilename [input]")
        return result
    }

    /**
     * Remove LoadImage nodes whose reference image (1 or 2) was not provided, and remove
     * all connections from other nodes to the removed nodes. [nodes] is modified in place.
     */
    fun removeUnprovidedReferenceImageNodes(nodes: JSONObject, hasReference1: Boolean, hasReference2: Boolean) {
        // Find and remove reference image nodes that weren't provided
        // Also remove connections to those nodes from other nodes
        val nodesToRemove = mutableListOf<String>()

        // Scan for LoadImage nodes with reference image placeholders
        val nodeIds = nodes.keys()
        while (nodeIds.hasNext()) {
            val nodeId = nodeIds.next()
            val node = nodes.optJSONObject(nodeId) ?: continue
            val inputs = node.optJSONObject("inputs") ?: continue
            val classType = node.optString("class_type")

            if (classType == "LoadImage") {
                val imageName = inputs.optString("image", "")
                // Check for both placeholder and magic filename patterns
                val isRef1 = imageName == "{{reference_image_1}}" || imageName == "reference_image_1.png [input]"
                val isRef2 = imageName == "{{reference_image_2}}" || imageName == "reference_image_2.png [input]"
                if (isRef1 && !hasReference1) {
                    nodesToRemove.add(nodeId)
                } else if (isRef2 && !hasReference2) {
                    nodesToRemove.add(nodeId)
                }
            }
        }

        // Remove the nodes
        for (nodeId in nodesToRemove) {
            nodes.remove(nodeId)
        }

        // Remove connections to removed nodes from all other nodes
        val allNodeIds = nodes.keys()
        while (allNodeIds.hasNext()) {
            val nodeId = allNodeIds.next()
            val node = nodes.optJSONObject(nodeId) ?: continue
            val inputs = node.optJSONObject("inputs") ?: continue

            // Check each input for connections to removed nodes
            val inputsToRemove = mutableListOf<String>()
            val inputKeys = inputs.keys()
            while (inputKeys.hasNext()) {
                val inputKey = inputKeys.next()
                val inputValue = inputs.opt(inputKey)

                // Connection format is [nodeId, outputIndex] as JSONArray
                if (inputValue is JSONArray && inputValue.length() == 2) {
                    val connectedNodeId = inputValue.optString(0)
                    if (connectedNodeId in nodesToRemove) {
                        inputsToRemove.add(inputKey)
                    }
                }
            }

            // Remove the connections
            for (inputKey in inputsToRemove) {
                inputs.remove(inputKey)
            }
        }
    }
}
