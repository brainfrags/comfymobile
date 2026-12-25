package sh.hnet.comfychair.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import sh.hnet.comfychair.ui.components.shared.NoOverscrollContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.ViewModule
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarColors
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sh.hnet.comfychair.R
import sh.hnet.comfychair.WorkflowType
import sh.hnet.comfychair.WorkflowTypeDisplay
import sh.hnet.comfychair.ui.components.NodeAttributeSideSheet
import sh.hnet.comfychair.ui.components.NodeBrowserBottomSheet
import sh.hnet.comfychair.ui.components.WorkflowGraphCanvas
import sh.hnet.comfychair.viewmodel.WorkflowEditorViewModel
import sh.hnet.comfychair.workflow.ConnectionDirection
import sh.hnet.comfychair.workflow.FieldMappingState
import sh.hnet.comfychair.workflow.InputDefinition
import sh.hnet.comfychair.workflow.OutputSlot
import sh.hnet.comfychair.workflow.RenderedGroup
import sh.hnet.comfychair.workflow.WorkflowLayoutEngine
import sh.hnet.comfychair.workflow.WorkflowMappingState
import sh.hnet.comfychair.workflow.WorkflowNode

/**
 * Floating toolbar for the workflow editor with zoom controls and mode-specific actions.
 * This toolbar does NOT include the FAB - the FAB is rendered separately to maintain its size.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun WorkflowEditorFloatingToolbar(
    expanded: Boolean,
    isFieldMappingMode: Boolean,
    canConfirmMapping: Boolean,
    isEditMode: Boolean,
    viewingWorkflowIsBuiltIn: Boolean,
    hasSelection: Boolean,
    selectedCount: Int,
    scale: Float,
    onConfirmMapping: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onSetZoom100: () -> Unit,
    onResetZoom: () -> Unit,
    onEnterEditMode: () -> Unit,
    onExitEditMode: () -> Unit,
    onDeleteSelected: () -> Unit,
    onDuplicateSelected: () -> Unit,
    onAddNode: () -> Unit,
    onAddNote: () -> Unit,
    onBypassSelected: () -> Unit,
    onGroupSelected: () -> Unit,
    onUngroupSelected: () -> Unit,
    canUngroup: Boolean,
    onCleanup: () -> Unit,
    onDone: () -> Unit,
    isManualPlacementEnabled: Boolean = false,
    onToggleManualPlacement: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    // Custom colors that properly follow the system theme
    val toolbarColors = FloatingToolbarColors(
        toolbarContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        toolbarContentColor = MaterialTheme.colorScheme.onSurface,
        fabContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        fabContentColor = MaterialTheme.colorScheme.onSecondaryContainer
    )

    HorizontalFloatingToolbar(
        expanded = expanded,
        modifier = modifier,
        colors = toolbarColors,
        content = {
            // Edit mode controls
            if (isEditMode) {
                // State for "More" dropdown menu
                var showMoreMenu by remember { mutableStateOf(false) }

                // Wrap in Row with IntrinsicSize.Min so VerticalDivider sizes correctly
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Delete (enabled when nodes selected)
                    IconButton(
                        onClick = onDeleteSelected,
                        enabled = hasSelection
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.workflow_editor_delete_node),
                            tint = if (hasSelection)
                                MaterialTheme.colorScheme.error
                            else
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        )
                    }

                    // Add node
                    IconButton(onClick = onAddNode) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.workflow_editor_add_node)
                        )
                    }

                    // More menu button
                    Box {
                        IconButton(onClick = { showMoreMenu = true }) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.workflow_editor_more)
                            )
                        }

                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false }
                        ) {
                            // Manual placement mode toggle
                            DropdownMenuItem(
                                text = {
                                    Text(stringResource(
                                        if (isManualPlacementEnabled) R.string.menu_disable_manual_placement
                                        else R.string.menu_enable_manual_placement
                                    ))
                                },
                                onClick = {
                                    onToggleManualPlacement()
                                    showMoreMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.GridView,
                                        contentDescription = null
                                    )
                                }
                            )

                            HorizontalDivider()

                            // Clone (enabled when nodes selected)
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.workflow_editor_duplicate_node)) },
                                onClick = {
                                    onDuplicateSelected()
                                    showMoreMenu = false
                                },
                                enabled = hasSelection,
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.ContentCopy,
                                        contentDescription = null,
                                        tint = if (hasSelection)
                                            MaterialTheme.colorScheme.onSurface
                                        else
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    )
                                }
                            )

                            // Bypass (enabled when nodes selected)
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.node_editor_bypass)) },
                                onClick = {
                                    onBypassSelected()
                                    showMoreMenu = false
                                },
                                enabled = hasSelection,
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.VisibilityOff,
                                        contentDescription = null,
                                        tint = if (hasSelection)
                                            MaterialTheme.colorScheme.onSurface
                                        else
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    )
                                }
                            )

                            HorizontalDivider()

                            // Group (enabled when 1+ items selected)
                            val canGroup = hasSelection && selectedCount >= 1
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.workflow_editor_group)) },
                                onClick = {
                                    onGroupSelected()
                                    showMoreMenu = false
                                },
                                enabled = canGroup,
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.GridView,
                                        contentDescription = null,
                                        tint = if (canGroup)
                                            MaterialTheme.colorScheme.onSurface
                                        else
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    )
                                }
                            )

                            // Ungroup (enabled when selected node is in a group)
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.workflow_editor_ungroup)) },
                                onClick = {
                                    onUngroupSelected()
                                    showMoreMenu = false
                                },
                                enabled = canUngroup,
                                leadingIcon = {
                                    Icon(
                                        Icons.Filled.ViewModule,
                                        contentDescription = null,
                                        tint = if (canUngroup)
                                            MaterialTheme.colorScheme.onSurface
                                        else
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    )
                                }
                            )

                            HorizontalDivider()

                            // Add note (always enabled)
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.workflow_editor_add_note)) },
                                onClick = {
                                    onAddNote()
                                    showMoreMenu = false
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.EditNote,
                                        contentDescription = null
                                    )
                                }
                            )

                            // Cleanup (hidden in manual placement mode)
                            if (!isManualPlacementEnabled) {
                                HorizontalDivider()

                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.workflow_editor_cleanup)) },
                                    onClick = {
                                        onCleanup()
                                        showMoreMenu = false
                                    },
                                    leadingIcon = {
                                        Icon(
                                            Icons.Default.AutoFixHigh,
                                            contentDescription = null
                                        )
                                    }
                                )
                            }
                        }
                    }

                    // Divider between node actions and workflow actions
                    VerticalDivider(
                        modifier = Modifier.fillMaxHeight(),
                        color = MaterialTheme.colorScheme.outlineVariant
                    )

                    // Cancel / Exit edit mode
                    IconButton(onClick = onExitEditMode) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.workflow_editor_exit_edit_mode),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }

                    // Done button
                    IconButton(onClick = onDone) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = stringResource(R.string.workflow_editor_done),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            } else {
                // Normal mode controls
                // Wrap in Row with IntrinsicSize.Min so VerticalDivider sizes correctly
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Zoom out (tonal button)
                    FilledTonalIconButton(onClick = onZoomOut) {
                        Icon(
                            Icons.Default.Remove,
                            contentDescription = stringResource(R.string.workflow_editor_zoom_out)
                        )
                    }

                    // Zoom percentage (tappable to reset to 100%)
                    Text(
                        text = stringResource(R.string.workflow_editor_zoom_percentage, (scale * 100).toInt()),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier
                            .clickable(
                                indication = null,
                                interactionSource = remember { MutableInteractionSource() },
                                onClick = onSetZoom100
                            )
                            .padding(horizontal = 4.dp)
                    )

                    // Zoom in (tonal button)
                    FilledTonalIconButton(onClick = onZoomIn) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = stringResource(R.string.workflow_editor_zoom_in)
                        )
                    }

                    // Fit to screen
                    IconButton(onClick = onResetZoom) {
                        Icon(
                            Icons.Default.FitScreen,
                            contentDescription = stringResource(R.string.workflow_editor_reset_zoom)
                        )
                    }

                    // Confirm mapping button (only in field mapping mode)
                    if (isFieldMappingMode) {
                        // Divider before confirm button
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )

                        IconButton(
                            onClick = onConfirmMapping,
                            enabled = canConfirmMapping
                        ) {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = stringResource(R.string.button_confirm),
                                tint = if (canConfirmMapping)
                                    MaterialTheme.colorScheme.primary
                                else
                                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            )
                        }
                    }

                    // Enter edit mode button (only when not in field mapping mode and not built-in)
                    if (!isFieldMappingMode && !viewingWorkflowIsBuiltIn) {
                        // Divider before Tune button
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )

                        IconButton(onClick = onEnterEditMode) {
                            Icon(
                                Icons.Default.Tune,
                                contentDescription = stringResource(R.string.workflow_editor_enter_edit_mode)
                            )
                        }
                    }
                }
            }
        }
    )
}
