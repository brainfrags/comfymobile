package sh.hnet.comfychair.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import sh.hnet.comfychair.viewmodel.MaskPathData

/**
 * A read-only composable that displays a source image with mask overlay.
 * This is used for previewing the combined source image and mask without allowing editing.
 * The image is scaled to fill the container (center crop) and clipped to bounds.
 *
 * @param sourceImage The source image to display
 * @param maskPaths List of paths that make up the current mask (in image coordinates)
 * @param modifier Modifier for the canvas
 */
@Composable
fun MaskPreview(
    sourceImage: Bitmap?,
    maskPaths: List<MaskPathData>,
    modifier: Modifier = Modifier
) {
    // Calculate image rect for centerCrop scaling (fills the canvas, may crop image)
    fun calculateImageRect(canvasWidth: Int, canvasHeight: Int, imageWidth: Int, imageHeight: Int): Rect =
        calculateMaskImageRect(canvasWidth, canvasHeight, imageWidth, imageHeight, ImageScaleMode.CENTER_CROP)

    Canvas(
        modifier = modifier
            .clipToBounds()
    ) {
        val imgRect = sourceImage?.let { img ->
            calculateImageRect(size.width.toInt(), size.height.toInt(), img.width, img.height)
        } ?: Rect.Zero

        // Draw source image
        sourceImage?.let { img ->
            drawImage(
                image = img.asImageBitmap(),
                dstOffset = IntOffset(imgRect.left.toInt(), imgRect.top.toInt()),
                dstSize = IntSize(imgRect.width.toInt(), imgRect.height.toInt())
            )
        }

        // Draw mask paths using native canvas for proper transformation
        if (sourceImage != null && imgRect.width > 0 && imgRect.height > 0) {
            val maskPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.argb(180, 255, 0, 0) // Semi-transparent red
                style = android.graphics.Paint.Style.STROKE
                strokeJoin = android.graphics.Paint.Join.ROUND
                strokeCap = android.graphics.Paint.Cap.ROUND
                isAntiAlias = true
            }

            // Paint for erasing (cuts through the layer)
            val clearPaint = android.graphics.Paint().apply {
                color = android.graphics.Color.TRANSPARENT
                style = android.graphics.Paint.Style.STROKE
                strokeJoin = android.graphics.Paint.Join.ROUND
                strokeCap = android.graphics.Paint.Cap.ROUND
                isAntiAlias = true
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
            }

            // Save layer for the mask overlay - this allows CLEAR mode to work
            val layerBounds = android.graphics.RectF(0f, 0f, size.width, size.height)
            drawContext.canvas.nativeCanvas.saveLayer(layerBounds, null)

            // Clip to canvas bounds
            drawContext.canvas.nativeCanvas.clipRect(0f, 0f, size.width, size.height)

            // Transform to image coordinates
            drawContext.canvas.nativeCanvas.translate(imgRect.left, imgRect.top)
            drawContext.canvas.nativeCanvas.scale(
                imgRect.width / sourceImage.width,
                imgRect.height / sourceImage.height
            )

            // Draw all paths in order - this allows paint after erase to work correctly
            maskPaths.forEach { pathData ->
                if (pathData.isEraser) {
                    clearPaint.strokeWidth = pathData.brushSize
                    drawContext.canvas.nativeCanvas.drawPath(pathData.path, clearPaint)
                } else {
                    maskPaint.strokeWidth = pathData.brushSize
                    drawContext.canvas.nativeCanvas.drawPath(pathData.path, maskPaint)
                }
            }

            drawContext.canvas.nativeCanvas.restore()
        }
    }
}
