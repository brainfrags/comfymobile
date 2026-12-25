package sh.hnet.comfychair.util

import org.json.JSONArray
import org.json.JSONObject

/**
 * Rewires the mask input of an Image-to-Image (inpainting) workflow.
 *
 * The source image is uploaded opaque (RGB kept intact). The mask comes from:
 * - a separately uploaded black/white mask PNG (LoadImageMask, red channel), or
 * - no mask at all: a full white SolidMask, so the whole image is re-sampled
 *   (plain img2img, strength = denoise). VAEEncodeForInpaint is swapped for
 *   VAEEncode in that case because it would grey out the entire image.
 *
 * Every reference to a LoadImage node's MASK output (slot 1) is redirected.
 */
internal object InpaintMaskRewriter {

    private const val TAG = "InpaintMaskRewriter"

    fun apply(workflowJson: String, maskFilename: String?): String {
        return try {
            val json = JSONObject(workflowJson)
            val hasWrapper = json.has("nodes") && json.optJSONObject("nodes") != null
            val nodes = if (hasWrapper) json.getJSONObject("nodes") else json
            val nodeIds = nodes.keys().asSequence().toList()

            val loadImageIds = nodeIds.filter {
                nodes.optJSONObject(it)?.optString("class_type") == "LoadImage"
            }.toSet()
            if (loadImageIds.isEmpty()) return workflowJson

            val maskNodeId = ((nodeIds.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 0) + 1).toString()
            val maskNode = if (maskFilename != null) {
                JSONObject()
                    .put("class_type", "LoadImageMask")
                    .put("inputs", JSONObject().put("image", maskFilename).put("channel", "red"))
                    .put("_meta", JSONObject().put("title", "Load Mask"))
            } else {
                JSONObject()
                    .put("class_type", "SolidMask")
                    .put("inputs", JSONObject().put("value", 1.0).put("width", 512).put("height", 512))
                    .put("_meta", JSONObject().put("title", "Full Mask (img2img)"))
            }

            var redirected = 0
            for (nodeId in nodeIds) {
                val node = nodes.optJSONObject(nodeId) ?: continue
                val inputs = node.optJSONObject("inputs") ?: continue

                if (maskFilename == null && node.optString("class_type") == "VAEEncodeForInpaint") {
                    node.put("class_type", "VAEEncode")
                    inputs.remove("mask")
                    inputs.remove("grow_mask_by")
                    DebugLogger.d(TAG, "Node $nodeId: VAEEncodeForInpaint -> VAEEncode (no mask)")
                    continue
                }

                for (key in inputs.keys().asSequence().toList()) {
                    val v = inputs.opt(key)
                    if (v is JSONArray && v.length() >= 2 &&
                        v.optString(0) in loadImageIds && v.optInt(1) == 1
                    ) {
                        inputs.put(key, JSONArray().put(maskNodeId).put(0))
                        redirected++
                    }
                }
            }

            if (redirected > 0) nodes.put(maskNodeId, maskNode)
            DebugLogger.i(TAG, "Mask source: ${if (maskFilename != null) "uploaded mask" else "full (img2img)"}, redirected $redirected input(s)")
            json.toString()
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to rewire mask: ${e.message}")
            workflowJson
        }
    }
}
