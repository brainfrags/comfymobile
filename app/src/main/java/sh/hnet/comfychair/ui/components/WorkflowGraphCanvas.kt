package sh.hnet.comfychair.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import sh.hnet.comfychair.R
import sh.hnet.comfychair.workflow.FieldDisplayRegistry
import sh.hnet.comfychair.workflow.InputValue
import sh.hnet.comfychair.workflow.MarkdownParser
import sh.hnet.comfychair.workflow.NodeCategory
import sh.hnet.comfychair.workflow.NodeTypeDefinition
import sh.hnet.comfychair.workflow.getEffectiveDefault
import sh.hnet.comfychair.workflow.SlotColors
import sh.hnet.comfychair.workflow.ConnectionDirection
import sh.hnet.comfychair.workflow.ConnectionModeState
import sh.hnet.comfychair.workflow.SlotPosition
import sh.hnet.comfychair.workflow.WorkflowEdge
import sh.hnet.comfychair.workflow.WorkflowGraph
import sh.hnet.comfychair.workflow.RenderedGroup
import sh.hnet.comfychair.workflow.WorkflowGroup
import sh.hnet.comfychair.workflow.WorkflowLayoutEngine
import sh.hnet.comfychair.workflow.WorkflowMappingState
import sh.hnet.comfychair.workflow.WorkflowNode
import sh.hnet.comfychair.workflow.WorkflowNote
import sh.hnet.comfychair.workflow.routing.EdgeRouter
import sh.hnet.comfychair.workflow.routing.RouterProvider

/**
 * Highlight state for nodes in mapping mode
 */
enum class NodeHighlightState {
    NONE,
    CANDIDATE,
    SELECTED
}

/**
 * Holds animatable position and alpha for a node.
 * nodeData stores the current node for rendering during fade-out.
 * When a node is removed, nodeData becomes the snapshot used during fade-out animation.
 */
private data class AnimatedNodeState(
    val x: Animatable<Float, AnimationVector1D>,
    val y: Animatable<Float, AnimationVector1D>,
    val alpha: Animatable<Float, AnimationVector1D>,
    val nodeData: WorkflowNode? = null,  // Current node data for rendering
    val isFadingOut: Boolean = false     // True when node is removed and fading out
)

/**
 * Holds animatable position and alpha for a note.
 * noteData stores the current note for rendering during fade-out.
 */
private data class AnimatedNoteState(
    val x: Animatable<Float, AnimationVector1D>,
    val y: Animatable<Float, AnimationVector1D>,
    val alpha: Animatable<Float, AnimationVector1D>,
    val noteData: WorkflowNote? = null,
    val isFadingOut: Boolean = false
)

/**
 * Holds animatable bounds and alpha for a group.
 * groupData stores the current group for rendering during fade-out.
 */
private data class AnimatedGroupState(
    val x: Animatable<Float, AnimationVector1D>,
    val y: Animatable<Float, AnimationVector1D>,
    val width: Animatable<Float, AnimationVector1D>,
    val height: Animatable<Float, AnimationVector1D>,
    val alpha: Animatable<Float, AnimationVector1D>,
    val groupData: RenderedGroup? = null,
    val isFadingOut: Boolean = false
)

/**
 * Unique key for an edge
 */
private data class EdgeKey(
    val sourceNodeId: String,
    val sourceOutputIndex: Int,
    val targetNodeId: String,
    val targetInputName: String
)

/**
 * Holds animatable alpha for an edge.
 * edgeData stores the current edge for rendering during fade-out.
 */
private data class AnimatedEdgeState(
    val alpha: Animatable<Float, AnimationVector1D>,
    val edgeData: WorkflowEdge? = null,
    val isFadingOut: Boolean = false
)

/**
 * Canvas component for rendering workflow graphs
 */
