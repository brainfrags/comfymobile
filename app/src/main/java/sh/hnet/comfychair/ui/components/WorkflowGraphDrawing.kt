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
 * Data class to hold theme colors for canvas drawing
 */
internal data class CanvasColors(
    val nodeBackground: Color,
    val nodeHeaderBackground: Color,
    val nodeBorder: Color,
    val templateTextHighlight: Color,
    val candidateBorder: Color,
    val selectedBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val edgeColor: Color,
    val slotColors: Map<String, Color>,
    val categoryColors: Map<NodeCategory, SlotColors.NodeColorPair>,
    val positivePromptColors: SlotColors.NodeColorPair,
    val negativePromptColors: SlotColors.NodeColorPair,
    val isDarkTheme: Boolean,
    val groupColor: Color = Color(0xFF3F789E)  // Blue for group outlines
)

/**
 * Note color scheme - sticky note style with single color
 */
private object NoteColors {
    // Light theme - classic yellow sticky note
    val NoteLight = Color(0xFFFFE066)        // Warm yellow
    val TextLight = Color(0xFF4A4A4A)        // Dark gray for text
    val BorderLight = Color(0xFFD4B840)      // Darker yellow for border

    // Dark theme - golden yellow sticky note (distinct from brown sampler nodes)
    val NoteDark = Color(0xFF6B5B20)         // Darker golden/mustard
    val TextDark = Color(0xFFF0E8D8)         // Warm cream text
    val BorderDark = Color(0xFF8B7B30)       // Lighter gold for border
}

/**
 * Draw a single node
 */
