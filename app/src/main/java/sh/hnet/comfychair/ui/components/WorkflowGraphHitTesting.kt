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
import androidx.compose.ui.input.pointer.PointerInputScope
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
 * Find an output slot at the given graph coordinates.
 * Returns the SlotPosition if found within the hit radius, null otherwise.
 */
internal fun findOutputSlotAt(
    graphX: Float,
    graphY: Float,
    nodes: List<WorkflowNode>,
    slotHitRadius: Float
): SlotPosition? {
    for (node in nodes) {
        // Output slots are on the right side of the node
        val outputX = node.x + node.width

        // Check each output at its correct Y position
        node.outputs.forEachIndexed { outputIndex, output ->
            val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
            val literalInputCount = node.inputs.count { (_, v) -> v is InputValue.Literal }
            val outputY = node.y + headerHeight + 20f +
                    (literalInputCount * WorkflowLayoutEngine.INPUT_ROW_HEIGHT) +
                    (outputIndex * WorkflowLayoutEngine.INPUT_ROW_HEIGHT)

            val dx = graphX - outputX
            val dy = graphY - outputY
            if (dx * dx + dy * dy <= slotHitRadius * slotHitRadius) {
                return SlotPosition(
                    nodeId = node.id,
                    slotName = output.name,
                    isOutput = true,
                    outputIndex = outputIndex,
                    center = Offset(outputX, outputY),
                    slotType = output.type
                )
            }
        }
    }
    return null
}

/**
 * Find an input slot at the given graph coordinates.
 * Only returns connection-type inputs (Connection or UnconnectedSlot).
 * Returns the SlotPosition if found within the hit radius, null otherwise.
 */
internal fun findInputSlotAt(
    graphX: Float,
    graphY: Float,
    nodes: List<WorkflowNode>,
    slotHitRadius: Float,
    nodeDefinitions: Map<String, NodeTypeDefinition>
): SlotPosition? {
    for (node in nodes) {
        // Input slots are on the left side of the node
        val inputX = node.x
        var inputIndex = 0

        for ((inputName, inputValue) in node.inputs) {
            // Only check connection-type inputs
            val isConnectionInput = inputValue is InputValue.Connection ||
                inputValue is InputValue.UnconnectedSlot

            if (isConnectionInput) {
                val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
                val inputY = node.y + headerHeight + 20f +
                    (inputIndex * WorkflowLayoutEngine.INPUT_ROW_HEIGHT)

                val dx = graphX - inputX
                val dy = graphY - inputY
                if (dx * dx + dy * dy <= slotHitRadius * slotHitRadius) {
                    // Resolve slot type - for connected inputs, look up from node definition
                    val slotType = when (inputValue) {
                        is InputValue.UnconnectedSlot -> inputValue.slotType
                        is InputValue.Connection -> {
                            nodeDefinitions[node.classType]?.inputs
                                ?.find { it.name == inputName }?.type
                        }
                        else -> null
                    }
                    return SlotPosition(
                        nodeId = node.id,
                        slotName = inputName,
                        isOutput = false,
                        outputIndex = 0,
                        center = Offset(inputX, inputY),
                        slotType = slotType
                    )
                }
            }
            inputIndex++
        }
    }
    return null
}

/**
 * Detect a long-press on a connection slot.
 * A gesture only starts when [findSlotAt] finds a slot under the initial touch (in graph coordinates).
 * The press triggers after 500ms if the finger is still down and has not moved more than 20 screen pixels.
 * [onPressSlotChanged] drives the visual feedback: the slot while pressing, null when finished or cancelled.
 */
internal suspend fun PointerInputScope.detectSlotLongPress(
    currentOffset: () -> Offset,
    currentScale: () -> Float,
    findSlotAt: (graphX: Float, graphY: Float) -> SlotPosition?,
    onPressSlotChanged: (SlotPosition?) -> Unit,
    onLongPress: (SlotPosition) -> Unit
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val downTime = System.currentTimeMillis()
        val longPressTimeout = 500L
        val pollInterval = 50L  // Check every 50ms even without events

        // Transform to graph coordinates
        val graphX = (down.position.x - currentOffset().x) / currentScale()
        val graphY = (down.position.y - currentOffset().y) / currentScale()

        // Check if down is on a slot
        val hitSlot = findSlotAt(graphX, graphY)
        if (hitSlot == null) {
            return@awaitEachGesture
        }

        // Start visual feedback
        onPressSlotChanged(hitSlot)

        var pointer = down

        while (true) {
            // Use timeout to avoid blocking forever when finger is still
            val event = withTimeoutOrNull(pollInterval) {
                awaitPointerEvent(PointerEventPass.Initial)
            }

            // Check timeout first (works even if no event received)
            if (System.currentTimeMillis() - downTime > longPressTimeout) {
                // Verify finger is still down before triggering
                val currentEvent = currentEvent
                val stillPressed = currentEvent.changes.any { it.id == pointer.id && it.pressed }
                if (stillPressed) {
                    onLongPress(hitSlot)
                }
                onPressSlotChanged(null)
                // Wait for finger release
                waitForUpOrCancellation()
                break
            }

            // Process event if one was received
            if (event != null) {
                val change = event.changes.firstOrNull { it.id == pointer.id }

                if (change == null || !change.pressed) {
                    // Released before threshold - cancel
                    onPressSlotChanged(null)
                    break
                }

                // Check movement tolerance (20f screen pixels)
                val moved = (change.position - down.position).getDistance() > 20f
                if (moved) {
                    onPressSlotChanged(null)
                    break
                }

                pointer = change
            }
        }
    }
}
