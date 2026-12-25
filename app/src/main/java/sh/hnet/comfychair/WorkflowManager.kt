package sh.hnet.comfychair

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.model.NodeAttributeEdits
import sh.hnet.comfychair.model.WorkflowDefaults
import sh.hnet.comfychair.storage.WorkflowValuesStorage
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.util.BypassNodeResolver
import sh.hnet.comfychair.util.LoraInjectionUtils
import sh.hnet.comfychair.util.WorkflowJsonAnalyzer
import sh.hnet.comfychair.util.Obfuscator
import sh.hnet.comfychair.util.UuidUtils
import sh.hnet.comfychair.util.ValidationUtils
import sh.hnet.comfychair.workflow.TemplateKeyRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.InputStream

/**
 * WorkflowManager - Manages ComfyUI workflow JSON files
 *
 * This singleton handles:
 * - Loading workflow JSON files from res/raw (built-in) and internal storage (user-uploaded)
 * - Extracting workflow names and descriptions
 * - Validating workflows against required placeholders
 * - Replacing template variables with actual values
 * - Providing workflow data for API calls
 */
object WorkflowManager {

    private const val TAG = "Workflow"
    private const val USER_WORKFLOWS_PREFS = "UserWorkflowsPrefs"
    private const val USER_WORKFLOWS_KEY = "user_workflows_json"
    private const val USER_WORKFLOWS_DIR = "user_workflows"

    // Workflow data class
    data class Workflow(
        val id: String,
        val name: String,
        val description: String,
        val jsonContent: String,
        val type: WorkflowType,
        val isBuiltIn: Boolean,
        val defaults: WorkflowDefaults = WorkflowDefaults()
    )

    // Context initialization
    private lateinit var applicationContext: Context
    private var isInitialized = false

    /**
     * Initialize the WorkflowManager with application context.
     * Must be called before first use.
     */
    @Synchronized
    fun initialize(context: Context) {
        if (!isInitialized) {
            applicationContext = context.applicationContext
            loadAllWorkflows()
            isInitialized = true
            DebugLogger.i(TAG, "WorkflowManager initialized")
        }
    }

    /**
     * Ensure initialized, or initialize lazily with provided context.
     */
    fun ensureInitialized(context: Context) {
        if (!isInitialized) {
            initialize(context)
        }
    }

    // Constant - delegates to WorkflowJsonAnalyzer
    val PREFIX_TO_TYPE get() = WorkflowJsonAnalyzer.PREFIX_TO_TYPE

    // Available workflows loaded from res/raw and user storage
    private val workflows = mutableListOf<Workflow>()
    private val workflowValuesStorage by lazy { WorkflowValuesStorage(applicationContext) }

    // Workflow change notification - increments when workflows are added/updated/deleted
    // ViewModels can observe this to refresh their workflow lists
    private val _workflowsVersion = MutableStateFlow(0L)
    val workflowsVersion: StateFlow<Long> = _workflowsVersion.asStateFlow()

    /**
     * Load all workflows (built-in and user-uploaded)
     */
    private fun loadAllWorkflows() {
        workflows.clear()
        // Built-in samples only when enabled in settings (off by default)
        if (sh.hnet.comfychair.storage.AppSettings.isShowBuiltInWorkflows(applicationContext)) {
            loadBuiltInWorkflows()
        }
        loadUserWorkflows()
    }

    /**
     * Reload all workflows (call after adding/deleting user workflows)
     */
    fun reloadWorkflows() {
        loadAllWorkflows()
    }

    /**
     * Load built-in workflow JSON files from res/raw
     * Auto-discovers all workflow resources by scanning R.raw fields that match workflow prefixes
     */
    private fun loadBuiltInWorkflows() {
        // Get all workflow resource IDs by scanning R.raw fields
        val workflowResources = discoverWorkflowResources()

        for (resId in workflowResources) {
            try {
                val inputStream: InputStream = applicationContext.resources.openRawResource(resId)
                val jsonContent = inputStream.bufferedReader().use { it.readText() }
                val jsonObject = JSONObject(jsonContent)

                val name = jsonObject.optString("name", "Unnamed Workflow")
                val description = jsonObject.optString("description", "")
                val resourceName = applicationContext.resources.getResourceEntryName(resId)
                val type = parseWorkflowType(resourceName)
                if (type == null) {
                    // Old-format resource names (tti_checkpoint_*, tti_unet_*, etc.) are no longer supported
                    DebugLogger.w(TAG, "Skipping built-in workflow '$resourceName': unrecognized prefix")
                    continue
                }
                val defaults = WorkflowDefaults.fromJson(jsonObject.optJSONObject("defaults"))

                // Generate deterministic UUID from resource name
                val id = UuidUtils.generateDeterministicId(resourceName)

                workflows.add(Workflow(id, name, description, jsonContent, type, isBuiltIn = true, defaults))
            } catch (e: Exception) {
                // Failed to load workflow
            }
        }
    }

    /**
     * Discover all workflow resources in R.raw using reflection
     * Looks for fields matching workflow prefixes (tti_, iti_inpainting_, iti_editing_, ttv_, itv_)
     */
    private fun discoverWorkflowResources(): List<Int> {
        val resources = mutableListOf<Int>()
        val prefixes = PREFIX_TO_TYPE.keys

        try {
            // Use reflection to scan R.raw class fields
            val rawClass = R.raw::class.java
            for (field in rawClass.fields) {
                val fieldName = field.name
                // Check if field name matches any workflow prefix
                if (prefixes.any { fieldName.startsWith(it) }) {
                    try {
                        val resId = field.getInt(null)
                        resources.add(resId)
                    } catch (e: Exception) {
                        // Skip fields that can't be read
                    }
                }
            }
        } catch (e: Exception) {
            // Reflection failed, return empty list
        }

        return resources
    }

    /**
     * Load user-uploaded workflows from internal storage
     */
    private fun loadUserWorkflows() {
        val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
        val metadataJson = prefs.getString(USER_WORKFLOWS_KEY, null) ?: return

        try {
            val metadataArray = JSONArray(metadataJson)
            val dir = File(applicationContext.filesDir, USER_WORKFLOWS_DIR)

            for (i in 0 until metadataArray.length()) {
                val metadata = metadataArray.getJSONObject(i)
                val id = metadata.getString("id")
                val name = metadata.getString("name")
                val description = metadata.optString("description", "")
                val typeStr = metadata.getString("type")
                val filename = metadata.getString("filename")

                val type = try {
                    WorkflowType.valueOf(typeStr)
                } catch (e: Exception) {
                    // Old-format workflow types (TTI_CHECKPOINT, TTI_UNET, ITI_CHECKPOINT, ITI_UNET, ITE_UNET, TTV_UNET, ITV_UNET)
                    // are no longer supported. These workflows will be silently skipped.
                    DebugLogger.w(TAG, "Skipping workflow '$name': unsupported type '$typeStr' (old format)")
                    continue
                }

                val file = File(dir, filename)
                if (!file.exists()) continue

                val jsonContent = file.readText()
                val jsonObject = try {
                    JSONObject(jsonContent)
                } catch (e: Exception) {
                    null
                }
                val defaults = WorkflowDefaults.fromJson(jsonObject?.optJSONObject("defaults"))

                workflows.add(Workflow(id, name, description, jsonContent, type, isBuiltIn = false, defaults))
            }
        } catch (e: Exception) {
            // Failed to load user workflows
        }
    }

    // Workflow JSON analysis - delegates to WorkflowJsonAnalyzer

    /** Parse workflow type from filename prefix */
    fun parseWorkflowType(filename: String): WorkflowType? =
        WorkflowJsonAnalyzer.parseWorkflowType(filename)

