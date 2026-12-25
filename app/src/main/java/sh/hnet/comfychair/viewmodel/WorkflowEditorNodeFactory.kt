package sh.hnet.comfychair.viewmodel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import sh.hnet.comfychair.R
import sh.hnet.comfychair.WorkflowManager
import sh.hnet.comfychair.WorkflowType
import sh.hnet.comfychair.connection.ConnectionManager
import sh.hnet.comfychair.model.NodeAttributeEdits
import sh.hnet.comfychair.storage.WorkflowValuesStorage
import sh.hnet.comfychair.util.ConnectionValidator
import sh.hnet.comfychair.util.DebugLogger
import sh.hnet.comfychair.util.FieldMappingAnalyzer
import sh.hnet.comfychair.util.GraphMutationUtils
import sh.hnet.comfychair.util.GraphViewportCalculator
import sh.hnet.comfychair.util.WorkflowJsonAnalyzer
import sh.hnet.comfychair.workflow.ConnectionDirection
import sh.hnet.comfychair.workflow.ConnectionModeState
import sh.hnet.comfychair.workflow.DiscardAction
import sh.hnet.comfychair.workflow.FieldMappingState
import sh.hnet.comfychair.workflow.GraphBounds
import sh.hnet.comfychair.workflow.GroupManager
import sh.hnet.comfychair.workflow.InputDefinition
import sh.hnet.comfychair.workflow.InputValue
import sh.hnet.comfychair.workflow.NoteManager
import sh.hnet.comfychair.workflow.getEffectiveDefault
import sh.hnet.comfychair.workflow.sortInputsForLayout
import sh.hnet.comfychair.workflow.MutableWorkflowGraph
import sh.hnet.comfychair.workflow.NodeCategory
import sh.hnet.comfychair.workflow.NodeTypeDefinition
import sh.hnet.comfychair.workflow.NodeTypeRegistry
import sh.hnet.comfychair.workflow.OutputSlot
import sh.hnet.comfychair.workflow.SlotPosition
import sh.hnet.comfychair.workflow.WorkflowEdge
import sh.hnet.comfychair.workflow.WorkflowEditorUiState
import sh.hnet.comfychair.workflow.WorkflowGraph
import sh.hnet.comfychair.workflow.WorkflowGroup
import sh.hnet.comfychair.workflow.WorkflowLayoutEngine
import sh.hnet.comfychair.workflow.WorkflowMappingState
import sh.hnet.comfychair.workflow.WorkflowNode
import sh.hnet.comfychair.workflow.WorkflowNote
import sh.hnet.comfychair.workflow.WorkflowParser
import sh.hnet.comfychair.workflow.WorkflowSerializer

/**
 * Pure graph-construction helpers used by [WorkflowEditorViewModel] when new nodes are created
 * (node browser, manual placement and long-press connection flows).
 */

/** Input types that are edited as literal values; every other type is a connection slot. */
private val EDITOR_LITERAL_INPUT_TYPES = listOf("INT", "FLOAT", "STRING", "BOOLEAN", "ENUM")

/**
 * Check if an input type is a connection type (not a literal).
 */
internal fun isConnectionInputType(type: String): Boolean {
    return type !in EDITOR_LITERAL_INPUT_TYPES
}

/**
 * Categorize a node by its class type (same logic as WorkflowParser).
 */
internal fun categorizeNodeByClassType(classType: String): NodeCategory {
    return when {
        classType.contains("Loader", ignoreCase = true) -> NodeCategory.LOADER
        classType.contains("CLIPTextEncode", ignoreCase = true) ||
        classType.contains("TextEncode", ignoreCase = true) -> NodeCategory.ENCODER
        classType.contains("Sampler", ignoreCase = true) -> NodeCategory.SAMPLER
        classType.contains("EmptyLatent", ignoreCase = true) ||
        classType.contains("Empty") && classType.contains("Latent", ignoreCase = true) -> NodeCategory.LATENT
        classType.contains("LoadImage", ignoreCase = true) -> NodeCategory.INPUT
        classType.contains("Save", ignoreCase = true) ||
        classType.contains("Preview", ignoreCase = true) -> NodeCategory.OUTPUT
        classType.contains("Decode", ignoreCase = true) ||
        classType.contains("Encode", ignoreCase = true) ||
        classType.contains("Scale", ignoreCase = true) ||
        classType.contains("Create", ignoreCase = true) ||
        classType.contains("Sampling", ignoreCase = true) ||
        classType.contains("ModelMerge", ignoreCase = true) -> NodeCategory.PROCESS
        else -> NodeCategory.OTHER
    }
}

/**
 * Build the inputs map for a new node from its definition.
 * Uses a LinkedHashMap to preserve insertion order: literal (editable) inputs first,
 * initialized with their effective defaults, then all connection-type inputs as unconnected slots.
 */
internal fun buildNewNodeInputs(nodeType: NodeTypeDefinition): LinkedHashMap<String, InputValue> {
    val inputs = linkedMapOf<String, InputValue>()

    // First pass: add all literal (editable) inputs
    nodeType.inputs.forEach { inputDef ->
        if (!isConnectionInputType(inputDef.type) && !inputDef.forceInput) {
            inputs[inputDef.name] = InputValue.Literal(inputDef.getEffectiveDefault())
        }
    }

    // Second pass: add all connection-type inputs (slots)
    nodeType.inputs.forEach { inputDef ->
        if (isConnectionInputType(inputDef.type) || inputDef.forceInput) {
            inputs[inputDef.name] = InputValue.UnconnectedSlot(inputDef.type)
        }
    }

    return inputs
}

/**
 * Calculate the (grid-snapped) height of a new node using the same logic as WorkflowLayoutEngine.
 */
internal fun calculateNewNodeHeight(inputs: Map<String, InputValue>, outputCount: Int): Float {
    val literalInputCount = inputs.count { (_, value) -> value is InputValue.Literal }
    val connectionInputCount = inputs.count { (_, value) ->
        value is InputValue.Connection || value is InputValue.UnconnectedSlot
    }
    val connectionAreaHeight = maxOf(connectionInputCount, outputCount) * WorkflowLayoutEngine.INPUT_ROW_HEIGHT
    val contentHeight = (literalInputCount * WorkflowLayoutEngine.INPUT_ROW_HEIGHT) + connectionAreaHeight
    val rawNodeHeight = maxOf(
        WorkflowLayoutEngine.NODE_MIN_HEIGHT,
        WorkflowLayoutEngine.NODE_HEADER_HEIGHT + contentHeight + 16f
    )
    return WorkflowLayoutEngine.snapHeightToGrid(rawNodeHeight)
}

/**
 * Create a new node from a node type definition.
 * The title starts as the class type; new nodes have no template keys.
 * Position defaults to (0, 0) so the layout engine can place it.
 */
internal fun createNewNode(
    id: String,
    nodeType: NodeTypeDefinition,
    inputs: Map<String, InputValue>,
    height: Float,
    x: Float = 0f,
    y: Float = 0f,
    hasManualPosition: Boolean = false
): WorkflowNode {
    return WorkflowNode(
        id = id,
        classType = nodeType.classType,
        title = nodeType.classType,  // Use classType as initial title
        category = categorizeNodeByClassType(nodeType.classType),
        inputs = sortInputsForLayout(inputs),
        outputs = nodeType.outputs,  // Populate outputs from NodeTypeDefinition
        templateInputKeys = emptySet(),  // New nodes have no template keys
        x = x,
        y = y,
        width = WorkflowLayoutEngine.NODE_WIDTH,
        height = height,
        hasManualPosition = hasManualPosition
    )
}