@Composable
fun WorkflowGraphCanvas(
    graph: WorkflowGraph,
    scale: Float,
    offset: Offset,
    onTransform: (scale: Float, offset: Offset) -> Unit,
    modifier: Modifier = Modifier,
    isFieldMappingMode: Boolean = false,
    highlightedNodeIds: Set<String> = emptySet(),
    mappingState: WorkflowMappingState? = null,
    selectedFieldKey: String? = null,
    editingNodeId: String? = null,
    nodeAttributeEdits: Map<String, Map<String, Any>> = emptyMap(),
    editableInputNames: Set<String> = emptySet(),
    enableManualTransform: Boolean = true,
    isEditMode: Boolean = false,
    selectedNodeIds: Set<String> = emptySet(),
    connectionModeState: ConnectionModeState? = null,
    renderedGroups: List<RenderedGroup> = emptyList(),
    notes: List<WorkflowNote> = emptyList(),
    selectedNoteIds: Set<Int> = emptySet(),
    nodeDefinitions: Map<String, NodeTypeDefinition> = emptyMap(),
    onNodeTapped: ((String) -> Unit)? = null,
    onTapOutsideNodes: (() -> Unit)? = null,
    onOutputSlotTapped: ((SlotPosition) -> Unit)? = null,
    onInputSlotTapped: ((SlotPosition) -> Unit)? = null,
    onRenameNodeTapped: ((String) -> Unit)? = null,
    onRenameGroupTapped: ((Int) -> Unit)? = null,
    onNoteTapped: ((Int) -> Unit)? = null,
    onRenameNoteTapped: ((Int) -> Unit)? = null,
    onNoteHeightsChanged: (() -> Unit)? = null,
    longPressSourceSlot: SlotPosition? = null,
    onOutputSlotLongPressed: ((SlotPosition) -> Unit)? = null,
    onInputSlotLongPressed: ((SlotPosition) -> Unit)? = null,
    // Manual node placement
    showGrid: Boolean = false,
    isManualPlacementEnabled: Boolean = false,
    draggingNodeId: String? = null,
    dragOffset: Offset = Offset.Zero,
    onNodeDragStart: ((String) -> Unit)? = null,
    onNodeDrag: ((Offset) -> Unit)? = null,
    onNodeDragEnd: (() -> Unit)? = null,
    onNodeDragCancel: (() -> Unit)? = null,
    justDroppedNodeId: String? = null,
    onJustDroppedNodeRendered: (() -> Unit)? = null,
    // Manual note placement
    draggingNoteId: Int? = null,
    onNoteDragStart: ((Int) -> Unit)? = null,
    onNoteDragEnd: (() -> Unit)? = null,
    justDroppedNoteId: Int? = null,
    onJustDroppedNoteRendered: (() -> Unit)? = null
) {
    // Use rememberUpdatedState to always have access to current values in the gesture handler
    val currentScaleState = rememberUpdatedState(scale)
    val currentOffsetState = rememberUpdatedState(offset)
    val currentGraphState = rememberUpdatedState(graph)
    val currentConnectionModeState = rememberUpdatedState(connectionModeState)
    val currentIsEditMode = rememberUpdatedState(isEditMode)
    val currentRenderedGroups = rememberUpdatedState(renderedGroups)
    val currentNotes = rememberUpdatedState(notes)
    val currentNodeDefinitions = rememberUpdatedState(nodeDefinitions)
    val currentOnNodeDragStart = rememberUpdatedState(onNodeDragStart)
    val currentOnNodeDrag = rememberUpdatedState(onNodeDrag)
    val currentOnNodeDragEnd = rememberUpdatedState(onNodeDragEnd)
    val currentOnNodeDragCancel = rememberUpdatedState(onNodeDragCancel)
    val currentIsManualPlacementEnabled = rememberUpdatedState(isManualPlacementEnabled)
    val currentDraggingNodeId = rememberUpdatedState(draggingNodeId)
    val currentOnNoteDragStart = rememberUpdatedState(onNoteDragStart)
    val currentOnNoteDragEnd = rememberUpdatedState(onNoteDragEnd)
    val currentDraggingNoteId = rememberUpdatedState(draggingNoteId)

    // Calculate selected node IDs from mapping state - only for the currently selected field
    val mappingSelectedNodeIds = remember(mappingState, selectedFieldKey) {
        if (selectedFieldKey == null) {
            // No field selected: show no SELECTED states, only CANDIDATE
            emptySet()
        } else {
            // Only the node mapped to the selected field gets SELECTED state
            mappingState?.fieldMappings
                ?.find { it.field.fieldKey == selectedFieldKey }
                ?.selectedCandidate
                ?.nodeId
                ?.let { setOf(it) }
                ?: emptySet()
        }
    }

    // Get UI field prefix for template display names
    val uiFieldPrefix = stringResource(R.string.node_editor_ui_field_prefix)

    // Create display name resolver using Context for localized field names
    val context = LocalContext.current
    val displayNameResolver: (String) -> String = remember(context) {
        { fieldKey -> FieldDisplayRegistry.getDisplayName(context, fieldKey) }
    }

    // Get the edge router from settings
    val edgeRouter = remember { RouterProvider.getActiveRouter(context) }

    // Load edit icon drawable
    val editIconDrawable = remember(context) {
        ContextCompat.getDrawable(context, R.drawable.edit_24px)
    }

    // TextMeasurer for markdown rendering in notes
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current

    // Track if note heights changed during drawing (triggers relayout)
    var noteHeightsChanged by remember { mutableStateOf(false) }

    // Trigger relayout callback when note heights change
    LaunchedEffect(noteHeightsChanged) {
        if (noteHeightsChanged) {
            onNoteHeightsChanged?.invoke()
            noteHeightsChanged = false
        }
    }

    // Extract theme colors
    val isDarkTheme = isSystemInDarkTheme()
    val colors = CanvasColors(
        nodeBackground = MaterialTheme.colorScheme.surfaceContainer,
        nodeHeaderBackground = MaterialTheme.colorScheme.surfaceContainerHigh,
        nodeBorder = MaterialTheme.colorScheme.outline,
        templateTextHighlight = MaterialTheme.colorScheme.secondary,
        candidateBorder = MaterialTheme.colorScheme.secondary,
        selectedBorder = MaterialTheme.colorScheme.primary,
        textPrimary = MaterialTheme.colorScheme.onSurface,
        textSecondary = MaterialTheme.colorScheme.onSurfaceVariant,
        edgeColor = MaterialTheme.colorScheme.outlineVariant,
        slotColors = SlotColors.getSlotColorMap(isDarkTheme),
        categoryColors = SlotColors.getCategoryColorMap(isDarkTheme),
        positivePromptColors = SlotColors.getPositivePromptColors(isDarkTheme),
        negativePromptColors = SlotColors.getNegativePromptColors(isDarkTheme),
        isDarkTheme = isDarkTheme
    )

    // Constants for slot detection
    val slotHitRadius = 30f  // Larger hit area for easier tapping

    // Animation state for nodes (position + alpha)
    val animatedNodeStates = remember { mutableStateMapOf<String, AnimatedNodeState>() }

    // Animation state for notes (position + alpha)
    val animatedNoteStates = remember { mutableStateMapOf<Int, AnimatedNoteState>() }

    // Animation state for groups (bounds + alpha)
    val animatedGroupStates = remember { mutableStateMapOf<Int, AnimatedGroupState>() }

    // Animation state for edges (alpha only)
    val animatedEdgeStates = remember { mutableStateMapOf<EdgeKey, AnimatedEdgeState>() }

    // Animation spec for smooth transitions
    val animationSpec = tween<Float>(
        durationMillis = 350,
        easing = FastOutSlowInEasing
    )

    // Pulsing glow animation for valid input sockets - only runs when in connection mode
    val glowPulse = remember { Animatable(0f) }
    val inConnectionMode = connectionModeState != null

    LaunchedEffect(inConnectionMode) {
        if (inConnectionMode) {
            // Run pulsing animation while in connection mode
            while (true) {
                glowPulse.animateTo(1f, tween(800, easing = FastOutSlowInEasing))
                glowPulse.animateTo(0f, tween(800, easing = FastOutSlowInEasing))
            }
        } else {
            // Reset when exiting connection mode
            glowPulse.snapTo(0f)
        }
    }

    // Segment animation for highlighted wires - only runs when nodes are selected
    val segmentTime = remember { Animatable(0f) }
    val hasSelectedNodes = selectedNodeIds.isNotEmpty()

    LaunchedEffect(hasSelectedNodes) {
        if (hasSelectedNodes) {
            // Run segment animation while nodes are selected
            while (true) {
                segmentTime.animateTo(1f, tween(1500, easing = LinearEasing))
                segmentTime.snapTo(0f)
            }
        } else {
            // Reset when no nodes selected
            segmentTime.snapTo(0f)
        }
    }

    // Long-press glow animation state
    var longPressSlot by remember { mutableStateOf<SlotPosition?>(null) }
    val longPressProgress = remember { Animatable(0f) }

    LaunchedEffect(longPressSlot) {
        if (longPressSlot != null) {
            // Animate glow expansion during long-press (matches 500ms threshold)
            longPressProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(500, easing = FastOutSlowInEasing)
            )
        } else {
            // Snap back animation when cancelled
            longPressProgress.animateTo(
                targetValue = 0f,
                animationSpec = tween(150, easing = FastOutSlowInEasing)
            )
        }
    }

    // Node/Note drag scale animation (lift/drop effect)
    val dragScale = remember { Animatable(1f) }
    LaunchedEffect(draggingNodeId, draggingNoteId) {
        if (draggingNodeId != null || draggingNoteId != null) {
            // Lift animation - scale up
            dragScale.animateTo(
                targetValue = 1.08f,
                animationSpec = tween(150, easing = FastOutSlowInEasing)
            )
        } else {
            // Drop animation - scale back to normal
            dragScale.animateTo(
                targetValue = 1f,
                animationSpec = tween(100, easing = FastOutSlowInEasing)
            )
        }
    }

    // Animate nodes when graph changes (position + fade in/out)
    LaunchedEffect(graph.nodes, justDroppedNodeId) {
        val currentNodeIds = graph.nodes.map { it.id }.toSet()

        // Handle removed nodes - fade out then remove
        animatedNodeStates.keys.toList().forEach { nodeId ->
            if (nodeId !in currentNodeIds) {
                val state = animatedNodeStates[nodeId] ?: return@forEach
                if (!state.isFadingOut && state.nodeData != null) {
                    // Start fade-out: mark as fading out and animate alpha to 0
                    animatedNodeStates[nodeId] = state.copy(isFadingOut = true)
                    launch {
                        state.alpha.animateTo(0f, animationSpec)
                        animatedNodeStates.remove(nodeId)
                    }
                }
            }
        }

        // Update or create animated state for current nodes
        graph.nodes.forEach { node ->
            val existing = animatedNodeStates[node.id]
            if (existing != null && !existing.isFadingOut) {
                // Existing node - check if just dropped (skip animation) or animate position
                if (existing.x.value != node.x || existing.y.value != node.y) {
                    if (node.id == justDroppedNodeId) {
                        // Just dropped - snap immediately without animation
                        existing.x.snapTo(node.x)
                        existing.y.snapTo(node.y)
                        onJustDroppedNodeRendered?.invoke()
                    } else {
                        // Normal animation
                        launch { existing.x.animateTo(node.x, animationSpec) }
                        launch { existing.y.animateTo(node.y, animationSpec) }
                    }
                }
                // Update node data for rendering
                animatedNodeStates[node.id] = existing.copy(nodeData = node)
                if (existing.alpha.value != 1f) {
                    launch { existing.alpha.animateTo(1f, animationSpec) }
                }
            } else {
                // New node - start at origin with alpha 0, fade in
                val newState = AnimatedNodeState(
                    x = Animatable(0f),
                    y = Animatable(0f),
                    alpha = Animatable(0f),
                    nodeData = node
                )
                animatedNodeStates[node.id] = newState
                launch { newState.x.animateTo(node.x, animationSpec) }
                launch { newState.y.animateTo(node.y, animationSpec) }
                launch { newState.alpha.animateTo(1f, animationSpec) }
            }
        }
    }

    // Animate notes when notes change (position + fade in/out)
    LaunchedEffect(notes, justDroppedNoteId) {
        val currentNoteIds = notes.map { it.id }.toSet()

        // Handle removed notes - fade out then remove
        animatedNoteStates.keys.toList().forEach { noteId ->
            if (noteId !in currentNoteIds) {
                val state = animatedNoteStates[noteId] ?: return@forEach
                if (!state.isFadingOut && state.noteData != null) {
                    animatedNoteStates[noteId] = state.copy(isFadingOut = true)
                    launch {
                        state.alpha.animateTo(0f, animationSpec)
                        animatedNoteStates.remove(noteId)
                    }
                }
            }
        }

        // Update or create animated state for current notes
        notes.forEach { note ->
            val existing = animatedNoteStates[note.id]
            if (existing != null && !existing.isFadingOut) {
                // Existing note - check if just dropped (skip animation) or animate position
                if (existing.x.value != note.x || existing.y.value != note.y) {
                    if (note.id == justDroppedNoteId) {
                        // Just dropped - snap immediately without animation
                        existing.x.snapTo(note.x)
                        existing.y.snapTo(note.y)
                        onJustDroppedNoteRendered?.invoke()
                    } else {
                        // Normal animation
                        launch { existing.x.animateTo(note.x, animationSpec) }
                        launch { existing.y.animateTo(note.y, animationSpec) }
                    }
                }
                animatedNoteStates[note.id] = existing.copy(noteData = note)
                if (existing.alpha.value != 1f) {
                    launch { existing.alpha.animateTo(1f, animationSpec) }
                }
            } else {
                val newState = AnimatedNoteState(
                    x = Animatable(0f),
                    y = Animatable(0f),
                    alpha = Animatable(0f),
                    noteData = note
                )
                animatedNoteStates[note.id] = newState
                launch { newState.x.animateTo(note.x, animationSpec) }
                launch { newState.y.animateTo(note.y, animationSpec) }
                launch { newState.alpha.animateTo(1f, animationSpec) }
            }
        }
    }

    // Animate groups when groups change (bounds + fade in/out)
    LaunchedEffect(renderedGroups) {
        val currentGroupIds = renderedGroups.map { it.id }.toSet()

        // Handle removed groups - fade out then remove
        animatedGroupStates.keys.toList().forEach { groupId ->
            if (groupId !in currentGroupIds) {
                val state = animatedGroupStates[groupId] ?: return@forEach
                if (!state.isFadingOut && state.groupData != null) {
                    animatedGroupStates[groupId] = state.copy(isFadingOut = true)
                    launch {
                        state.alpha.animateTo(0f, animationSpec)
                        animatedGroupStates.remove(groupId)
                    }
                }
            }
        }

        // Update or create animated state for current groups
        renderedGroups.forEach { group ->
            val existing = animatedGroupStates[group.id]
            if (existing != null && !existing.isFadingOut) {
                if (existing.x.value != group.x || existing.y.value != group.y ||
                    existing.width.value != group.width || existing.height.value != group.height) {
                    launch { existing.x.animateTo(group.x, animationSpec) }
                    launch { existing.y.animateTo(group.y, animationSpec) }
                    launch { existing.width.animateTo(group.width, animationSpec) }
                    launch { existing.height.animateTo(group.height, animationSpec) }
                }
                animatedGroupStates[group.id] = existing.copy(groupData = group)
                if (existing.alpha.value != 1f) {
                    launch { existing.alpha.animateTo(1f, animationSpec) }
                }
            } else {
                // New group - start at origin with actual size and alpha 0
                val newState = AnimatedGroupState(
                    x = Animatable(0f),
                    y = Animatable(0f),
                    width = Animatable(group.width),
                    height = Animatable(group.height),
                    alpha = Animatable(0f),
                    groupData = group
                )
                animatedGroupStates[group.id] = newState
                launch { newState.x.animateTo(group.x, animationSpec) }
                launch { newState.y.animateTo(group.y, animationSpec) }
                launch { newState.alpha.animateTo(1f, animationSpec) }
            }
        }
    }

    // Animate edges when edges change (fade in/out only)
    LaunchedEffect(graph.edges) {
        val currentEdgeKeys = graph.edges.map { edge ->
            EdgeKey(edge.sourceNodeId, edge.sourceOutputIndex, edge.targetNodeId, edge.targetInputName)
        }.toSet()

        // Handle removed edges - fade out then remove
        animatedEdgeStates.keys.toList().forEach { edgeKey ->
            if (edgeKey !in currentEdgeKeys) {
                val state = animatedEdgeStates[edgeKey] ?: return@forEach
                if (!state.isFadingOut && state.edgeData != null) {
                    animatedEdgeStates[edgeKey] = state.copy(isFadingOut = true)
                    launch {
                        state.alpha.animateTo(0f, animationSpec)
                        animatedEdgeStates.remove(edgeKey)
                    }
                }
            }
        }

        // Update or create animated state for current edges
        graph.edges.forEach { edge ->
            val key = EdgeKey(edge.sourceNodeId, edge.sourceOutputIndex, edge.targetNodeId, edge.targetInputName)
            val existing = animatedEdgeStates[key]
            if (existing != null && !existing.isFadingOut) {
                animatedEdgeStates[key] = existing.copy(edgeData = edge)
                if (existing.alpha.value != 1f) {
                    launch { existing.alpha.animateTo(1f, animationSpec) }
                }
            } else {
                val newState = AnimatedEdgeState(alpha = Animatable(0f), edgeData = edge)
                animatedEdgeStates[key] = newState
                launch { newState.alpha.animateTo(1f, animationSpec) }
            }
        }
    }

    // Build animated nodes for drawing (includes fading-out nodes)
    // Note: Elements without animation state are skipped - they'll appear next frame after LaunchedEffect initializes
    data class NodeWithAlpha(val node: WorkflowNode, val alpha: Float)
    val currentNodeIds = graph.nodes.map { it.id }.toSet()
    val animatedNodes: List<NodeWithAlpha> = buildList {
        // Current nodes (not fading out) - only render if animation state exists
        graph.nodes.forEach { node ->
            val state = animatedNodeStates[node.id]
            if (state != null && !state.isFadingOut) {
                val nodeData = state.nodeData ?: node
                // For just-dropped nodes, use actual position to avoid flicker before LaunchedEffect snaps
                // For dragging nodes, include dragOffset so edges follow the node in real-time
                val (renderX, renderY) = when {
                    node.id == justDroppedNodeId -> Pair(node.x, node.y)
                    node.id == draggingNodeId -> Pair(state.x.value + dragOffset.x, state.y.value + dragOffset.y)
                    else -> Pair(state.x.value, state.y.value)
                }
                add(NodeWithAlpha(nodeData.copy(x = renderX, y = renderY), state.alpha.value))
            }
            // Skip nodes without animation state - wait for LaunchedEffect to initialize
        }
        // Removed nodes (fading out or about to fade out) - render any node not in current graph
        animatedNodeStates.forEach { (nodeId, state) ->
            if (nodeId !in currentNodeIds && state.nodeData != null) {
                add(NodeWithAlpha(state.nodeData.copy(x = state.x.value, y = state.y.value), state.alpha.value))
            }
        }
    }

    // Build animated notes for drawing (includes fading-out notes)
    data class NoteWithAlpha(val note: WorkflowNote, val alpha: Float)
    val currentNoteIds = notes.map { it.id }.toSet()
    val animatedNotes: List<NoteWithAlpha> = buildList {
        notes.forEach { note ->
            val state = animatedNoteStates[note.id]
            if (state != null && !state.isFadingOut) {
                val noteData = state.noteData ?: note
                // For just-dropped notes, use actual position to avoid flicker before LaunchedEffect snaps
                // For dragging notes, include dragOffset so the note follows the finger in real-time
                val (renderX, renderY) = when {
                    note.id == justDroppedNoteId -> Pair(note.x, note.y)
                    note.id == draggingNoteId -> Pair(state.x.value + dragOffset.x, state.y.value + dragOffset.y)
                    else -> Pair(state.x.value, state.y.value)
                }
                add(NoteWithAlpha(noteData.copy(x = renderX, y = renderY), state.alpha.value))
            }
            // Skip notes without animation state
        }
        // Removed notes - render any note not in current list
        animatedNoteStates.forEach { (noteId, state) ->
            if (noteId !in currentNoteIds && state.noteData != null) {
                add(NoteWithAlpha(state.noteData.copy(x = state.x.value, y = state.y.value), state.alpha.value))
            }
        }
    }

    // Build animated groups for drawing (includes fading-out groups)
    data class GroupWithAlpha(val group: RenderedGroup, val alpha: Float)
    val currentGroupIds = renderedGroups.map { it.id }.toSet()
    val animatedGroups: List<GroupWithAlpha> = buildList {
        renderedGroups.forEach { group ->
            val state = animatedGroupStates[group.id]
            if (state != null && !state.isFadingOut) {
                add(GroupWithAlpha(
                    RenderedGroup(group.group, state.x.value, state.y.value, state.width.value, state.height.value),
                    state.alpha.value
                ))
            }
            // Skip groups without animation state
        }
        // Removed groups - render any group not in current list
        animatedGroupStates.forEach { (groupId, state) ->
            if (groupId !in currentGroupIds && state.groupData != null) {
                add(GroupWithAlpha(
                    state.groupData.copy(x = state.x.value, y = state.y.value, width = state.width.value, height = state.height.value),
                    state.alpha.value
                ))
            }
        }
    }

    // Build animated edges for drawing (includes fading-out edges)
    data class EdgeWithAlpha(val edge: WorkflowEdge, val alpha: Float)
    val currentEdgeKeys = graph.edges.map { edge ->
        EdgeKey(edge.sourceNodeId, edge.sourceOutputIndex, edge.targetNodeId, edge.targetInputName)
    }.toSet()
    val animatedEdges: List<EdgeWithAlpha> = buildList {
        graph.edges.forEach { edge ->
            val key = EdgeKey(edge.sourceNodeId, edge.sourceOutputIndex, edge.targetNodeId, edge.targetInputName)
            val state = animatedEdgeStates[key]
            if (state != null && !state.isFadingOut) {
                val edgeData = state.edgeData ?: edge
                add(EdgeWithAlpha(edgeData, state.alpha.value))
            }
            // Skip edges without animation state
        }
        // Removed edges - render any edge not in current graph
        animatedEdgeStates.forEach { (edgeKey, state) ->
            if (edgeKey !in currentEdgeKeys && state.edgeData != null) {
                add(EdgeWithAlpha(state.edgeData, state.alpha.value))
            }
        }
    }

    // Edit icon hit area constants
    val editIconSize = 32f
    val editIconPadding = 12f

    Canvas(
        modifier = modifier
            // Node/Note drag gesture handler for manual placement (custom implementation that consumes events)
            .pointerInput(isEditMode, isManualPlacementEnabled) {
                if (!isEditMode || !currentIsManualPlacementEnabled.value) {
                    return@pointerInput
                }

                val longPressTimeout = 500L
                val movementTolerance = 20f  // Screen pixels

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downTime = System.currentTimeMillis()

                    // Transform to graph coordinates
                    val graphX = (down.position.x - currentOffsetState.value.x) / currentScaleState.value
                    val graphY = (down.position.y - currentOffsetState.value.y) / currentScaleState.value

                    // Check if touch is on a node (use findLast for z-order - higher IDs on top)
                    // Nodes have priority over notes since they render on top
                    val hitNode = currentGraphState.value.nodes.findLast { node ->
                        graphX >= node.x && graphX <= node.x + node.width &&
                        graphY >= node.y && graphY <= node.y + node.height
                    }

                    // If not on a node, check if touch is on a note
                    val hitNote = if (hitNode == null) {
                        currentNotes.value.findLast { note ->
                            graphX >= note.x && graphX <= note.x + note.width &&
                            graphY >= note.y && graphY <= note.y + note.height
                        }
                    } else null

                    if (hitNode == null && hitNote == null) {
                        // Not on a node or note, let other gestures handle it
                        return@awaitEachGesture
                    }

                    // On a node or note - consume events to prevent pan/zoom interference
                    down.consume()

                    var currentPointer = down
                    var longPressTriggered = false
                    var isDragging = false
                    var localDraggingNodeId: String? = null
                    var localDraggingNoteId: Int? = null

                    // Wait for long press or cancel
                    while (!longPressTriggered) {
                        val event = withTimeoutOrNull(50L) {
                            awaitPointerEvent(PointerEventPass.Main)
                        }

                        // Check if long press timeout reached
                        if (System.currentTimeMillis() - downTime >= longPressTimeout) {
                            val currentEvent = currentEvent
                            val stillPressed = currentEvent.changes.any { it.id == currentPointer.id && it.pressed }
                            if (stillPressed) {
                                // Long press succeeded - start drag
                                longPressTriggered = true
                                isDragging = true
                                if (hitNode != null) {
                                    localDraggingNodeId = hitNode.id
                                    sh.hnet.comfychair.util.DebugLogger.d("NodeDrag", "Long press succeeded, starting drag for node ${hitNode.id}")
                                    currentOnNodeDragStart.value?.invoke(hitNode.id)
                                } else if (hitNote != null) {
                                    localDraggingNoteId = hitNote.id
                                    sh.hnet.comfychair.util.DebugLogger.d("NoteDrag", "Long press succeeded, starting drag for note ${hitNote.id}")
                                    currentOnNoteDragStart.value?.invoke(hitNote.id)
                                }
                            }
                            break
                        }

                        if (event != null) {
                            val change = event.changes.firstOrNull { it.id == currentPointer.id }
                            if (change == null || !change.pressed) {
                                // Released before long press - cancel
                                sh.hnet.comfychair.util.DebugLogger.d("NodeDrag", "Released before long press")
                                break
                            }

                            // Check movement tolerance
                            val moved = (change.position - down.position).getDistance() > movementTolerance
                            if (moved) {
                                // Moved too much - cancel
                                sh.hnet.comfychair.util.DebugLogger.d("NodeDrag", "Moved too much before long press")
                                break
                            }

                            // Consume to prevent pan/zoom
                            change.consume()
                            currentPointer = change
                        }
                    }

                    // Handle drag if long press was triggered
                    if (isDragging && (localDraggingNodeId != null || localDraggingNoteId != null)) {
                        var previousPosition = currentPointer.position

                        // Enter drag loop
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == currentPointer.id }

                            if (change == null || !change.pressed) {
                                // Released - end drag
                                if (localDraggingNodeId != null) {
                                    sh.hnet.comfychair.util.DebugLogger.d("NodeDrag", "Drag ended for node $localDraggingNodeId")
                                    currentOnNodeDragEnd.value?.invoke()
                                } else if (localDraggingNoteId != null) {
                                    sh.hnet.comfychair.util.DebugLogger.d("NoteDrag", "Drag ended for note $localDraggingNoteId")
                                    currentOnNoteDragEnd.value?.invoke()
                                }
                                break
                            }

                            // Calculate drag delta in screen space, then convert to graph space
                            val dragAmount = change.position - previousPosition
                            if (dragAmount != Offset.Zero) {
                                val deltaGraph = Offset(
                                    dragAmount.x / currentScaleState.value,
                                    dragAmount.y / currentScaleState.value
                                )
                                // Both node and note drag use the same onNodeDrag callback
                                // (they share the same dragOffset in the UI state)
                                currentOnNodeDrag.value?.invoke(deltaGraph)
                            }

                            previousPosition = change.position
                            change.consume()
                        }
                    }
                }
            }
            // Long-press gesture handler for output slots
            .pointerInput(isEditMode, onOutputSlotLongPressed) {
                if (!isEditMode || onOutputSlotLongPressed == null) return@pointerInput

                detectSlotLongPress(
                    currentOffset = { currentOffsetState.value },
                    currentScale = { currentScaleState.value },
                    findSlotAt = { graphX, graphY ->
                        findOutputSlotAt(
                            graphX = graphX,
                            graphY = graphY,
                            nodes = currentGraphState.value.nodes,
                            slotHitRadius = slotHitRadius
                        )
                    },
                    onPressSlotChanged = { longPressSlot = it },
                    onLongPress = onOutputSlotLongPressed
                )
            }
            // Long-press gesture handler for input slots (reverse connection)
            .pointerInput(isEditMode, onInputSlotLongPressed) {
                if (!isEditMode || onInputSlotLongPressed == null) return@pointerInput

                detectSlotLongPress(
                    currentOffset = { currentOffsetState.value },
                    currentScale = { currentScaleState.value },
                    findSlotAt = { graphX, graphY ->
                        findInputSlotAt(
                            graphX = graphX,
                            graphY = graphY,
                            nodes = currentGraphState.value.nodes,
                            slotHitRadius = slotHitRadius,
                            nodeDefinitions = currentNodeDefinitions.value
                        )
                    },
                    onPressSlotChanged = { longPressSlot = it },
                    onLongPress = onInputSlotLongPressed
                )
            }
            .pointerInput(onNodeTapped, onTapOutsideNodes, onOutputSlotTapped, onInputSlotTapped, onRenameNodeTapped, onRenameGroupTapped, onNoteTapped, onRenameNoteTapped) {
                if (onNodeTapped != null || onTapOutsideNodes != null || onOutputSlotTapped != null || onInputSlotTapped != null || onRenameNodeTapped != null || onRenameGroupTapped != null || onNoteTapped != null || onRenameNoteTapped != null) {
                    detectTapGestures { tapOffset ->
                        // Transform tap position to graph coordinates
                        val graphX = (tapOffset.x - currentOffsetState.value.x) / currentScaleState.value
                        val graphY = (tapOffset.y - currentOffsetState.value.y) / currentScaleState.value
                        val graph = currentGraphState.value
                        val connectionState = currentConnectionModeState.value
                        val inConnectionMode = connectionState != null
                        val inEditMode = currentIsEditMode.value

                        // In connection mode, check for taps on valid target slots
                        if (connectionState != null) {
                            val tappedTargetSlot = connectionState.validTargetSlots.find { slot ->
                                val dx = graphX - slot.center.x
                                val dy = graphY - slot.center.y
                                (dx * dx + dy * dy) <= slotHitRadius * slotHitRadius
                            }
                            if (tappedTargetSlot != null) {
                                // Call appropriate callback based on direction
                                when (connectionState.direction) {
                                    ConnectionDirection.OUTPUT_TO_INPUT -> onInputSlotTapped?.invoke(tappedTargetSlot)
                                    ConnectionDirection.INPUT_TO_OUTPUT -> onOutputSlotTapped?.invoke(tappedTargetSlot)
                                }
                                return@detectTapGestures
                            }
                        }

                        // In edit mode (not connection mode), check for taps on output slots to start connection
                        if (inEditMode && !inConnectionMode && onOutputSlotTapped != null) {
                            val tappedOutputSlot = findOutputSlotAt(
                                graphX = graphX,
                                graphY = graphY,
                                nodes = graph.nodes,
                                slotHitRadius = slotHitRadius
                            )
                            if (tappedOutputSlot != null) {
                                onOutputSlotTapped(tappedOutputSlot)
                                return@detectTapGestures
                            }
                        }

                        // In edit mode (not connection mode), check for taps on input slots to start reverse connection
                        if (inEditMode && !inConnectionMode && onInputSlotTapped != null) {
                            val tappedInputSlot = findInputSlotAt(
                                graphX = graphX,
                                graphY = graphY,
                                nodes = graph.nodes,
                                slotHitRadius = slotHitRadius,
                                nodeDefinitions = currentNodeDefinitions.value
                            )
                            if (tappedInputSlot != null) {
                                onInputSlotTapped(tappedInputSlot)
                                return@detectTapGestures
                            }
                        }

                        // In edit mode, check for taps on header icons
                        if (inEditMode) {
                            val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
                            for (node in graph.nodes) {
                                val iconTop = node.y + 8f
                                val iconBottom = node.y + headerHeight - 8f

                                // Edit icon is in the top-right corner of the header
                                val editIconRight = node.x + node.width - 8f
                                val editIconLeft = editIconRight - 32f

                                if (graphX >= editIconLeft && graphX <= editIconRight &&
                                    graphY >= iconTop && graphY <= iconBottom
                                ) {
                                    if (onRenameNodeTapped != null) {
                                        onRenameNodeTapped(node.id)
                                        return@detectTapGestures
                                    }
                                }
                            }

                            // Check for taps on group edit icon (top-right corner, same as nodes)
                            for (group in currentRenderedGroups.value) {
                                // Edit icon is in the top-right corner (same positioning as nodes)
                                val editIconRight = group.x + group.width - 8f
                                val editIconLeft = editIconRight - 32f
                                val iconTop = group.y + 8f
                                val iconBottom = group.y + WorkflowLayoutEngine.GROUP_HEADER_HEIGHT + 12f

                                if (graphX >= editIconLeft && graphX <= editIconRight &&
                                    graphY >= iconTop && graphY <= iconBottom
                                ) {
                                    if (onRenameGroupTapped != null) {
                                        onRenameGroupTapped(group.id)
                                        return@detectTapGestures
                                    }
                                }
                            }

                            // Check for taps on note edit icon (header)
                            for (note in currentNotes.value) {
                                val noteHeaderHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
                                val editIconRight = note.x + note.width - 8f
                                val editIconLeft = editIconRight - 32f
                                val noteIconTop = note.y + 8f
                                val noteIconBottom = note.y + noteHeaderHeight - 8f

                                if (graphX >= editIconLeft && graphX <= editIconRight &&
                                    graphY >= noteIconTop && graphY <= noteIconBottom
                                ) {
                                    if (onRenameNoteTapped != null) {
                                        onRenameNoteTapped(note.id)
                                        return@detectTapGestures
                                    }
                                }
                            }
                        }

                        // Check for taps on notes (select/deselect, same as nodes)
                        for (note in currentNotes.value) {
                            if (graphX >= note.x && graphX <= note.x + note.width &&
                                graphY >= note.y && graphY <= note.y + note.height
                            ) {
                                // Tap anywhere on note (except edit icon) -> select/deselect
                                onNoteTapped?.invoke(note.id)
                                return@detectTapGestures
                            }
                        }

                        // Find tapped node
                        val tappedNode = graph.nodes.find { node ->
                            graphX >= node.x && graphX <= node.x + node.width &&
                                    graphY >= node.y && graphY <= node.y + node.height
                        }

                        if (tappedNode != null) {
                            onNodeTapped?.invoke(tappedNode.id)
                        } else {
                            onTapOutsideNodes?.invoke()
                        }
                    }
                }
            }
            .pointerInput(enableManualTransform) {
                if (enableManualTransform) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()

                            // Skip pan/zoom processing if a node drag is in progress
                            if (currentDraggingNodeId.value != null) {
                                // Just consume and wait for release
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid()

                            if (zoom != 1f || pan != Offset.Zero) {
                                val oldScale = currentScaleState.value
                                val newScale = (oldScale * zoom).coerceIn(0.2f, 3f)
                                val oldOffset = currentOffsetState.value

                                // When zooming, adjust offset to keep the pinch centroid stationary
                                // The point under the centroid in graph coords should stay under the centroid
                                val zoomChange = newScale / oldScale
                                val newOffset = Offset(
                                    x = centroid.x - (centroid.x - oldOffset.x) * zoomChange + pan.x,
                                    y = centroid.y - (centroid.y - oldOffset.y) * zoomChange + pan.y
                                )
                                onTransform(newScale, newOffset)
                            }

                            // Consume changes to prevent scrolling
                            event.changes.forEach { change ->
                                if (change.positionChanged()) {
                                    change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
            }
    ) {
        // Compute node IDs that are valid connection targets in connection mode
        val connectionCandidateNodeIds = connectionModeState?.validTargetSlots?.map { it.nodeId }?.toSet() ?: emptySet()

        // Apply transformation
        withTransform({
            translate(offset.x, offset.y)
            scale(scale, scale, Offset.Zero)
        }) {
            // Draw grid for manual node placement (behind everything)
            if (showGrid) {
                val gridColor = colors.nodeBorder.copy(alpha = 0.12f)
                val gridSize = WorkflowLayoutEngine.GRID_CELL_SIZE

                // Calculate visible range in graph coordinates
                val visibleMinX = -offset.x / scale - gridSize
                val visibleMinY = -offset.y / scale - gridSize
                val visibleMaxX = (size.width - offset.x) / scale + gridSize
                val visibleMaxY = (size.height - offset.y) / scale + gridSize

                // Draw vertical lines
                var x = (visibleMinX / gridSize).toInt() * gridSize
                while (x <= visibleMaxX) {
                    drawLine(
                        color = gridColor,
                        start = Offset(x, visibleMinY),
                        end = Offset(x, visibleMaxY),
                        strokeWidth = 1f
                    )
                    x += gridSize
                }

                // Draw horizontal lines
                var y = (visibleMinY / gridSize).toInt() * gridSize
                while (y <= visibleMaxY) {
                    drawLine(
                        color = gridColor,
                        start = Offset(visibleMinX, y),
                        end = Offset(visibleMaxX, y),
                        strokeWidth = 1f
                    )
                    y += gridSize
                }
            }

            // Draw groups first (behind everything) with alpha
            animatedGroups.forEach { (group, alpha) ->
                if (alpha > 0.01f) {
                    drawGroup(
                        group = group,
                        colors = colors,
                        alpha = alpha,
                        showEditIcon = isEditMode,
                        editIconDrawable = editIconDrawable
                    )
                }
            }

            // Build node positions map for edge drawing
            val nodePositionsMap = animatedNodes.associate { it.node.id to it.node }

            // Draw edges with alpha
            animatedEdges.forEach { (edge, alpha) ->
                if (alpha > 0.01f) {
                    drawEdge(
                        edge = edge,
                        nodesById = nodePositionsMap,
                        colors = colors,
                        router = edgeRouter,
                        alpha = alpha,
                        selectedNodeIds = selectedNodeIds,
                        segmentTime = segmentTime.value,
                        draggingNodeId = draggingNodeId,
                        dragScale = dragScale.value
                    )
                }
            }

            // Build a map of node ID -> (input name -> wire color) for connected inputs
            val nodeInputColors: Map<String, Map<String, Int>> = buildMap {
                graph.edges.forEach { edge ->
                    val wireColor = edge.slotType?.let { colors.slotColors[it.uppercase()] }
                        ?: colors.edgeColor
                    val nodeColors = getOrPut(edge.targetNodeId) { mutableMapOf() }
                    (nodeColors as MutableMap)[edge.targetInputName] = wireColor.toArgb()
                }
            }

            // Draw nodes with alpha - sort by ID for consistent z-order (higher IDs on top)
            val sortedAnimatedNodes = animatedNodes.sortedBy { it.node.id }
            sortedAnimatedNodes.forEach { (node, alpha) ->
                if (alpha > 0.01f) {
                    val highlightState = when {
                        // Mapping mode selection
                        isFieldMappingMode && node.id in mappingSelectedNodeIds -> NodeHighlightState.SELECTED
                        isFieldMappingMode && node.id in highlightedNodeIds -> NodeHighlightState.CANDIDATE
                        // Connection mode - highlight valid target nodes
                        inConnectionMode && node.id in connectionCandidateNodeIds -> NodeHighlightState.CANDIDATE
                        // Edit mode selection
                        isEditMode && node.id in selectedNodeIds -> NodeHighlightState.SELECTED
                        // Attribute editing mode
                        editingNodeId == node.id -> NodeHighlightState.SELECTED
                        else -> NodeHighlightState.NONE
                    }

                    // Determine color pair - special handling for positive/negative prompts
                    val titleLower = node.title.lowercase()
                    val colorPair = when {
                        titleLower.contains("positive") -> colors.positivePromptColors
                        titleLower.contains("negative") -> colors.negativePromptColors
                        else -> colors.categoryColors[node.category]
                    }

                    // Get edits for this node
                    val nodeEdits = nodeAttributeEdits[node.id] ?: emptyMap()

                    // Editable inputs are only highlighted when this node is being edited
                    val highlightEditableInputs = editingNodeId == node.id

                    // Check if this node is being dragged (for scale effect)
                    // Note: Position already includes dragOffset via animatedNodes
                    val isDraggingThis = draggingNodeId == node.id

                    val drawThisNode: DrawScope.() -> Unit = {
                        drawNode(
                            node = node,
                            colors = colors,
                            alpha = alpha,
                            highlightState = highlightState,
                            colorPair = colorPair,
                            nodeEdits = nodeEdits,
                            nodeDefinition = nodeDefinitions[node.classType],
                            editableInputNames = if (highlightEditableInputs) editableInputNames else emptySet(),
                            uiFieldPrefix = uiFieldPrefix,
                            displayNameResolver = displayNameResolver,
                            inputWireColors = nodeInputColors[node.id] ?: emptyMap(),
                            showEditIcon = isEditMode,
                            editIconDrawable = editIconDrawable,
                            mappedFields = graph.mappedFields
                        )
                    }

                    // Draw with scale transform for dragging node
                    if (isDraggingThis) {
                        val nodeCenter = Offset(
                            node.x + node.width / 2,
                            node.y + node.height / 2
                        )
                        withTransform({
                            scale(dragScale.value, dragScale.value, nodeCenter)
                        }, drawThisNode)
                    } else {
                        drawThisNode()
                    }
                }
            }

            // Draw notes with alpha
            var anyHeightChanged = false
            val originalNotesById = notes.associateBy { it.id }
            animatedNotes.forEach { (note, alpha) ->
                if (alpha > 0.01f) {
                    val originalNote = originalNotesById[note.id]
                    val heightBefore = originalNote?.height ?: 0f
                    val isSelected = note.id in selectedNoteIds

                    // Check if this note is being dragged (for scale effect)
                    val isDraggingThis = draggingNoteId == note.id

                    val drawThisNote: DrawScope.() -> Unit = {
                        drawNote(
                            note = note,
                            colors = colors,
                            alpha = alpha,
                            isSelected = isSelected,
                            showEditIcon = isEditMode,
                            editIconDrawable = editIconDrawable,
                            textMeasurer = textMeasurer,
                            density = density
                        )
                    }

                    // Draw with scale transform for dragging note
                    if (isDraggingThis) {
                        val noteCenter = Offset(
                            note.x + note.width / 2,
                            note.y + note.height / 2
                        )
                        withTransform({
                            scale(dragScale.value, dragScale.value, noteCenter)
                        }, drawThisNote)
                    } else {
                        drawThisNote()
                    }

                    // Copy measured height back to original note for layout
                    if (originalNote != null && note.height != heightBefore) {
                        originalNote.height = note.height
                        anyHeightChanged = true
                    }
                }
            }
            if (anyHeightChanged) {
                noteHeightsChanged = true
            }

            // Draw slot circles for connection editing
            if (isEditMode) {
                // Build a set of outputs connected to selected nodes
                val outputsConnectedToSelected: Set<Pair<String, Int>> = buildSet {
                    graph.edges.forEach { edge ->
                        if (edge.sourceNodeId in selectedNodeIds || edge.targetNodeId in selectedNodeIds) {
                            add(Pair(edge.sourceNodeId, edge.sourceOutputIndex))
                        }
                    }
                }

                // Draw output slots on all nodes (one per output) - use animatedNodes with alpha
                animatedNodes.forEach { (node, nodeAlpha) ->
                    val outputX = node.x + node.width

                    node.outputs.forEachIndexed { outputIndex, output ->
                        val outputY = node.y + calculateOutputY(node, outputIndex)

                        // Scale socket position and radii for dragging node
                        val scaledPosition = scaleSocketPosition(node, outputX, outputY, draggingNodeId, dragScale.value)
                        val scaleMultiplier = if (node.id == draggingNodeId) dragScale.value else 1f

                        // Check if this is the source slot in connection mode
                        val isSourceSlot = inConnectionMode &&
                                connectionModeState?.direction == ConnectionDirection.OUTPUT_TO_INPUT &&
                                connectionModeState?.sourceSlot?.nodeId == node.id &&
                                connectionModeState?.sourceSlot?.outputIndex == outputIndex

                        // Check if this is the source slot for long-press connection (Node Browser open)
                        val isLongPressSource = longPressSourceSlot?.nodeId == node.id &&
                                longPressSourceSlot?.outputIndex == outputIndex

                        // Check if this output is connected to a selected node
                        val isConnectedToSelected = Pair(node.id, outputIndex) in outputsConnectedToSelected

                        // Get slot color based on output type (keep original color, only source slot changes)
                        val typeColor = colors.slotColors[output.type.uppercase()] ?: colors.edgeColor
                        val slotColor = (when {
                            isSourceSlot -> colors.selectedBorder
                            isLongPressSource -> colors.candidateBorder
                            else -> typeColor
                        }).copy(alpha = nodeAlpha)

                        drawSlotSocket(
                            center = scaledPosition,
                            slotColor = slotColor,
                            holeColor = colors.nodeBackground.copy(alpha = nodeAlpha),
                            isSourceSlot = isSourceSlot,
                            isLongPressSource = isLongPressSource,
                            isConnectedToSelected = isConnectedToSelected,
                            scaleMultiplier = scaleMultiplier
                        )
                    }
                }

                // Build a set of inputs connected to selected nodes
                val inputsConnectedToSelected: Set<Pair<String, String>> = buildSet {
                    graph.edges.forEach { edge ->
                        if (edge.sourceNodeId in selectedNodeIds || edge.targetNodeId in selectedNodeIds) {
                            add(Pair(edge.targetNodeId, edge.targetInputName))
                        }
                    }
                }

                // Draw input slots for connection-type inputs on all nodes - use animatedNodes with alpha
                animatedNodes.forEach { (node, nodeAlpha) ->
                    var inputIndex = 0
                    node.inputs.forEach { (inputName, inputValue) ->
                        val isConnectionInput =
                            inputValue is InputValue.Connection || inputValue is InputValue.UnconnectedSlot

                        if (isConnectionInput) {
                            val inputX = node.x
                            val inputY = node.y + WorkflowLayoutEngine.NODE_HEADER_HEIGHT + 20f +
                                    (inputIndex * WorkflowLayoutEngine.INPUT_ROW_HEIGHT)

                            // Scale socket position and radii for dragging node
                            val scaledPosition = scaleSocketPosition(node, inputX, inputY, draggingNodeId, dragScale.value)
                            val scaleMultiplier = if (node.id == draggingNodeId) dragScale.value else 1f

                            // Check if this is the source slot in reverse connection mode (INPUT_TO_OUTPUT)
                            val isSourceSlot = inConnectionMode &&
                                    connectionModeState?.direction == ConnectionDirection.INPUT_TO_OUTPUT &&
                                    connectionModeState?.sourceSlot?.nodeId == node.id &&
                                    connectionModeState?.sourceSlot?.slotName == inputName

                            // Check if this is the source slot for long-press connection (Node Browser open)
                            val isLongPressSource = longPressSourceSlot?.nodeId == node.id &&
                                    longPressSourceSlot?.isOutput == false &&
                                    longPressSourceSlot?.slotName == inputName

                            // Check if this input is connected to a selected node
                            val isConnectedToSelected = Pair(node.id, inputName) in inputsConnectedToSelected

                            // Get slot color - use wire color for connected inputs, slot type for unconnected
                            val typeColor = when (inputValue) {
                                is InputValue.Connection -> {
                                    // Use the wire color from the connected edge
                                    nodeInputColors[node.id]?.get(inputName)?.let { Color(it) } ?: colors.edgeColor
                                }
                                is InputValue.UnconnectedSlot -> {
                                    inputValue.slotType?.let { colors.slotColors[it.uppercase()] } ?: colors.edgeColor
                                }
                                else -> colors.edgeColor
                            }
                            val slotColor = (when {
                                isSourceSlot -> colors.selectedBorder
                                isLongPressSource -> colors.candidateBorder
                                else -> typeColor
                            }).copy(alpha = nodeAlpha)

                            drawSlotSocket(
                                center = scaledPosition,
                                slotColor = slotColor,
                                holeColor = colors.nodeBackground.copy(alpha = nodeAlpha),
                                isSourceSlot = isSourceSlot,
                                isLongPressSource = isLongPressSource,
                                isConnectedToSelected = isConnectedToSelected,
                                scaleMultiplier = scaleMultiplier
                            )
                        }
                        inputIndex++
                    }
                }

                // Draw highlighted valid input slots when in connection mode
                if (inConnectionMode) {
                    val glowValue = glowPulse.value
                    connectionModeState?.validTargetSlots?.forEach { slot ->
                        // Draw pulsing glow effect around the input slot
                        // glowValue ranges from 0 to 1, animating the glow intensity
                        val baseAlpha = 0.3f + (glowValue * 0.4f)  // Alpha pulses between 0.3 and 0.7

                        // Three glow layers (outer largest/most transparent) - matches long-press glow size
                        drawGlowRings(
                            center = slot.center,
                            color = colors.candidateBorder,
                            baseAlpha = baseAlpha,
                            outerRadius = 15f + (glowValue * 35f),  // 15 -> 50
                            midRadius = 12f + (glowValue * 20f),  // 12 -> 32
                            innerRadius = 10f + (glowValue * 10f)  // 10 -> 20
                        )

                        // Draw the actual input slot (solid circle with hole)
                        // Pulse the socket color for brightness effect (towards white in dark mode, black in light mode)
                        // Size matches highlighted output circle (14f)
                        val pulseTargetColor = if (colors.isDarkTheme) Color.White else Color.Black
                        val socketColor = lerp(colors.candidateBorder, pulseTargetColor, glowValue * 0.5f)
                        drawCircle(
                            color = socketColor,
                            radius = 14f,
                            center = slot.center
                        )
                        drawCircle(
                            color = colors.nodeBackground,
                            radius = 7f,
                            center = slot.center
                        )
                    }
                }

                // Draw expanding glow during long-press gesture
                longPressSlot?.let { slot ->
                    val progress = longPressProgress.value
                    if (progress > 0f) {
                        // Three-layer expanding glow effect (sized to be visible under finger)
                        val baseAlpha = 0.3f + (progress * 0.4f)  // 0.3 -> 0.7

                        // Outer glow expands significantly
                        drawGlowRings(
                            center = slot.center,
                            color = colors.candidateBorder,
                            baseAlpha = baseAlpha,
                            outerRadius = 30f + (progress * 70f),  // 30 -> 100
                            midRadius = 24f + (progress * 40f),  // 24 -> 64
                            innerRadius = 20f + (progress * 20f)  // 20 -> 40
                        )
                    }
                }
            }
        }
    }
}