    /** Detect workflow type by analyzing JSON content */
    fun detectWorkflowType(jsonContent: String): WorkflowType? =
        WorkflowJsonAnalyzer.detectWorkflowType(jsonContent)

    /** Validate workflow JSON by checking for required input keys */
    fun validateWorkflowKeys(jsonContent: String, type: WorkflowType): WorkflowValidationResult =
        WorkflowJsonAnalyzer.validateWorkflowKeys(jsonContent, type)

    /** Extract all class_type values from workflow JSON */
    fun extractClassTypes(jsonContent: String): Result<Set<String>> =
        WorkflowJsonAnalyzer.extractClassTypes(jsonContent)

    /** Validate workflow nodes against available server nodes */
    fun validateNodesAgainstServer(
        workflowClassTypes: Set<String>,
        availableNodes: Set<String>
    ): List<String> =
        WorkflowJsonAnalyzer.validateNodesAgainstServer(workflowClassTypes, availableNodes)

    /**
     * Check if workflow name is already taken
     * @param name The name to check
     * @param excludeWorkflowId Optional workflow ID to exclude from the check (used when editing)
     */
    fun isWorkflowNameTaken(name: String, excludeWorkflowId: String? = null): Boolean {
        return workflows.any { workflow ->
            workflow.name.equals(name, ignoreCase = true) &&
            (excludeWorkflowId == null || workflow.id != excludeWorkflowId)
        }
    }

    /**
     * Generate a unique name for duplicating a workflow.
     * Returns "Name (1)", "Name (2)", etc. until a unique name is found.
     * The original name is kept intact, e.g. "My Workflow (2)" becomes "My Workflow (2) (1)".
     */
    fun generateUniqueDuplicateName(originalName: String): String {
        val existingNames = workflows.map { it.name }.toSet()

        // Find all numbers already used with this exact base name
        val numberPattern = Regex("""^\Q$originalName\E \((\d+)\)$""", RegexOption.IGNORE_CASE)
        val usedNumbers = existingNames.mapNotNull { name ->
            numberPattern.matchEntire(name)?.groupValues?.get(1)?.toIntOrNull()
        }.toSet()

        // Find the next available number starting from 1
        var nextNumber = 1
        while (nextNumber in usedNumbers) {
            nextNumber++
        }

        return "$originalName ($nextNumber)"
    }

    /**
     * Duplicate a workflow (built-in or user) as a new user workflow.
     * The duplicate is always a user workflow that can be edited.
     */
    fun duplicateWorkflow(
        sourceWorkflowId: String,
        newName: String,
        newDescription: String
    ): Result<Workflow> {
        val sourceWorkflow = workflows.find { it.id == sourceWorkflowId }
            ?: return Result.failure(Exception("Source workflow not found"))

        // Validate new name
        val nameError = validateWorkflowName(newName)
        if (nameError != null) {
            return Result.failure(Exception(nameError))
        }

        // Check for duplicate name
        if (isWorkflowNameTaken(newName)) {
            return Result.failure(Exception("A workflow with this name already exists"))
        }

        // Generate filename for the new workflow
        val filename = generateFilename(sourceWorkflow.type, newName)

        // Parse and update the JSON with new name and description
        val json = try {
            JSONObject(sourceWorkflow.jsonContent)
        } catch (e: Exception) {
            return Result.failure(Exception("Failed to parse source workflow"))
        }

        // Update metadata in the JSON
        if (json.has("name")) {
            json.put("name", newName)
        }
        if (json.has("description")) {
            json.put("description", newDescription)
        }

        val updatedJsonContent = json.toString(2)

        // Save the new workflow file
        val dir = File(applicationContext.filesDir, USER_WORKFLOWS_DIR)
        if (!dir.exists()) dir.mkdirs()

        val file = File(dir, filename)
        try {
            file.writeText(updatedJsonContent)
        } catch (e: Exception) {
            return Result.failure(Exception("Failed to save workflow: ${e.message ?: ""}"))
        }

        // Create the new workflow entry with a random UUID
        val newId = UuidUtils.generateRandomId()

        // Clean placeholders from copied defaults - they should be null so ViewModels use proper fallbacks
        val cleanedDefaults = sourceWorkflow.defaults.copy(
            samplerName = sourceWorkflow.defaults.samplerName?.takeIf { !isPlaceholder(it) },
            scheduler = sourceWorkflow.defaults.scheduler?.takeIf { !isPlaceholder(it) },
            negativePrompt = sourceWorkflow.defaults.negativePrompt?.takeIf { !isPlaceholder(it) }
        )

        val newWorkflow = Workflow(
            id = newId,
            name = newName,
            description = newDescription,
            jsonContent = updatedJsonContent,
            type = sourceWorkflow.type,
            isBuiltIn = false,
            defaults = cleanedDefaults
        )

        // Save metadata
        val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
        val existingJson = prefs.getString(USER_WORKFLOWS_KEY, null)
        val metadataArray = if (existingJson != null) JSONArray(existingJson) else JSONArray()

        val newMetadata = JSONObject().apply {
            put("id", newId)
            put("filename", filename)
            put("name", newName)
            put("description", newDescription)
            put("type", sourceWorkflow.type.name)
            put("defaults", WorkflowDefaults.toJson(newWorkflow.defaults))
        }
        metadataArray.put(newMetadata)

        prefs.edit().putString(USER_WORKFLOWS_KEY, metadataArray.toString()).apply()

        // Add to in-memory list
        workflows.add(newWorkflow)

        DebugLogger.i(TAG, "Duplicated workflow: ${sourceWorkflow.name} -> $newName (id: $newId)")

        _workflowsVersion.value++
        return Result.success(newWorkflow)
    }

    /**
     * Export a workflow to ComfyUI format (just the nodes, without our wrapper metadata).
     * This is the inverse of importing - strips name, description, defaults, fieldMappings
     * and returns only the raw ComfyUI workflow JSON.
     *
     * @return Result containing the JSON string in ComfyUI format, or error
     */
    fun exportWorkflowToComfyUIFormat(workflowId: String): Result<String> {
        val workflow = workflows.find { it.id == workflowId }
            ?: return Result.failure(Exception("Workflow not found"))

        val json = try {
            JSONObject(workflow.jsonContent)
        } catch (e: Exception) {
            return Result.failure(Exception("Failed to parse workflow JSON"))
        }

        // Extract the nodes object (ComfyUI format is just the nodes)
        val nodesJson = if (json.has("nodes") && json.optJSONObject("nodes") != null) {
            json.getJSONObject("nodes")
        } else {
            // Already in raw format
            json
        }

        // Replace any placeholders ({{placeholder}}) with default values if available
        val defaults = workflow.defaults
        for (nodeId in nodesJson.keys()) {
            val node = nodesJson.optJSONObject(nodeId) ?: continue
            val inputs = node.optJSONObject("inputs") ?: continue

            for (inputKey in inputs.keys()) {
                val value = inputs.opt(inputKey)
                if (value is String && value.startsWith("{{") && value.endsWith("}}")) {
                    // This is a placeholder, try to replace with default
                    val placeholderName = value.substring(2, value.length - 2)
                    val defaultValue = getDefaultValueForPlaceholder(placeholderName, defaults)
                    if (defaultValue != null) {
                        inputs.put(inputKey, defaultValue)
                    }
                }
            }
        }

        DebugLogger.i(TAG, "Exported workflow to ComfyUI format: ${workflow.name}")

        return Result.success(nodesJson.toString(2))
    }