internal fun DrawScope.drawNode(
    node: WorkflowNode,
    colors: CanvasColors,
    alpha: Float = 1f,
    highlightState: NodeHighlightState = NodeHighlightState.NONE,
    colorPair: SlotColors.NodeColorPair? = null,
    nodeEdits: Map<String, Any> = emptyMap(),
    nodeDefinition: NodeTypeDefinition? = null,
    editableInputNames: Set<String> = emptySet(),
    uiFieldPrefix: String = "UI: %1\$s",
    displayNameResolver: (String) -> String = { it },
    inputWireColors: Map<String, Int> = emptyMap(),
    showEditIcon: Boolean = false,
    editIconDrawable: Drawable? = null,
    mappedFields: Map<Pair<String, String>, String> = emptyMap()
) {
    val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
    val cornerRadius = 16f

    // Helper to apply alpha to a color
    fun Color.withAlpha() = this.copy(alpha = this.alpha * alpha)

    // Use color pair for header and body if available, otherwise use defaults
    val baseHeaderColor = (colorPair?.header ?: colors.nodeHeaderBackground).withAlpha()
    val baseBodyColor = (colorPair?.body ?: colors.nodeBackground).withAlpha()

    // Determine border color and width based on highlight state
    // For NONE state, use a toned border matching the node's header color
    // In dark mode, lighten the border; in light mode, use header color directly
    val tonedBorderColor = if (colors.isDarkTheme) {
        lerp(baseHeaderColor, Color.White, 0.3f)
    } else {
        baseHeaderColor.copy(alpha = 0.9f * alpha)
    }
    val (borderColor, borderWidth) = when (highlightState) {
        NodeHighlightState.SELECTED -> colors.selectedBorder.withAlpha() to 8f
        NodeHighlightState.CANDIDATE -> colors.candidateBorder.withAlpha() to 6f
        NodeHighlightState.NONE -> tonedBorderColor to 3f
    }

    // Apply bypass dimming effect - lerp towards black (dark mode) or white (light mode)
    val (headerColor, bodyColor, actualBorderColor) = if (node.isBypassed) {
        val dimTarget = if (colors.isDarkTheme) Color.Black else Color.White
        Triple(
            lerp(baseHeaderColor, dimTarget, 0.6f),
            lerp(baseBodyColor, dimTarget, 0.6f),
            lerp(borderColor, dimTarget, 0.6f)
        )
    } else {
        Triple(baseHeaderColor, baseBodyColor, borderColor)
    }

    // Create clip path for the entire node shape
    val nodeClipPath = Path().apply {
        addRoundRect(
            RoundRect(
                left = node.x,
                top = node.y,
                right = node.x + node.width,
                bottom = node.y + node.height,
                cornerRadius = CornerRadius(cornerRadius)
            )
        )
    }

    // Node background (body) - use category body color
    drawRoundRect(
        color = bodyColor,
        topLeft = Offset(node.x, node.y),
        size = Size(node.width, node.height),
        cornerRadius = CornerRadius(cornerRadius)
    )

    // Header background - clipped to node shape so corners are rounded
    clipPath(nodeClipPath) {
        drawRect(
            color = headerColor,
            topLeft = Offset(node.x, node.y),
            size = Size(node.width, headerHeight)
        )
    }

    // Node border
    drawRoundRect(
        color = actualBorderColor,
        topLeft = Offset(node.x, node.y),
        size = Size(node.width, node.height),
        cornerRadius = CornerRadius(cornerRadius),
        style = Stroke(width = borderWidth)
    )

    // Header separator line - use header color for consistency
    drawLine(
        color = headerColor.copy(alpha = 0.6f),
        start = Offset(node.x, node.y + headerHeight),
        end = Offset(node.x + node.width, node.y + headerHeight),
        strokeWidth = 2f
    )

    // Draw text using native canvas
    // Dim text colors for bypassed nodes, and apply alpha
    val dimTarget = if (colors.isDarkTheme) Color.Black else Color.White
    val textPrimaryArgb = if (node.isBypassed) {
        lerp(colors.textPrimary, dimTarget, 0.5f).withAlpha().toArgb()
    } else {
        colors.textPrimary.withAlpha().toArgb()
    }
    val textSecondaryArgb = if (node.isBypassed) {
        lerp(colors.textSecondary, dimTarget, 0.5f).withAlpha().toArgb()
    } else {
        colors.textSecondary.withAlpha().toArgb()
    }
    val templateHighlightArgb = if (node.isBypassed) {
        lerp(colors.templateTextHighlight, dimTarget, 0.5f).withAlpha().toArgb()
    } else {
        colors.templateTextHighlight.withAlpha().toArgb()
    }
    val headerColorArgb = headerColor.toArgb()
    val drawableAlpha = (alpha * 255).toInt()

    drawContext.canvas.nativeCanvas.apply {
        // Title text - leave space for icons if shown (edit + bypass = 2 icons)
        val titleMaxWidth = if (showEditIcon) node.width - 104f else node.width - 32f
        val titlePaint = Paint().apply {
            color = textPrimaryArgb
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        val title = truncateText(node.title, titleMaxWidth, titlePaint)
        drawText(title, node.x + 16f, node.y + 40f, titlePaint)

        // Draw icons in top-right corner of header when in edit mode
        if (showEditIcon) {
            val iconSize = 40
            val iconTop = (node.y + 12f).toInt()

            // Edit icon (rightmost)
            if (editIconDrawable != null) {
                val editIconLeft = (node.x + node.width - 48f).toInt()
                drawTintedIcon(editIconDrawable, editIconLeft, iconTop, iconSize, textSecondaryArgb, drawableAlpha)
            }
        }

        // Input labels
        val inputPaint = Paint().apply {
            color = textSecondaryArgb
            textSize = 22f
            isAntiAlias = true
        }

        // Paint for editable inputs (when side sheet is open)
        val editablePaint = Paint().apply {
            color = colors.selectedBorder.withAlpha().toArgb()
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }

        // Paint for value text inside boxes
        val valueTextPaint = Paint().apply {
            color = textPrimaryArgb
            textSize = 20f
            isAntiAlias = true
        }

        // Paint for template value text (bold, no box)
        val templateValuePaint = Paint().apply {
            color = templateHighlightArgb
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }

        // Paint for value box background (uses header color)
        val valueBoxPaint = Paint().apply {
            color = headerColorArgb
            isAntiAlias = true
        }

        // Red color for edited values
        val editedColorArgb = android.graphics.Color.RED

        var inputY = node.y + headerHeight + 32f
        node.inputs.forEach { (name, value) ->
            // Check if this is a connection-type input (Connection or UnconnectedSlot)
            val isConnectionInput = value is InputValue.Connection || value is InputValue.UnconnectedSlot

            // Get the original value (only for Literal inputs)
            val rawOriginalValue = when (value) {
                is InputValue.Literal -> value.value
                is InputValue.Connection -> null
                is InputValue.UnconnectedSlot -> null
            }

            // Normalize original value: if empty, use effective default from definition
            val inputDefinition = nodeDefinition?.inputs?.find { it.name == name }
            val originalValue = if (rawOriginalValue == null || rawOriginalValue == "") {
                inputDefinition?.getEffectiveDefault()
            } else {
                rawOriginalValue
            }

            // Get the current value - use edit if available, otherwise original
            val editedValue = nodeEdits[name]
            val currentValue = editedValue ?: originalValue

            // Check if this value has been edited AND is different from (normalized) original
            val isEdited = editedValue != null && !valuesEqual(editedValue, originalValue, inputDefinition?.type)

            // Only show value string for literal inputs (not connection-type)
            val valueStr = if (!isConnectionInput) {
                currentValue?.let { formatInputValue(it, node.id, name, mappedFields, uiFieldPrefix, displayNameResolver) }
            } else {
                null
            }

            // Check if value contains actual {{...}} template pattern
            val hasTemplatePattern = currentValue?.toString()?.let { str ->
                str.contains("{{") && str.contains("}}")
            } ?: false

            // Determine which paint to use for the key name
            val wireColor = inputWireColors[name]
            // For UnconnectedSlot, get color from slot type (with alpha applied)
            val slotTypeColor = if (value is InputValue.UnconnectedSlot) {
                colors.slotColors[value.slotType.uppercase()]?.withAlpha()?.toArgb()
            } else null

            val keyPaint = when {
                // Editable inputs highlighted when side sheet is open
                name in editableInputNames -> editablePaint
                // Connected inputs: bold with blended wire color
                wireColor != null -> {
                    // Blend wire color with standard text color (50/50)
                    val blendedColor = blendColors(wireColor, textSecondaryArgb, 0.5f)
                    Paint().apply {
                        color = blendedColor
                        textSize = 22f
                        typeface = Typeface.DEFAULT_BOLD
                        isAntiAlias = true
                    }
                }
                // Unconnected slot: bold with slot type color
                slotTypeColor != null -> {
                    val blendedColor = blendColors(slotTypeColor, textSecondaryArgb, 0.5f)
                    Paint().apply {
                        color = blendedColor
                        textSize = 22f
                        typeface = Typeface.DEFAULT_BOLD
                        isAntiAlias = true
                    }
                }
                // Normal
                else -> inputPaint
            }

            // Draw key name on the left
            drawText(name, node.x + 16f, inputY, keyPaint)

            // Draw value on the right if present (only for literal inputs)
            if (currentValue is Boolean) {
                // Draw a toggle switch for boolean values
                val toggleWidth = 44f
                val toggleHeight = 24f
                val toggleRight = node.x + node.width - 12f
                val toggleLeft = toggleRight - toggleWidth
                val toggleTop = inputY - 18f
                val toggleBottom = toggleTop + toggleHeight
                val toggleRadius = toggleHeight / 2

                // Draw track (edited: blended red, on: selectedBorder/primary, off: nodeBorder/outline)
                val trackPaint = Paint().apply {
                    color = when {
                        isEdited -> blendColors(textPrimaryArgb, editedColorArgb, 0.5f)
                        currentValue -> colors.selectedBorder.withAlpha().toArgb()
                        else -> colors.nodeBorder.withAlpha().toArgb()
                    }
                    isAntiAlias = true
                }.also { it.alpha = drawableAlpha }
                val trackRect = android.graphics.RectF(toggleLeft, toggleTop, toggleRight, toggleBottom)
                drawRoundRect(trackRect, toggleRadius, toggleRadius, trackPaint)

                // Draw thumb
                // Light mode: always white; Dark mode: black when on, white when off
                val thumbRadius = (toggleHeight - 8f) / 2
                val thumbPadding = 4f
                val thumbCenterY = toggleTop + toggleHeight / 2
                val thumbCenterX = if (currentValue) {
                    toggleRight - thumbPadding - thumbRadius
                } else {
                    toggleLeft + thumbPadding + thumbRadius
                }

                val thumbColor = if (colors.isDarkTheme && currentValue) {
                    android.graphics.Color.BLACK
                } else {
                    android.graphics.Color.WHITE
                }
                val thumbPaint = Paint().apply {
                    color = thumbColor
                    isAntiAlias = true
                }.also { it.alpha = drawableAlpha }
                drawCircle(thumbCenterX, thumbCenterY, thumbRadius, thumbPaint)
            } else if (valueStr != null) {
                val boxPaddingH = 8f
                val boxPaddingV = 6f
                val textHeight = 20f // Approximate text height based on font size
                val boxHeight = textHeight + boxPaddingV * 2
                val boxRight = node.x + node.width - 12f
                val boxWidth = node.width * 0.5f
                val boxLeft = boxRight - boxWidth
                val maxValueWidth = boxWidth - boxPaddingH * 2

                // Choose paint based on whether this is a template or edited value
                val valuePaint = when {
                    hasTemplatePattern -> templateValuePaint
                    isEdited -> Paint().apply {
                        color = blendColors(textPrimaryArgb, editedColorArgb, 0.5f)
                        textSize = 20f
                        typeface = Typeface.DEFAULT_BOLD
                        isAntiAlias = true
                    }

                    else -> valueTextPaint
                }

                // Truncate value to fit in available space
                val truncatedValue = truncateText(valueStr, maxValueWidth, valuePaint)

                // Center the box vertically on the text baseline
                val boxTop = inputY - textHeight - boxPaddingV + 4f
                val boxBottom = boxTop + boxHeight

                // Draw rounded rectangle background only for non-template values
                if (!hasTemplatePattern) {
                    val boxRect = android.graphics.RectF(boxLeft, boxTop, boxRight, boxBottom)
                    drawRoundRect(boxRect, 6f, 6f, valueBoxPaint)
                }

                // Draw value text left-aligned with padding
                val textX = boxLeft + boxPaddingH
                val textY = inputY
                drawText(truncatedValue, textX, textY, valuePaint)
            }

            inputY += WorkflowLayoutEngine.INPUT_ROW_HEIGHT
        }

        // Calculate where outputs start (after literal inputs, aligned with connection inputs)
        val literalInputCount = node.inputs.count { (_, value) -> value is InputValue.Literal }
        var outputY = node.y + headerHeight + 32f + (literalInputCount * WorkflowLayoutEngine.INPUT_ROW_HEIGHT)

        // Draw outputs on the right side
        node.outputs.forEachIndexed { _, output ->
            // Get color for output type (with alpha applied)
            val outputColorInt = colors.slotColors[output.type.uppercase()]?.withAlpha()?.toArgb()

            // Create paint for output name (right-aligned, colored)
            val outputPaint = if (outputColorInt != null) {
                val blendedColor = blendColors(outputColorInt, textSecondaryArgb, 0.5f)
                Paint().apply {
                    color = blendedColor
                    textSize = 22f
                    typeface = Typeface.DEFAULT_BOLD
                    isAntiAlias = true
                    textAlign = Paint.Align.RIGHT
                }
            } else {
                Paint().apply {
                    color = textSecondaryArgb
                    textSize = 22f
                    typeface = Typeface.DEFAULT_BOLD
                    isAntiAlias = true
                    textAlign = Paint.Align.RIGHT
                }
            }

            // Draw output name (right-aligned, with padding from right edge)
            val outputTextX = node.x + node.width - 16f
            drawText(output.name, outputTextX, outputY, outputPaint)

            outputY += WorkflowLayoutEngine.INPUT_ROW_HEIGHT
        }
    }
}

/**
 * Draw an edge (connection) between two nodes.
 * Uses the configured edge router for path computation.
 * When connected to a selected node, animates interweaving colored segments along the wire.
 */
internal fun DrawScope.drawEdge(
    edge: WorkflowEdge,
    nodesById: Map<String, WorkflowNode>,
    colors: CanvasColors,
    router: EdgeRouter,
    alpha: Float = 1f,
    selectedNodeIds: Set<String> = emptySet(),
    segmentTime: Float = 0f,
    draggingNodeId: String? = null,
    dragScale: Float = 1f
) {
    val sourceNode = nodesById[edge.sourceNodeId] ?: return
    val targetNode = nodesById[edge.targetNodeId] ?: return

    // Helper to apply alpha to a color
    fun Color.withAlpha() = this.copy(alpha = this.alpha * alpha)

    // Connection points: always exit right side of source, enter left side of target
    // Apply scale transform when connected to a dragging node
    val sourceSocketX = sourceNode.x + sourceNode.width
    val sourceSocketY = sourceNode.y + calculateOutputY(sourceNode, edge.sourceOutputIndex)
    val scaledStart = scaleSocketPosition(sourceNode, sourceSocketX, sourceSocketY, draggingNodeId, dragScale)
    val startX = scaledStart.x
    val startY = scaledStart.y

    val targetSocketX = targetNode.x
    val targetSocketY = targetNode.y + calculateInputY(targetNode, edge.targetInputName)
    val scaledEnd = scaleSocketPosition(targetNode, targetSocketX, targetSocketY, draggingNodeId, dragScale)
    val endX = scaledEnd.x
    val endY = scaledEnd.y

    // Resolve base color from slot type, fallback to default
    val baseEdgeColor = (edge.slotType?.let { slotType ->
        colors.slotColors[slotType.uppercase()]
    } ?: colors.edgeColor).withAlpha()

    // Check if this edge is connected to a selected node
    val isConnectedToSelected = edge.sourceNodeId in selectedNodeIds || edge.targetNodeId in selectedNodeIds

    // Make wires thicker when connected to selected node (same color as normal)
    // Highlight segments use the selected node's frame color
    val edgeColor: Color
    val highlightColor: Color
    val edgeWidth: Float
    if (isConnectedToSelected) {
        edgeColor = baseEdgeColor  // Wire stays same color
        highlightColor = colors.selectedBorder.withAlpha()  // Same as highlighted node's frame
        edgeWidth = 8f
    } else {
        edgeColor = baseEdgeColor
        highlightColor = baseEdgeColor
        edgeWidth = 4f
    }

    // Compute the path using the configured router
    val startPoint = Offset(startX, startY)
    val endPoint = Offset(endX, endY)
    val routedPath = router.computeRoute(startPoint, endPoint)
    val path = routedPath.path

    // Draw the path - use animated interweaving segments for highlighted wires
    if (isConnectedToSelected) {
        val segmentLength = 20f  // Length of each colored segment
        // Animate phase: negative to flow from output to input
        val animatedPhase = -segmentTime * segmentLength * 2

        // Draw base color segments (dashed)
        drawPath(
            path = path,
            color = edgeColor,
            style = Stroke(
                width = edgeWidth,
                pathEffect = PathEffect.dashPathEffect(
                    intervals = floatArrayOf(segmentLength, segmentLength),
                    phase = animatedPhase
                )
            )
        )

        // Draw highlight color segments (offset by segmentLength to interweave)
        drawPath(
            path = path,
            color = highlightColor,
            style = Stroke(
                width = edgeWidth,
                pathEffect = PathEffect.dashPathEffect(
                    intervals = floatArrayOf(segmentLength, segmentLength),
                    phase = animatedPhase + segmentLength
                )
            )
        )
    } else {
        // Non-highlighted: solid color
        drawPath(
            path = path,
            color = edgeColor,
            style = Stroke(width = edgeWidth)
        )
    }

    // Draw small circle at connection points (use highlight color when selected)
    val endpointColor = if (isConnectedToSelected) highlightColor else edgeColor
    drawCircle(
        color = endpointColor,
        radius = 8f,
        center = Offset(startX, startY)
    )
    drawCircle(
        color = endpointColor,
        radius = 8f,
        center = Offset(endX, endY)
    )
}

/**
 * Draw a group container.
 * Groups are semi-transparent rectangles with titles.
 */
internal fun DrawScope.drawGroup(
    group: RenderedGroup,
    colors: CanvasColors,
    alpha: Float = 1f,
    showEditIcon: Boolean = false,
    editIconDrawable: Drawable? = null
) {
    val groupColor = colors.groupColor

    val cornerRadius = 16f
    val fontSize = WorkflowLayoutEngine.GROUP_HEADER_HEIGHT
    val drawableAlpha = (alpha * 255).toInt()

    // Draw semi-transparent background (0.15 base alpha * fade alpha)
    drawRoundRect(
        color = groupColor.copy(alpha = 0.15f * alpha),
        topLeft = Offset(group.x, group.y),
        size = Size(group.width, group.height),
        cornerRadius = CornerRadius(cornerRadius)
    )

    // Draw border (0.6 base alpha * fade alpha)
    drawRoundRect(
        color = groupColor.copy(alpha = 0.6f * alpha),
        topLeft = Offset(group.x, group.y),
        size = Size(group.width, group.height),
        cornerRadius = CornerRadius(cornerRadius),
        style = Stroke(width = 3f)
    )

    // Draw title text and edit icon
    drawContext.canvas.nativeCanvas.apply {
        val titleColorArgb = groupColor.copy(alpha = alpha).toArgb()
        val titlePaint = android.graphics.Paint().apply {
            color = titleColorArgb
            textSize = fontSize
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        // Match node vertical positioning: title baseline at y + 12 + fontSize
        val titleY = group.y + 12f + fontSize
        drawText(group.title, group.x + 16f, titleY, titlePaint)

        // Draw edit icon in top-right corner (same as nodes) when in edit mode
        if (showEditIcon && editIconDrawable != null) {
            val iconSize = 40
            val iconLeft = (group.x + group.width - 48f).toInt()
            val iconTop = (group.y + 12f).toInt()

            drawTintedIcon(editIconDrawable, iconLeft, iconTop, iconSize, titleColorArgb, drawableAlpha)
        }
    }
}

/**
 * Scale a socket position around the node's center when the node is being dragged.
 * Used to ensure socket indicators and edge endpoints scale with the node body.
 */
internal fun scaleSocketPosition(
    node: WorkflowNode,
    socketX: Float,
    socketY: Float,
    draggingNodeId: String?,
    dragScale: Float
): Offset {
    if (node.id != draggingNodeId || dragScale == 1f) {
        return Offset(socketX, socketY)
    }
    val cx = node.x + node.width / 2
    val cy = node.y + node.height / 2
    return Offset(
        cx + dragScale * (socketX - cx),
        cy + dragScale * (socketY - cy)
    )
}

/**
 * Draw a markdown note.
 * Notes look like nodes but with distinct amber/gold colors.
 * Uses TextMeasurer for markdown-formatted content with word wrapping.
 * Measures actual height and updates note.height for layout consistency.
 */
internal fun DrawScope.drawNote(
    note: WorkflowNote,
    colors: CanvasColors,
    alpha: Float = 1f,
    isSelected: Boolean = false,
    showEditIcon: Boolean = false,
    editIconDrawable: Drawable? = null,
    textMeasurer: TextMeasurer? = null,
    density: androidx.compose.ui.unit.Density? = null
) {
    // Helper to apply alpha to a color
    fun Color.withAlpha() = this.copy(alpha = this.alpha * alpha)

    // Select colors based on theme - sticky note style with single color
    val noteColor = (if (colors.isDarkTheme) NoteColors.NoteDark else NoteColors.NoteLight).withAlpha()
    val textColor = (if (colors.isDarkTheme) NoteColors.TextDark else NoteColors.TextLight).withAlpha()
    val noteBorderColor = (if (colors.isDarkTheme) NoteColors.BorderDark else NoteColors.BorderLight).withAlpha()
    val drawableAlpha = (alpha * 255).toInt()

    val cornerRadius = 16f
    val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
    val contentPadding = 16f

    // Measure text and calculate actual height
    var effectiveHeight = note.height
    var textLayoutResult: androidx.compose.ui.text.TextLayoutResult? = null

    if (textMeasurer != null && density != null) {
        val contentWidth = (note.width - contentPadding * 2).toInt()

        // Convert pixel sizes to sp (20f pixels = same as node text)
        val fontSizeSp = with(density) { 20f.toSp() }
        val lineHeightSp = with(density) { 24f.toSp() }

        // Parse markdown to AnnotatedString
        val codeBackgroundColor = noteBorderColor.copy(alpha = noteBorderColor.alpha * 0.4f)
        val annotatedContent = MarkdownParser.parse(
            markdown = note.content,
            codeBackgroundColor = codeBackgroundColor,
            baseFontSize = fontSizeSp
        )

        // Measure text with constraints
        textLayoutResult = textMeasurer.measure(
            text = annotatedContent,
            style = TextStyle(
                color = textColor,
                fontSize = fontSizeSp,
                lineHeight = lineHeightSp
            ),
            constraints = Constraints(maxWidth = contentWidth)
        )

        // Calculate actual height from measured content
        val measuredHeight = headerHeight + contentPadding * 2 + textLayoutResult.size.height
        effectiveHeight = measuredHeight

        // Update note model for layout consistency
        if (note.height != effectiveHeight) {
            note.height = effectiveHeight
        }
    }

    // Draw single-color sticky note background
    drawRoundRect(
        color = noteColor,
        topLeft = Offset(note.x, note.y),
        size = Size(note.width, effectiveHeight),
        cornerRadius = CornerRadius(cornerRadius)
    )

    // Border
    val borderWidth = if (isSelected) 6f else 3f
    val borderColor = if (isSelected) colors.selectedBorder.withAlpha() else noteBorderColor
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(note.x, note.y),
        size = Size(note.width, effectiveHeight),
        cornerRadius = CornerRadius(cornerRadius),
        style = Stroke(width = borderWidth)
    )

    // Draw title using native canvas
    val textColorArgb = textColor.toArgb()
    drawContext.canvas.nativeCanvas.apply {
        val titleMaxWidth = if (showEditIcon) note.width - 104f else note.width - 32f
        val titlePaint = android.graphics.Paint().apply {
            color = textColorArgb
            textSize = 24f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            isAntiAlias = true
        }
        val title = truncateText(note.title, titleMaxWidth, titlePaint)
        drawText(title, note.x + 16f, note.y + 40f, titlePaint)

        // Draw edit icon when in edit mode
        if (showEditIcon && editIconDrawable != null) {
            val iconSize = 40
            val iconLeft = (note.x + note.width - 48f).toInt()
            val iconTop = (note.y + 12f).toInt()

            drawTintedIcon(editIconDrawable, iconLeft, iconTop, iconSize, textColorArgb, drawableAlpha)
        }
    }

    // Draw markdown content with alpha
    if (textLayoutResult != null) {
        drawText(
            textLayoutResult = textLayoutResult,
            topLeft = Offset(note.x + contentPadding, note.y + headerHeight + contentPadding),
            alpha = alpha
        )
    } else {
        // Fallback: Draw content using native canvas (no markdown formatting)
        drawContext.canvas.nativeCanvas.apply {
            val contentPaint = android.graphics.Paint().apply {
                color = textColorArgb
                textSize = 20f
                isAntiAlias = true
            }

            val lineHeight = WorkflowLayoutEngine.NOTE_LINE_HEIGHT
            val lines = note.content.lines()

            var contentY = note.y + headerHeight + 28f
            for (line in lines) {
                val truncatedLine = truncateText(line, note.width - 32f, contentPaint)
                drawText(truncatedLine, note.x + 16f, contentY, contentPaint)
                contentY += lineHeight
            }
        }
    }
}

/**
 * Calculate a point along a cubic Bezier curve at parameter t (0-1).
 */
private fun cubicBezierPoint(
    start: Offset,
    control1: Offset,
    control2: Offset,
    end: Offset,
    t: Float
): Offset {
    val u = 1 - t
    val tt = t * t
    val uu = u * u
    val uuu = uu * u
    val ttt = tt * t

    return Offset(
        x = uuu * start.x + 3 * uu * t * control1.x + 3 * u * tt * control2.x + ttt * end.x,
        y = uuu * start.y + 3 * uu * t * control1.y + 3 * u * tt * control2.y + ttt * end.y
    )
}

/**
 * Approximate the arc length of a cubic Bezier curve by sampling.
 */
private fun approximateBezierLength(
    start: Offset,
    control1: Offset,
    control2: Offset,
    end: Offset,
    samples: Int = 30
): Float {
    var length = 0f
    var prevPoint = start
    for (i in 1..samples) {
        val t = i.toFloat() / samples
        val point = cubicBezierPoint(start, control1, control2, end, t)
        length += (point - prevPoint).getDistance()
        prevPoint = point
    }
    return length
}

/**
 * Find the point on a Bezier curve at a given arc length distance from the start.
 * Returns null if distance exceeds curve length.
 */
private fun pointAtArcLength(
    start: Offset,
    control1: Offset,
    control2: Offset,
    end: Offset,
    targetDistance: Float,
    samples: Int = 30
): Offset? {
    if (targetDistance <= 0f) return start

    var accumulatedDistance = 0f
    var prevPoint = start

    for (i in 1..samples) {
        val t = i.toFloat() / samples
        val point = cubicBezierPoint(start, control1, control2, end, t)
        val segmentLength = (point - prevPoint).getDistance()

        if (accumulatedDistance + segmentLength >= targetDistance) {
            // Interpolate within this segment for smooth positioning
            val remaining = targetDistance - accumulatedDistance
            val fraction = remaining / segmentLength
            return Offset(
                prevPoint.x + (point.x - prevPoint.x) * fraction,
                prevPoint.y + (point.y - prevPoint.y) * fraction
            )
        }

        accumulatedDistance += segmentLength
        prevPoint = point
    }

    // Distance exceeds curve length
    return null
}

/**
 * Calculate the Y position for a specific input on a node
 */
private fun calculateInputY(node: WorkflowNode, inputName: String): Float {
    val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
    val inputIndex = node.inputs.keys.indexOf(inputName)
    return if (inputIndex >= 0) {
        headerHeight + 20f + (inputIndex * WorkflowLayoutEngine.INPUT_ROW_HEIGHT)
    } else {
        node.height / 2
    }
}

/**
 * Calculate the Y offset for an output slot based on its index.
 * Outputs are positioned after literal inputs.
 */
internal fun calculateOutputY(node: WorkflowNode, outputIndex: Int): Float {
    val headerHeight = WorkflowLayoutEngine.NODE_HEADER_HEIGHT
    // Count literal inputs to know where outputs start
    val literalInputCount = node.inputs.count { (_, value) -> value is InputValue.Literal }
    // Outputs start after literal inputs
    return headerHeight + 20f + (literalInputCount * WorkflowLayoutEngine.INPUT_ROW_HEIGHT) +
            (outputIndex * WorkflowLayoutEngine.INPUT_ROW_HEIGHT)
}


/**
 * Truncate text to fit within a given width
 */
private fun truncateText(text: String, maxWidth: Float, paint: Paint): String {
    if (paint.measureText(text) <= maxWidth) return text

    var truncated = text
    while (truncated.isNotEmpty() && paint.measureText("$truncated...") > maxWidth) {
        truncated = truncated.dropLast(1)
    }
    return if (truncated.isEmpty()) "..." else "$truncated..."
}

/**
 * Format an input value for display.
 * Template placeholders like {{clip_name}} are converted to UI display names.
 * Also shows "UI: X" label for fields that are mapped in the original workflow,
 * even if the current value is a literal (e.g., saved edit replaced placeholder).
 */
private fun formatInputValue(
    value: Any,
    nodeId: String,
    inputName: String,
    mappedFields: Map<Pair<String, String>, String>,
    uiFieldPrefix: String,
    displayNameResolver: (String) -> String
): String {
    return when (value) {
        is String -> {
            // Check for template pattern {{placeholder_name}}
            val templateRegex = Regex("""\{\{(\w+)\}\}""")
            val match = templateRegex.matchEntire(value)
            if (match != null) {
                // Extract placeholder name and get display name using resolver
                val placeholderName = match.groupValues[1]
                val displayName = displayNameResolver(placeholderName)
                uiFieldPrefix.format(displayName)
            } else {
                // Check if this field is mapped in the original workflow
                val mappedPlaceholder = mappedFields[Pair(nodeId, inputName)]
                if (mappedPlaceholder != null) {
                    // Show "UI: X" label for mapped field even with literal value
                    val displayName = displayNameResolver(mappedPlaceholder)
                    uiFieldPrefix.format(displayName)
                } else if (value.length > 20) {
                    "\"${value.take(17)}...\""
                } else {
                    "\"$value\""
                }
            }
        }

        is Number -> {
            // Check if this field is mapped in the original workflow
            val mappedPlaceholder = mappedFields[Pair(nodeId, inputName)]
            if (mappedPlaceholder != null) {
                val displayName = displayNameResolver(mappedPlaceholder)
                uiFieldPrefix.format(displayName)
            } else {
                value.toString()
            }
        }
        is Boolean -> value.toString()
        else -> value.toString().take(20)
    }
}

/**
 * Blend two ARGB colors together.
 * @param color1 First color (ARGB int)
 * @param color2 Second color (ARGB int)
 * @param ratio Blend ratio (0.0 = all color1, 1.0 = all color2)
 * @return Blended color as ARGB int
 */
private fun blendColors(color1: Int, color2: Int, ratio: Float): Int {
    val inverseRatio = 1f - ratio
    val a = (android.graphics.Color.alpha(color1) * inverseRatio + android.graphics.Color.alpha(color2) * ratio).toInt()
    val r = (android.graphics.Color.red(color1) * inverseRatio + android.graphics.Color.red(color2) * ratio).toInt()
    val g = (android.graphics.Color.green(color1) * inverseRatio + android.graphics.Color.green(color2) * ratio).toInt()
    val b = (android.graphics.Color.blue(color1) * inverseRatio + android.graphics.Color.blue(color2) * ratio).toInt()
    return android.graphics.Color.argb(a, r, g, b)
}

/**
 * Draw a tinted copy of an icon drawable (the original drawable is not modified).
 */
private fun android.graphics.Canvas.drawTintedIcon(
    drawable: Drawable,
    left: Int,
    top: Int,
    size: Int,
    tint: Int,
    alpha: Int
) {
    val iconCopy = drawable.mutate().constantState?.newDrawable()?.mutate()
    if (iconCopy != null) {
        DrawableCompat.setTint(iconCopy, tint)
        iconCopy.alpha = alpha
        iconCopy.setBounds(left, top, left + size, top + size)
        iconCopy.draw(this)
    }
}

/**
 * Draw a connection socket for an input or output slot: a colored outer circle with an inner
 * "hole" for contrast. Source and long-press source slots are drawn as solid circles.
 */
internal fun DrawScope.drawSlotSocket(
    center: Offset,
    slotColor: Color,
    holeColor: Color,
    isSourceSlot: Boolean,
    isLongPressSource: Boolean,
    isConnectedToSelected: Boolean,
    scaleMultiplier: Float
) {
    // Use larger size if connected to selected or is source/long-press slot
    val outerRadius = when {
        isSourceSlot -> 14f
        isLongPressSource -> 16f  // Slightly larger for visibility
        isConnectedToSelected -> 15f
        else -> 10f
    }
    val innerRadius = when {
        isSourceSlot -> 6f
        isLongPressSource -> 0f  // Solid circle for long-press source
        isConnectedToSelected -> 9f
        else -> 6f
    }

    drawCircle(
        color = slotColor,
        radius = outerRadius * scaleMultiplier,
        center = center
    )

    // Draw inner circle for contrast (not for source/long-press slots)
    if (!isSourceSlot && !isLongPressSource) {
        drawCircle(
            color = holeColor,
            radius = innerRadius * scaleMultiplier,
            center = center
        )
    }
}

/**
 * Draw a three-layer glow (outer = most transparent, inner = most opaque) around a point.
 */
internal fun DrawScope.drawGlowRings(
    center: Offset,
    color: Color,
    baseAlpha: Float,
    outerRadius: Float,
    midRadius: Float,
    innerRadius: Float
) {
    drawCircle(
        color = color.copy(alpha = baseAlpha * 0.3f),
        radius = outerRadius,
        center = center
    )
    drawCircle(
        color = color.copy(alpha = baseAlpha * 0.5f),
        radius = midRadius,
        center = center
    )
    drawCircle(
        color = color.copy(alpha = baseAlpha * 0.8f),
        radius = innerRadius,
        center = center
    )
}
