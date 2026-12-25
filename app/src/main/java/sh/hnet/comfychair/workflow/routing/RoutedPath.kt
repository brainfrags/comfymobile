package sh.hnet.comfychair.workflow.routing

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Path

/**
 * Result of a routing computation.
 * Contains the Path for drawing.
 */
@Immutable
data class RoutedPath(
    /**
     * The computed path ready for drawing.
     */
    val path: Path
)