    /**
     * Export a workflow in internal format (preserves placeholders, groups, notes, etc.).
     * This exports the complete workflow JSON as stored internally.
     *
     * @return Result containing the JSON string in internal format, or error
     */
    fun exportWorkflowInternal(workflowId: String): Result<String> {
        val workflow = workflows.find { it.id == workflowId }
            ?: return Result.failure(Exception("Workflow not found"))

        return try {
            // Parse and re-format with indentation for readability
            val json = JSONObject(workflow.jsonContent)
            DebugLogger.i(TAG, "Exported workflow in internal format: ${workflow.name}")
            Result.success(json.toString(2))
        } catch (e: Exception) {
            Result.failure(Exception("Failed to parse workflow JSON"))
        }
    }

    /**
     * Get default value for a placeholder name.
     */
    private fun getDefaultValueForPlaceholder(placeholder: String, defaults: WorkflowDefaults): Any? {
        return when (placeholder) {
            "width" -> defaults.width
            "height" -> defaults.height
            "steps" -> defaults.steps
            "cfg" -> defaults.cfg
            "sampler_name", "sampler" -> defaults.samplerName
            "scheduler" -> defaults.scheduler
            "denoise" -> 1.0  // Common default
            "positive_prompt", "positive_text" -> ""
            "negative_prompt", "negative_text" -> defaults.negativePrompt ?: ""
            "seed" -> -1  // Random seed
            "batch_size" -> 1  // Default batch size
            "megapixels" -> defaults.megapixels
            "length" -> defaults.length
            "frame_rate", "fps" -> defaults.frameRate
            else -> null
        }
    }

    /**
     * Get model options for a specific field based on the workflow's actual node type.
     * Returns node-specific options (e.g., only GGUF files for UnetLoaderGGUF)
     * or null if node type can't be determined (caller should fall back to global options).
     */
    fun getNodeSpecificOptionsForField(workflowId: String, fieldKey: String): List<String>? {
        val workflow = getWorkflowById(workflowId) ?: return null
        val json = try {
            JSONObject(workflow.jsonContent)
        } catch (e: Exception) {
            return null
        }
        val nodesJson = if (json.has("nodes")) json.optJSONObject("nodes") ?: json else json

        // Find the placeholder pattern for this field
        val placeholderName = TemplateKeyRegistry.getPlaceholderForKey(fieldKey)
        val placeholder = "{{$placeholderName}}"

        // Search nodes for the one containing this placeholder
        val nodeIds = nodesJson.keys()
        while (nodeIds.hasNext()) {
            val nodeId = nodeIds.next()
            val node = nodesJson.optJSONObject(nodeId) ?: continue
            val inputs = node.optJSONObject("inputs") ?: continue
            val classType = node.optString("class_type")

            // Check if any input has our placeholder
            val inputKeys = inputs.keys()
            while (inputKeys.hasNext()) {
                val inputKey = inputKeys.next()
                val value = inputs.optString(inputKey, "")
                if (value == placeholder) {
                    // Found the node! Get its options from NodeTypeRegistry
                    val nodeDefinition = ConnectionManager.nodeTypeRegistry.getNodeDefinition(classType)
                    return nodeDefinition?.inputs
                        ?.find { it.name == inputKey }
                        ?.options
                }
            }
        }
        return null
    }

    /**
     * Generate a sanitized filename for export (without type prefix).
     */
    fun generateExportFilename(workflowName: String): String {
        val sanitized = workflowName
            .replace(Regex("[^a-zA-Z0-9 _\\-]"), "")
            .replace(Regex("\\s+"), "_")
            .trim('_')
        return "$sanitized.json"
    }

