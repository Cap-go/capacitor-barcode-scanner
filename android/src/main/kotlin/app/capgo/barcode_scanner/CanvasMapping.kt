package app.capgo.barcode_scanner

/** ML Kit returns points in the rotated, unmirrored image. Match the preview's aspect-fill crop. */
internal class CanvasMapping(
    width: Int,
    height: Int,
    private val canvasWidth: Int,
    private val canvasHeight: Int,
    sensorOrientation: Int,
    displayRotation: Int,
    private val front: Boolean
) {
    // Moving the preview's horizontal reflection past its display rotation reverses that rotation.
    private val angle = previewRotation(displayRotation)
    val rotation = (sensorOrientation + (if (front) -angle else angle) + 360) % 360
    private val rotatedWidth = if (rotation % 180 == 0) width else height
    private val rotatedHeight = if (rotation % 180 == 0) height else width
    private val scale = maxOf(canvasWidth.toDouble() / rotatedWidth, canvasHeight.toDouble() / rotatedHeight)

    fun map(x: Int, y: Int): Pair<Double, Double> {
        val centeredX = x - rotatedWidth / 2.0
        val centeredY = y - rotatedHeight / 2.0
        val canvasX = canvasWidth / 2.0 + (if (front) -centeredX else centeredX) * scale
        return canvasX to (canvasHeight / 2.0 + centeredY * scale)
    }
}