    /**
     * Generate filename from workflow type and name
     */
    fun generateFilename(type: WorkflowType, name: String): String {
        val prefix = PREFIX_TO_TYPE.entries.find { it.value == type }?.key ?: "tti_"
        val sanitizedName = name.lowercase()
            .replace(Regex("[^a-z0-9]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
        return "${prefix}${sanitizedName}.json"
    }

    /**
     * Check if a filename already exists in user workflows
     */
    fun isFilenameExists(filename: String): Boolean {
        val dir = File(applicationContext.filesDir, USER_WORKFLOWS_DIR)
        return File(dir, filename).exists()
    }

    /**
     * Validate workflow name format
     * @return error message if invalid, null if valid
     */
    fun validateWorkflowName(name: String): String? {
        return ValidationUtils.validateWorkflowName(name, applicationContext)
    }

    /**
     * Validate workflow description format
     * @return error message if invalid, null if valid
     */
    fun validateWorkflowDescription(description: String): String? {
        return ValidationUtils.validateWorkflowDescription(description, applicationContext)
    }

    /**
     * Add a user workflow with explicit type and field mappings
     * This is used for the new upload flow where the user selects the type
     */
    fun addUserWorkflowWithMapping(
        name: String,
        description: String,
        jsonContent: String,
        type: WorkflowType,
        fieldMappings: Map<String, Pair<String, String>>  // fieldKey -> (nodeId, inputKey)
    ): Result<Workflow> {
        // Parse JSON
        val json = try {
            JSONObject(jsonContent)
        } catch (e: Exception) {
            return Result.failure(Exception("Invalid JSON: ${e.message}"))
        }

        val (finalJson, defaults) = buildMappedWorkflowJson(json, name, description, type, fieldMappings)

        // Generate filename
        val filename = generateFilename(type, name)

        // Check for duplicate filename
        if (isFilenameExists(filename)) {
            return Result.failure(Exception("Workflow with this name already exists"))
        }

        // Save file
        val dir = File(applicationContext.filesDir, USER_WORKFLOWS_DIR)
        if (!dir.exists()) dir.mkdirs()

        val file = File(dir, filename)
        try {
            file.writeText(finalJson.toString(2))
        } catch (e: Exception) {
            return Result.failure(Exception("Failed to save workflow: ${e.message ?: ""}"))
        }

        // Save metadata with UUID
        val id = UuidUtils.generateRandomId()
        val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
        val existingJson = prefs.getString(USER_WORKFLOWS_KEY, null)
        val metadataArray = if (existingJson != null) JSONArray(existingJson) else JSONArray()

        val newMetadata = JSONObject().apply {
            put("id", id)
            put("name", name)
            put("description", description)
            put("type", type.name)
            put("filename", filename)
        }
        metadataArray.put(newMetadata)

        prefs.edit().putString(USER_WORKFLOWS_KEY, metadataArray.toString()).apply()

        val workflow = Workflow(id, name, description, finalJson.toString(2), type, isBuiltIn = false, defaults)
        workflows.add(workflow)

        _workflowsVersion.value++
        return Result.success(workflow)
    }

    /**
     * Shared by [addUserWorkflowWithMapping] and [updateUserWorkflowWithMapping]:
     * replaces mapped input values with placeholders, clears stale/unmapped placeholders,
     * extracts defaults from the original values and builds the wrapped workflow JSON.
     * Note: [json] is modified in place.
     *
     * @return The wrapped workflow JSON and the extracted defaults
     */
    private fun buildMappedWorkflowJson(
        json: JSONObject,
        name: String,
        description: String,
        type: WorkflowType,
        fieldMappings: Map<String, Pair<String, String>>  // fieldKey -> (nodeId, inputKey)
    ): Pair<JSONObject, WorkflowDefaults> {
        // Check if already wrapped
        val isWrapped = json.has("nodes") && json.optJSONObject("nodes") != null
        val nodesJson = if (isWrapped) json.getJSONObject("nodes") else json

        // Extract original values before replacing with placeholders to create defaults
        val extractedDefaults = mutableMapOf<String, Any>()
        fieldMappings.forEach { (fieldKey, mapping) ->
            val (nodeId, inputKey) = mapping
            val nodeJson = nodesJson.optJSONObject(nodeId)
            if (nodeJson != null) {
                val inputsJson = nodeJson.optJSONObject("inputs")
                if (inputsJson != null && inputsJson.has(inputKey)) {
                    val originalValue = inputsJson.get(inputKey)
                    // Only capture numeric and string values as defaults (not model names, but include prompts and params)
                    // Skip placeholder strings - they should be replaced with actual defaults by ViewModels
                    if (originalValue is Number || (originalValue is String && fieldKey in listOf(
                            "width", "height", "steps", "cfg", "sampler_name", "scheduler",
                            "megapixels", "length", "frame_rate", "negative_text"
                        ))) {
                        if (!isPlaceholder(originalValue)) {
                            extractedDefaults[fieldKey] = originalValue
                        }
                    }
                }
            }
        }

        // Apply field mappings - replace values with placeholders
        fieldMappings.forEach { (fieldKey, mapping) ->
            val (nodeId, inputKey) = mapping
            val nodeJson = nodesJson.optJSONObject(nodeId)
            if (nodeJson != null) {
                val inputsJson = nodeJson.optJSONObject("inputs")
                if (inputsJson != null && inputsJson.has(inputKey)) {
                    // Convert input key to proper placeholder name
                    // e.g., "text" -> "positive_prompt", "ckpt_name" -> "checkpoint"
                    val placeholderName = TemplateKeyRegistry.getPlaceholderForKey(fieldKey)
                    inputsJson.put(inputKey, "{{$placeholderName}}")
                }
            }
        }

        // Build reverse map: placeholder name -> target node ID for all mapped fields
        val placeholderToTargetNodeId = fieldMappings.entries.associate { (fieldKey, mapping) ->
            TemplateKeyRegistry.getPlaceholderForKey(fieldKey) to mapping.first
        }

        // Remove stale and unmapped placeholders in a single pass:
        // - Stale: node still holds {{placeholder}} for a MAPPED field but is no longer the
        //   target node (left over when the user re-saves with a different node selected).
        //   replaceCommonPlaceholders() does a global String.replace, so a stale placeholder
        //   in an unrelated node (e.g. {{latent_upscale_model}} in UltralyticsDetectorProvider)
        //   would receive the wrong value and cause a server 400 error.
        // - Unmapped: node holds {{placeholder}} for an optional field that has no mapping at all.
        val mappedFieldKeys = fieldMappings.keys
        val allOptionalKeys = TemplateKeyRegistry.getOptionalKeysForType(type)
        val unmappedOptionalKeys = allOptionalKeys - mappedFieldKeys
        val placeholderRegex = Regex("\\{\\{(\\w+)\\}\\}")

        for (nodeId in nodesJson.keys()) {
            val node = nodesJson.optJSONObject(nodeId) ?: continue
            val inputs = node.optJSONObject("inputs") ?: continue

            for (inputKey in inputs.keys().asSequence().toList()) {
                val value = inputs.optString(inputKey, "")
                val placeholderMatch = placeholderRegex.find(value) ?: continue
                val placeholderName = placeholderMatch.groupValues[1]

                // Case 1: placeholder belongs to a mapped field but this is not the target node
                val targetNodeId = placeholderToTargetNodeId[placeholderName]
                if (targetNodeId != null && nodeId != targetNodeId) {
                    inputs.put(inputKey, "")
                    continue
                }

                // Case 2: placeholder belongs to an unmapped optional field
                val fieldKey = TemplateKeyRegistry.getJsonKeyForPlaceholder(placeholderName)
                if (placeholderName in unmappedOptionalKeys || fieldKey in unmappedOptionalKeys) {
                    inputs.put(inputKey, "")
                }
            }
        }

        // Create defaults object from extracted values
        // Field visibility is determined by placeholder detection, not by has* flags
        val defaults = WorkflowDefaults(
            width = (extractedDefaults["width"] as? Number)?.toInt(),
            height = (extractedDefaults["height"] as? Number)?.toInt(),
            steps = (extractedDefaults["steps"] as? Number)?.toInt(),
            cfg = (extractedDefaults["cfg"] as? Number)?.toFloat(),
            samplerName = extractedDefaults["sampler_name"] as? String,
            scheduler = extractedDefaults["scheduler"] as? String,
            negativePrompt = extractedDefaults["negative_text"] as? String,
            megapixels = (extractedDefaults["megapixels"] as? Number)?.toFloat(),
            length = (extractedDefaults["length"] as? Number)?.toInt(),
            frameRate = (extractedDefaults["frame_rate"] as? Number)?.toInt()
        )

        // Create wrapped JSON with metadata and defaults
        val finalJson = JSONObject().apply {
            put("name", name)
            put("description", description)
            // Add defaults if any were extracted
            val defaultsJson = WorkflowDefaults.toJson(defaults)
            if (defaultsJson.length() > 0) {
                put("defaults", defaultsJson)
            }
            put("nodes", nodesJson)
            // Include groups if present in original JSON
            if (isWrapped && json.has("groups")) {
                put("groups", json.getJSONArray("groups"))
            }
            // Include notes if present in original JSON
            if (isWrapped && json.has("notes")) {
                put("notes", json.getJSONArray("notes"))
            }
            // Include manual_placement if present in original JSON
            if (isWrapped && json.has("manual_placement")) {
                put("manual_placement", json.getBoolean("manual_placement"))
            }
            // Store field mappings for reference
            if (fieldMappings.isNotEmpty()) {
                put("fieldMappings", JSONObject().apply {
                    fieldMappings.forEach { (fieldKey, mapping) ->
                        put(fieldKey, JSONObject().apply {
                            put("nodeId", mapping.first)
                            put("inputKey", mapping.second)
                        })
                    }
                })
            }
        }

        return finalJson to defaults
    }

    /**
     * Update an existing user workflow's JSON structure with new field mappings.
     * Preserves the workflow's name, description, and type.
     * @return Result with the updated Workflow or error message
     */
    fun updateUserWorkflowWithMapping(
        workflowId: String,
        jsonContent: String,
        fieldMappings: Map<String, Pair<String, String>>  // fieldKey -> (nodeId, inputKey)
    ): Result<Workflow> {
        // Find existing workflow
        val existingWorkflow = workflows.find { it.id == workflowId }
            ?: return Result.failure(Exception("Workflow not found"))

        if (existingWorkflow.isBuiltIn) {
            return Result.failure(Exception("Cannot edit built-in workflows"))
        }

        // Parse JSON
        val json = try {
            JSONObject(jsonContent)
        } catch (e: Exception) {
            return Result.failure(Exception("Invalid JSON: ${e.message}"))
        }

        val (finalJson, defaults) = buildMappedWorkflowJson(
            json,
            existingWorkflow.name,
            existingWorkflow.description,
            existingWorkflow.type,
            fieldMappings
        )

        // Get filename from preferences
        val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
        val metadataJson = prefs.getString(USER_WORKFLOWS_KEY, null)
            ?: return Result.failure(Exception("Workflow metadata not found"))

        var filename: String? = null
        val metadataArray = JSONArray(metadataJson)
        for (i in 0 until metadataArray.length()) {
            val metadata = metadataArray.getJSONObject(i)
            if (metadata.getString("id") == workflowId) {
                filename = metadata.getString("filename")
                break
            }
        }

        if (filename == null) {
            return Result.failure(Exception("Workflow file not found"))
        }

        // Save file
        val dir = File(applicationContext.filesDir, USER_WORKFLOWS_DIR)
        val file = File(dir, filename)
        try {
            file.writeText(finalJson.toString(2))
        } catch (e: Exception) {
            return Result.failure(Exception("Failed to save: ${e.message}"))
        }

        // Update in-memory list
        val workflowIndex = workflows.indexOfFirst { it.id == workflowId }
        if (workflowIndex >= 0) {
            val updatedWorkflow = existingWorkflow.copy(
                jsonContent = finalJson.toString(2),
                defaults = defaults
            )
            workflows[workflowIndex] = updatedWorkflow
            _workflowsVersion.value++
            return Result.success(updatedWorkflow)
        }

        return Result.failure(Exception("Failed to update workflow list"))
    }

    /**
     * Delete a user workflow
     */
    fun deleteUserWorkflow(workflowId: String): Boolean {
        val workflow = workflows.find { it.id == workflowId }
        if (workflow == null || workflow.isBuiltIn) return false

        // Remove from list
        workflows.removeAll { it.id == workflowId }

        // Remove file
        val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
        val existingJson = prefs.getString(USER_WORKFLOWS_KEY, null) ?: return false

        try {
            val metadataArray = JSONArray(existingJson)
            var filename: String? = null
            val newArray = JSONArray()

            for (i in 0 until metadataArray.length()) {
                val metadata = metadataArray.getJSONObject(i)
                if (metadata.getString("id") == workflowId) {
                    filename = metadata.getString("filename")
                } else {
                    newArray.put(metadata)
                }
            }

            // Delete file
            filename?.let {
                val file = File(applicationContext.filesDir, "$USER_WORKFLOWS_DIR/$it")
                file.delete()
            }

            // Update preferences
            prefs.edit().putString(USER_WORKFLOWS_KEY, newArray.toString()).apply()

            _workflowsVersion.value++
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * Clear all user-uploaded workflows
     */
    fun clearAllUserWorkflows(): Boolean {
        try {
            // Remove all user workflows from the list
            workflows.removeAll { !it.isBuiltIn }

            // Delete all files in user workflows directory
            val dir = File(applicationContext.filesDir, USER_WORKFLOWS_DIR)
            if (dir.exists()) {
                dir.listFiles()?.forEach { file ->
                    file.delete()
                }
            }

            // Clear preferences
            val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
            prefs.edit().remove(USER_WORKFLOWS_KEY).apply()

            _workflowsVersion.value++
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * Update user workflow metadata (name and description)
     */
    fun updateUserWorkflowMetadata(workflowId: String, name: String, description: String): Boolean {
        val workflowIndex = workflows.indexOfFirst { it.id == workflowId }
        if (workflowIndex == -1) return false

        val workflow = workflows[workflowIndex]
        if (workflow.isBuiltIn) return false

        // Update in list
        workflows[workflowIndex] = workflow.copy(name = name, description = description)

        // Update in preferences
        val prefs = applicationContext.getSharedPreferences(USER_WORKFLOWS_PREFS, Context.MODE_PRIVATE)
        val existingJson = prefs.getString(USER_WORKFLOWS_KEY, null) ?: return false

        try {
            val metadataArray = JSONArray(existingJson)

            for (i in 0 until metadataArray.length()) {
                val metadata = metadataArray.getJSONObject(i)
                if (metadata.getString("id") == workflowId) {
                    metadata.put("name", name)
                    metadata.put("description", description)
                    break
                }
            }

            prefs.edit().putString(USER_WORKFLOWS_KEY, metadataArray.toString()).apply()
            _workflowsVersion.value++
            return true
        } catch (e: Exception) {
            return false
        }
    }

    /**
     * Get all workflows
     */
    fun getAllWorkflows(): List<Workflow> = workflows.toList()

    /**
     * Get workflows by type
     */
    fun getWorkflowsByType(type: WorkflowType): List<Workflow> {
        return workflows.filter { it.type == type }.sortedBy { it.name.lowercase() }
    }

    /**
     * Get workflow by name
     */
    fun getWorkflowByName(name: String): Workflow? {
        return workflows.find { it.name == name }
    }

    /**
     * Get workflow by ID
     */
    fun getWorkflowById(id: String): Workflow? {
        return workflows.find { it.id == id }
    }

    /**
     * Get workflow defaults by workflow ID
     */
    fun getWorkflowDefaultsById(workflowId: String): WorkflowDefaults? {
        return getWorkflowById(workflowId)?.defaults
    }

    /**
     * Get all placeholders (template variables) used in a workflow.
     * This scans the workflow JSON for {{placeholder}} patterns and returns
     * the set of placeholder names (without the braces).
     *
     * @param workflowId The workflow ID to analyze
     * @return Set of placeholder names found in the workflow, or empty set if workflow not found
     */
    fun getWorkflowPlaceholders(workflowId: String): Set<String> {
        val workflow = getWorkflowById(workflowId) ?: return emptySet()
        return extractPlaceholdersFromJson(workflow.jsonContent)
    }

    /**
     * Extract all placeholders from a workflow JSON string.
     */
    private fun extractPlaceholdersFromJson(jsonContent: String): Set<String> {
        val placeholderRegex = """\{\{(\w+)\}\}""".toRegex()
        return placeholderRegex.findAll(jsonContent)
            .map { it.groupValues[1] }
            .toSet()
    }

    // Bypass handling - delegates to BypassNodeResolver

    /**
     * Apply bypass logic to a workflow JSON before submission to ComfyUI API.
     * Delegates to BypassNodeResolver.
     */
    fun applyBypassedNodes(workflowJson: String): String =
        BypassNodeResolver.applyBypassedNodes(workflowJson)

    // LoRA chain injection - delegates to LoraInjectionUtils

    /**
     * Inject a chain of LoRA loaders into a workflow JSON.
     * Delegates to LoraInjectionUtils.
     */
    fun injectLoraChain(
        workflowJson: String,
        loraChain: List<sh.hnet.comfychair.model.LoraSelection>,
        workflowType: WorkflowType
    ): String = LoraInjectionUtils.injectLoraChain(workflowJson, loraChain, workflowType)

    /**
     * Inject additional LoRAs into a video workflow.
     * Delegates to LoraInjectionUtils.
     */
    fun injectAdditionalVideoLoras(
        workflowJson: String,
        additionalLoraChain: List<sh.hnet.comfychair.model.LoraSelection>,
        isHighNoise: Boolean
    ): String = LoraInjectionUtils.injectAdditionalVideoLoras(workflowJson, additionalLoraChain, isHighNoise)

    /**
     * Apply node attribute edits from storage to the processed workflow JSON.
     * This allows users to customize node attributes via the Workflow Editor
     * that will be applied when generating.
     *
     * @param processedJson The workflow JSON after placeholder replacement
     * @param workflowId The workflow ID to load edits for
     * @return The JSON with node attribute edits applied
     */
    private fun applyNodeAttributeEdits(processedJson: String, workflowId: String): String {
        // Load edits from storage
        val serverId = sh.hnet.comfychair.connection.ConnectionManager.currentServerId ?: run {
            DebugLogger.w(TAG, "applyNodeAttributeEdits: No serverId (ConnectionManager.currentServerId is null)")
            return processedJson
        }
        val values = workflowValuesStorage.loadValues(serverId, workflowId) ?: run {
            DebugLogger.d(TAG, "applyNodeAttributeEdits: No saved values for server=$serverId, workflow=$workflowId")
            return processedJson
        }
        val editsJson = values.nodeAttributeEdits ?: run {
            DebugLogger.d(TAG, "applyNodeAttributeEdits: No node edits in saved values for server=$serverId, workflow=$workflowId")
            return processedJson
        }
        val edits = NodeAttributeEdits.fromJson(editsJson)

        if (edits.isEmpty()) return processedJson

        // Parse the workflow JSON
        val json = try {
            JSONObject(processedJson)
        } catch (e: Exception) {
            DebugLogger.e(TAG, "Failed to parse workflow JSON for edits: ${e.message}")
            return processedJson
        }

        // Get the nodes object (could be at root level or under "nodes" key)
        val nodesJson = if (json.has("nodes")) {
            json.optJSONObject("nodes") ?: json
        } else {
            json
        }

        // Apply edits to each node
        var modified = false
        edits.edits.forEach { (nodeId, nodeEdits) ->
            val node = nodesJson.optJSONObject(nodeId)
            if (node != null) {
                val inputs = node.optJSONObject("inputs")
                if (inputs != null) {
                    nodeEdits.forEach { (inputName, value) ->
                        // Only apply if input exists (don't add new inputs)
                        if (inputs.has(inputName)) {
                            when (value) {
                                is String -> inputs.put(inputName, value)
                                is Int -> inputs.put(inputName, value)
                                is Long -> inputs.put(inputName, value.toInt())
                                is Float -> inputs.put(inputName, value.toDouble())
                                is Double -> inputs.put(inputName, value)
                                is Boolean -> inputs.put(inputName, value)
                                else -> inputs.put(inputName, value.toString())
                            }
                            modified = true
                            DebugLogger.d(TAG, "Applied edit: node $nodeId, $inputName = $value")
                        }
                    }
                }
            }
        }

        return if (modified) json.toString() else processedJson
    }

    /**
     * Debug-log the model selection shared by the prepare*WorkflowById functions.
     */
    private fun logModelSelection(
        checkpoint: String,
        unet: String,
        lora: String?,
        highnoiseUnet: String,
        lownoiseUnet: String,
        highnoiseLora: String,
        lownoiseLora: String,
        vae: String
    ) {
        if (checkpoint.isNotEmpty()) DebugLogger.d(TAG, "Checkpoint: ${Obfuscator.modelName(checkpoint)}")
        if (unet.isNotEmpty()) DebugLogger.d(TAG, "UNET: ${Obfuscator.modelName(unet)}")
        lora?.let { DebugLogger.d(TAG, "LoRA: ${Obfuscator.modelName(it)}") }
        if (highnoiseUnet.isNotEmpty()) DebugLogger.d(TAG, "High-noise UNET: ${Obfuscator.modelName(highnoiseUnet)}")
        if (lownoiseUnet.isNotEmpty()) DebugLogger.d(TAG, "Low-noise UNET: ${Obfuscator.modelName(lownoiseUnet)}")
        if (highnoiseLora.isNotEmpty()) DebugLogger.d(TAG, "High-noise LoRA: ${Obfuscator.modelName(highnoiseLora)}")
        if (lownoiseLora.isNotEmpty()) DebugLogger.d(TAG, "Low-noise LoRA: ${Obfuscator.modelName(lownoiseLora)}")
        if (vae.isNotEmpty()) DebugLogger.d(TAG, "VAE: ${Obfuscator.modelName(vae)}")
    }

    /**
     * Prepare workflow JSON with actual parameter values (by workflow ID)
     */
    fun prepareWorkflowById(
        workflowId: String,
        positivePrompt: String,
        negativePrompt: String = "",
        // Single-model patterns
        checkpoint: String = "",
        unet: String = "",
        lora: String? = null,  // Mandatory LoRA (single selection dropdown)
        // Dual-model patterns (for unified support)
        highnoiseUnet: String = "",
        lownoiseUnet: String = "",
        highnoiseLora: String = "",
        lownoiseLora: String = "",
        // Common models
        vae: String = "",
        clip: String? = null,
        clip1: String? = null,
        clip2: String? = null,
        clip3: String? = null,
        clip4: String? = null,
        textEncoder: String? = null,
        latentUpscaleModel: String? = null,
        width: Int,
        height: Int,
        steps: Int,
        cfg: Float = 8.0f,
        samplerName: String = "euler",
        scheduler: String = "normal",
        seed: Long? = null,
        randomSeed: Boolean = true,
        denoise: Float? = null,
        batchSize: Int? = null,
        upscaleMethod: String? = null,
        scaleBy: Float? = null,
        stopAtClipLayer: Int? = null
    ): String? {
        val workflow = getWorkflowById(workflowId) ?: return null
        DebugLogger.i(TAG, "Preparing workflow: ${workflow.name} (id: $workflowId)")
        DebugLogger.d(TAG, "Prompt: ${Obfuscator.prompt(positivePrompt)}")
        DebugLogger.d(TAG, "Dimensions: ${width}x${height}, Steps: $steps, CFG: $cfg")
        DebugLogger.d(TAG, "Sampler: $samplerName, Scheduler: $scheduler")
        logModelSelection(checkpoint, unet, lora, highnoiseUnet, lownoiseUnet, highnoiseLora, lownoiseLora, vae)
        clip?.let { DebugLogger.d(TAG, "CLIP: ${Obfuscator.modelName(it)}") }
        clip1?.let { DebugLogger.d(TAG, "CLIP1: ${Obfuscator.modelName(it)}") }
        clip2?.let { DebugLogger.d(TAG, "CLIP2: ${Obfuscator.modelName(it)}") }
        clip3?.let { DebugLogger.d(TAG, "CLIP3: ${Obfuscator.modelName(it)}") }
        clip4?.let { DebugLogger.d(TAG, "CLIP4: ${Obfuscator.modelName(it)}") }

        // Determine actual seed value - use provided seed if randomSeed is false, otherwise generate random
        val actualSeed = if (randomSeed) (0..999999999999).random() else (seed ?: 0)

        var processedJson = WorkflowPlaceholders.replacePromptAndModelPlaceholders(
            json = workflow.jsonContent,
            positivePrompt = positivePrompt,
            negativePrompt = negativePrompt,
            checkpoint = checkpoint,
            unet = unet,
            lora = lora,
            highnoiseUnet = highnoiseUnet,
            lownoiseUnet = lownoiseUnet,
            highnoiseLora = highnoiseLora,
            lownoiseLora = lownoiseLora,
            vae = vae,
            clip = clip,
            clip1 = clip1,
            clip2 = clip2,
            clip3 = clip3,
            clip4 = clip4,
            textEncoder = textEncoder,
            latentUpscaleModel = latentUpscaleModel
        )

        // Common parameter placeholders (unified handling)
        processedJson = WorkflowPlaceholders.replaceCommonPlaceholders(
            json = processedJson,
            seed = actualSeed,
            steps = steps,
            cfg = cfg,
            samplerName = samplerName,
            scheduler = scheduler,
            denoise = denoise,
            batchSize = batchSize,
            width = width,
            height = height,
            upscaleMethod = upscaleMethod,
            scaleBy = scaleBy,
            stopAtClipLayer = stopAtClipLayer
        )

        // Apply node attribute edits from the Workflow Editor
        return applyBypassedNodes(applyNodeAttributeEdits(processedJson, workflow.id))
    }

    /**
     * Prepare Image-to-image workflow JSON with actual parameter values (by workflow ID)
     */
    fun prepareImageToImageWorkflowById(
        workflowId: String,
        positivePrompt: String,
        negativePrompt: String = "",
        // Single-model patterns
        checkpoint: String = "",
        unet: String = "",
        lora: String? = null,  // Mandatory LoRA (single selection dropdown)
        // Dual-model patterns (for unified support)
        highnoiseUnet: String = "",
        lownoiseUnet: String = "",
        highnoiseLora: String = "",
        lownoiseLora: String = "",
        // Common models
        vae: String = "",
        clip: String = "",
        clip1: String? = null,
        clip2: String? = null,
        clip3: String? = null,
        clip4: String? = null,
        textEncoder: String? = null,
        latentUpscaleModel: String? = null,
        megapixels: Float = 1.0f,
        steps: Int,
        cfg: Float = 8.0f,
        samplerName: String = "euler",
        scheduler: String = "normal",
        denoise: Float = 1.0f,
        imageFilename: String
    ): String? {
        val workflow = getWorkflowById(workflowId) ?: return null
        DebugLogger.i(TAG, "Preparing ITI workflow: ${workflow.name} (id: $workflowId)")
        DebugLogger.d(TAG, "Prompt: ${Obfuscator.prompt(positivePrompt)}")
        DebugLogger.d(TAG, "Megapixels: $megapixels, Steps: $steps, CFG: $cfg")
        DebugLogger.d(TAG, "Sampler: $samplerName, Scheduler: $scheduler")
        logModelSelection(checkpoint, unet, lora, highnoiseUnet, lownoiseUnet, highnoiseLora, lownoiseLora, vae)
        if (clip.isNotEmpty()) DebugLogger.d(TAG, "CLIP: ${Obfuscator.modelName(clip)}")
        DebugLogger.d(TAG, "Source image: ${Obfuscator.filename(imageFilename)}")

        val randomSeed = (0..999999999999).random()

        var processedJson = WorkflowPlaceholders.replacePromptAndModelPlaceholders(
            json = workflow.jsonContent,
            positivePrompt = positivePrompt,
            negativePrompt = negativePrompt,
            checkpoint = checkpoint,
            unet = unet,
            lora = lora,
            highnoiseUnet = highnoiseUnet,
            lownoiseUnet = lownoiseUnet,
            highnoiseLora = highnoiseLora,
            lownoiseLora = lownoiseLora,
            vae = vae,
            clip = clip,
            clip1 = clip1,
            clip2 = clip2,
            clip3 = clip3,
            clip4 = clip4,
            textEncoder = textEncoder,
            latentUpscaleModel = latentUpscaleModel
        )

        // Type-specific: source image placeholder (both template and literal formats)
        processedJson = WorkflowPlaceholders.replaceSourceImagePlaceholders(processedJson, imageFilename)

        // Common parameter placeholders (unified handling)
        processedJson = WorkflowPlaceholders.replaceCommonPlaceholders(
            json = processedJson,
            seed = randomSeed,
            steps = steps,
            cfg = cfg,
            samplerName = samplerName,
            scheduler = scheduler,
            denoise = denoise,
            megapixels = megapixels
        )

        // Apply node attribute edits from the Workflow Editor
        return applyBypassedNodes(applyNodeAttributeEdits(processedJson, workflow.id))
    }

    /**
     * Prepare Image-to-Image Editing workflow JSON with actual parameter values (by workflow ID).
     * This is for the QwenImage Edit-style workflows that use reference images instead of masks.
     */
    fun prepareImageEditingWorkflowById(
        workflowId: String,
        positivePrompt: String,
        negativePrompt: String = "",
        checkpoint: String = "",
        unet: String,
        lora: String,
        vae: String,
        clip: String,
        clip1: String? = null,
        clip2: String? = null,
        clip3: String? = null,
        clip4: String? = null,
        textEncoder: String? = null,
        latentUpscaleModel: String? = null,
        // Dual-model patterns (for video-style workflows)
        highnoiseUnet: String = "",
        lownoiseUnet: String = "",
        highnoiseLora: String = "",
        lownoiseLora: String = "",
        megapixels: Float = 2.0f,
        steps: Int,
        cfg: Float = 1.0f,
        samplerName: String = "euler",
        scheduler: String = "simple",
        denoise: Float = 1.0f,
        sourceImageFilename: String,
        referenceImage1Filename: String? = null,
        referenceImage2Filename: String? = null
    ): String? {
        val workflow = getWorkflowById(workflowId) ?: return null
        DebugLogger.i(TAG, "Preparing ITE workflow: ${workflow.name} (id: $workflowId)")
        DebugLogger.d(TAG, "Prompt: ${Obfuscator.prompt(positivePrompt)}")
        DebugLogger.d(TAG, "Megapixels: $megapixels, Steps: $steps, CFG: $cfg")
        DebugLogger.d(TAG, "Sampler: $samplerName, Scheduler: $scheduler")
        DebugLogger.d(TAG, "UNET: ${Obfuscator.modelName(unet)}")
        DebugLogger.d(TAG, "LoRA: ${Obfuscator.modelName(lora)}")
        DebugLogger.d(TAG, "VAE: ${Obfuscator.modelName(vae)}")
        DebugLogger.d(TAG, "CLIP: ${Obfuscator.modelName(clip)}")
        DebugLogger.d(TAG, "Source: ${Obfuscator.filename(sourceImageFilename)}")
        referenceImage1Filename?.let { DebugLogger.d(TAG, "Reference1: ${Obfuscator.filename(it)}") }
        referenceImage2Filename?.let { DebugLogger.d(TAG, "Reference2: ${Obfuscator.filename(it)}") }

        val randomSeed = (0..999999999999).random()

        // Type-specific placeholders: prompts and models
        var processedJson = WorkflowPlaceholders.replacePromptPlaceholders(workflow.jsonContent, positivePrompt, negativePrompt)
        // Checkpoint (for checkpoint-based workflows like CheckpointLoaderSimple)
        if (checkpoint.isNotEmpty()) {
            processedJson = processedJson.replace("{{ckpt_name}}", WorkflowPlaceholders.escapeForJson(checkpoint))
        }
        processedJson = processedJson.replace("{{unet_name}}", WorkflowPlaceholders.escapeForJson(unet))
        processedJson = processedJson.replace("{{lora_name}}", WorkflowPlaceholders.escapeForJson(lora))
        processedJson = processedJson.replace("{{vae_name}}", WorkflowPlaceholders.escapeForJson(vae))
        processedJson = processedJson.replace("{{clip_name}}", WorkflowPlaceholders.escapeForJson(clip))
        processedJson = WorkflowPlaceholders.replaceExtraModelPlaceholders(
            processedJson, clip1, clip2, clip3, clip4, textEncoder, latentUpscaleModel
        )
        // Dual-model patterns (for video-style workflows)
        if (highnoiseUnet.isNotEmpty()) {
            processedJson = processedJson.replace("{{highnoise_unet_name}}", WorkflowPlaceholders.escapeForJson(highnoiseUnet))
        }
        if (lownoiseUnet.isNotEmpty()) {
            processedJson = processedJson.replace("{{lownoise_unet_name}}", WorkflowPlaceholders.escapeForJson(lownoiseUnet))
        }
        if (highnoiseLora.isNotEmpty()) {
            processedJson = processedJson.replace("{{highnoise_lora_name}}", WorkflowPlaceholders.escapeForJson(highnoiseLora))
        }
        if (lownoiseLora.isNotEmpty()) {
            processedJson = processedJson.replace("{{lownoise_lora_name}}", WorkflowPlaceholders.escapeForJson(lownoiseLora))
        }

        // Type-specific: source image placeholder (both template and literal formats)
        processedJson = WorkflowPlaceholders.replaceSourceImagePlaceholders(processedJson, sourceImageFilename)

        // Type-specific: reference images (both placeholder and magic filename formats)
        if (referenceImage1Filename != null) {
            val escaped1 = "${WorkflowPlaceholders.escapeForJson(referenceImage1Filename)} [input]"
            processedJson = processedJson.replace("{{reference_image_1}}", escaped1)
            processedJson = processedJson.replace("reference_image_1.png [input]", escaped1)
        }
        if (referenceImage2Filename != null) {
            val escaped2 = "${WorkflowPlaceholders.escapeForJson(referenceImage2Filename)} [input]"
            processedJson = processedJson.replace("{{reference_image_2}}", escaped2)
            processedJson = processedJson.replace("reference_image_2.png [input]", escaped2)
        }

        // Common parameter placeholders (unified handling)
        processedJson = WorkflowPlaceholders.replaceCommonPlaceholders(
            json = processedJson,
            seed = randomSeed,
            steps = steps,
            cfg = cfg,
            samplerName = samplerName,
            scheduler = scheduler,
            denoise = denoise,
            megapixels = megapixels
        )

        // Second pass: remove unused reference image nodes and their connections
        try {
            val json = JSONObject(processedJson)
            val nodes = json.optJSONObject("nodes") ?: return processedJson

            // Remove reference image nodes that weren't provided, and connections to them
            WorkflowPlaceholders.removeUnprovidedReferenceImageNodes(
                nodes,
                hasReference1 = referenceImage1Filename != null,
                hasReference2 = referenceImage2Filename != null
            )

            // Apply node attribute edits from the Workflow Editor, then drop bypassed nodes
            return applyBypassedNodes(applyNodeAttributeEdits(json.toString(), workflow.id))
        } catch (e: Exception) {
            // If JSON parsing fails, return the string-processed version with edits applied
            return applyBypassedNodes(applyNodeAttributeEdits(processedJson, workflow.id))
        }
    }

    /**
     * Prepare video workflow JSON with actual parameter values (by workflow ID)
     */
    fun prepareVideoWorkflowById(
        workflowId: String,
        positivePrompt: String,
        negativePrompt: String = "",
        // Single-model patterns (e.g., LTX 2.0)
        checkpoint: String = "",
        unet: String = "",
        lora: String? = null,
        // Dual-model patterns (e.g., Wan 2.2)
        highnoiseUnet: String = "",
        lownoiseUnet: String = "",
        highnoiseLora: String = "",
        lownoiseLora: String = "",
        // Common models
        vae: String = "",
        clip: String = "",
        clip1: String? = null,
        clip2: String? = null,
        clip3: String? = null,
        clip4: String? = null,
        textEncoder: String? = null,
        latentUpscaleModel: String? = null,
        width: Int,
        height: Int,
        length: Int,
        fps: Int = 16,
        // Generation parameters (optional - workflow may have defaults)
        steps: Int? = null,
        cfg: Float? = null,
        samplerName: String? = null,
        scheduler: String? = null,
        denoise: Float? = null
    ): String? {
        val workflow = getWorkflowById(workflowId) ?: return null
        DebugLogger.i(TAG, "Preparing TTV workflow: ${workflow.name} (id: $workflowId)")
        DebugLogger.d(TAG, "Prompt: ${Obfuscator.prompt(positivePrompt)}")
        DebugLogger.d(TAG, "Dimensions: ${width}x${height}, Length: $length frames, FPS: $fps")
        logModelSelection(checkpoint, unet, lora, highnoiseUnet, lownoiseUnet, highnoiseLora, lownoiseLora, vae)
        if (clip.isNotEmpty()) DebugLogger.d(TAG, "CLIP: ${Obfuscator.modelName(clip)}")

        val randomSeed = (0..999999999999).random()

        var processedJson = WorkflowPlaceholders.replacePromptAndModelPlaceholders(
            json = workflow.jsonContent,
            positivePrompt = positivePrompt,
            negativePrompt = negativePrompt,
            checkpoint = checkpoint,
            unet = unet,
            lora = lora,
            highnoiseUnet = highnoiseUnet,
            lownoiseUnet = lownoiseUnet,
            highnoiseLora = highnoiseLora,
            lownoiseLora = lownoiseLora,
            vae = vae,
            clip = clip,
            clip1 = clip1,
            clip2 = clip2,
            clip3 = clip3,
            clip4 = clip4,
            textEncoder = textEncoder,
            latentUpscaleModel = latentUpscaleModel
        )

        // Common parameter placeholders (unified handling)
        processedJson = WorkflowPlaceholders.replaceCommonPlaceholders(
            json = processedJson,
            seed = randomSeed,
            steps = steps,
            cfg = cfg,
            samplerName = samplerName,
            scheduler = scheduler,
            denoise = denoise,
            width = width,
            height = height,
            length = length,
            frameRate = fps,
            batchSize = 1
        )

        // Apply node attribute edits from the Workflow Editor
        return applyBypassedNodes(applyNodeAttributeEdits(processedJson, workflow.id))
    }

    /**
     * Prepare image-to-video workflow JSON with actual parameter values (by workflow ID)
     */
    fun prepareImageToVideoWorkflowById(
        workflowId: String,
        positivePrompt: String,
        negativePrompt: String = "",
        // Single-model patterns (e.g., LTX 2.0)
        checkpoint: String = "",
        unet: String = "",
        lora: String? = null,
        // Dual-model patterns (e.g., Wan 2.2)
        highnoiseUnet: String = "",
        lownoiseUnet: String = "",
        highnoiseLora: String = "",
        lownoiseLora: String = "",
        // Common models
        vae: String = "",
        clip: String = "",
        clip1: String? = null,
        clip2: String? = null,
        clip3: String? = null,
        clip4: String? = null,
        textEncoder: String? = null,
        latentUpscaleModel: String? = null,
        width: Int,
        height: Int,
        length: Int,
        fps: Int = 16,
        imageFilename: String,
        // Generation parameters (optional - workflow may have defaults)
        steps: Int? = null,
        cfg: Float? = null,
        samplerName: String? = null,
        scheduler: String? = null,
        denoise: Float? = null
    ): String? {
        val workflow = getWorkflowById(workflowId) ?: return null
        DebugLogger.i(TAG, "Preparing ITV workflow: ${workflow.name} (id: $workflowId)")
        DebugLogger.d(TAG, "Prompt: ${Obfuscator.prompt(positivePrompt)}")
        DebugLogger.d(TAG, "Dimensions: ${width}x${height}, Length: $length frames, FPS: $fps")
        logModelSelection(checkpoint, unet, lora, highnoiseUnet, lownoiseUnet, highnoiseLora, lownoiseLora, vae)
        if (clip.isNotEmpty()) DebugLogger.d(TAG, "CLIP: ${Obfuscator.modelName(clip)}")
        DebugLogger.d(TAG, "Source image: ${Obfuscator.filename(imageFilename)}")

        val randomSeed = (0..999999999999).random()

        var processedJson = WorkflowPlaceholders.replacePromptAndModelPlaceholders(
            json = workflow.jsonContent,
            positivePrompt = positivePrompt,
            negativePrompt = negativePrompt,
            checkpoint = checkpoint,
            unet = unet,
            lora = lora,
            highnoiseUnet = highnoiseUnet,
            lownoiseUnet = lownoiseUnet,
            highnoiseLora = highnoiseLora,
            lownoiseLora = lownoiseLora,
            vae = vae,
            clip = clip,
            clip1 = clip1,
            clip2 = clip2,
            clip3 = clip3,
            clip4 = clip4,
            textEncoder = textEncoder,
            latentUpscaleModel = latentUpscaleModel
        )

        // Type-specific: source image placeholder
        processedJson = processedJson.replace("{{image_filename}}", WorkflowPlaceholders.escapeForJson(imageFilename))

        // Common parameter placeholders (unified handling)
        processedJson = WorkflowPlaceholders.replaceCommonPlaceholders(
            json = processedJson,
            seed = randomSeed,
            steps = steps,
            cfg = cfg,
            samplerName = samplerName,
            scheduler = scheduler,
            denoise = denoise,
            width = width,
            height = height,
            length = length,
            frameRate = fps,
            batchSize = 1
        )

        // Apply node attribute edits from the Workflow Editor
        return applyBypassedNodes(applyNodeAttributeEdits(processedJson, workflow.id))
    }

    /**
     * Check if a value is a template placeholder (e.g., "{{sampler_name}}")
     * These should not be extracted as default values.
     */
    private fun isPlaceholder(value: Any?): Boolean {
        return value is String && value.startsWith("{{") && value.endsWith("}}")
    }

}
