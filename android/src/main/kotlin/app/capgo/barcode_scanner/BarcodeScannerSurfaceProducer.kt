package app.capgo.barcode_scanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.ImageFormat
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import app.capgo.nativesurface.core.NativeSurfaceConfig
import app.capgo.nativesurface.core.NativeSurfaceProducer
import com.getcapacitor.JSArray
import com.google.mlkit.vision.barcode.BarcodeScanner as MlkitBarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Mode A GPU-to-Canvas live barcode scanner producer (`barcode-scanner`) for Android.
 *
 * Streams live Camera2 frames directly into the hardware MediaCodec input Surface with zero CPU
 * copy while running throttled Google ML Kit barcode detection on an ImageReader YUV_420_888
 * analysis stream and invoking `onBarcodeScanned`.
 */
class BarcodeScannerSurfaceProducer(
    private val context: Context,
    private val onBarcodeScanned: (surfaceId: String, barcodes: JSArray) -> Unit
) : NativeSurfaceProducer {

    override val producerType: String = "barcode-scanner"

    private val running = AtomicBoolean(false)
    private val scanningPaused = AtomicBoolean(false)
    private val processingFrame = AtomicBoolean(false)

    @Volatile private var activeConfig: NativeSurfaceConfig? = null
    @Volatile private var activeSurface: Surface? = null
    @Volatile private var frameSubmittedCallback: (() -> Unit)? = null
    @Volatile private var lensFacing: String = "back"
    @Volatile private var torchEnabled: Boolean = false
    @Volatile private var zoomRatio: Float = 1.0f
    @Volatile private var scanIntervalMs: Long = 150L
    @Volatile private var lastScanTimeMs: Long = 0L
    @Volatile private var sensorOrientation: Int = 90
    @Volatile private var maxZoomRatio: Float = 1.0f
    @Volatile private var activeArraySize: Rect? = null
    @Volatile private var hasFlash: Boolean = false
    @Volatile private var continuousAfSupported: Boolean = false

    private var cameraThread: HandlerThread? = null
    private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var mlkitScanner: MlkitBarcodeScanner? = null
    private var fallbackThread: Thread? = null

    override fun start(config: NativeSurfaceConfig, inputSurface: Surface, onFrameSubmitted: () -> Unit) {
        stop()

        activeConfig = config
        activeSurface = inputSurface
        frameSubmittedCallback = onFrameSubmitted

        lensFacing = parseLensFacing(config.options["lensFacing"] ?: config.options["position"])
        torchEnabled = parseBool(config.options["torch"]) ?: false
        zoomRatio = (config.options["zoom"]?.toFloatOrNull() ?: 1.0f).coerceAtLeast(1.0f)
        scanIntervalMs = (
            config.options["scanIntervalMs"]?.toLongOrNull()
                ?: config.options["throttleMs"]?.toLongOrNull()
                ?: 150L
            ).coerceAtLeast(50L)
        scanningPaused.set(parseBool(config.options["paused"]) ?: false)
        processingFrame.set(false)
        lastScanTimeMs = 0L
        running.set(true)

        val formats = parseFormats(config.options["formats"])
        mlkitScanner = buildMlkitScanner(formats)

        val thread = HandlerThread("CapgoBarcodeScanner-Camera").apply { start() }
        val handler = Handler(thread.looper)
        cameraThread = thread
        cameraHandler = handler

        handler.post {
            openCameraOrFallback()
        }
    }

    override fun stop() {
        running.set(false)
        stopFallbackFeed()

        val handler = cameraHandler
        if (handler != null) {
            val latch = CountDownLatch(1)
            val posted = handler.post {
                try {
                    closeCameraResources()
                } finally {
                    latch.countDown()
                }
            }
            if (posted) {
                try {
                    latch.await(1500, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        } else {
            closeCameraResources()
        }

        try {
            cameraThread?.quitSafely()
            cameraThread?.join(500)
        } catch (_: Throwable) {
            // Best-effort thread cleanup.
        }
        cameraThread = null
        cameraHandler = null

        try {
            mlkitScanner?.close()
        } catch (_: Throwable) {
            // Best-effort ML Kit cleanup.
        }
        mlkitScanner = null
        activeSurface = null
        activeConfig = null
        frameSubmittedCallback = null
        processingFrame.set(false)
    }

    override fun handleCommand(command: String, payload: Map<String, String>): Map<String, Any>? {
        val result: Map<String, Any>? = when (command) {
            "flip", "switchCamera" -> {
                val requested = payload["lensFacing"] ?: payload["position"]
                val nextLens = if (!requested.isNullOrBlank()) {
                    parseLensFacing(requested)
                } else if (lensFacing == "front") {
                    "back"
                } else {
                    "front"
                }
                lensFacing = nextLens
                if (nextLens == "front") {
                    torchEnabled = false
                }
                zoomRatio = 1.0f
                cameraHandler?.post {
                    if (running.get()) {
                        stopFallbackFeed()
                        closeCameraResources()
                        openCameraOrFallback()
                    }
                }
                mapOf<String, Any>("lensFacing" to nextLens, "position" to nextLens)
            }
            "setTorch" -> {
                val nextTorch = parseBool(payload["enabled"]) ?: !torchEnabled
                torchEnabled = nextTorch
                cameraHandler?.post {
                    if (running.get()) {
                        applyRepeatingRequest()
                    }
                }
                mapOf<String, Any>("enabled" to nextTorch)
            }
            "setZoom" -> {
                val requestedZoom = (
                    payload["zoom"]?.toFloatOrNull()
                        ?: payload["factor"]?.toFloatOrNull()
                        ?: 1.0f
                    ).coerceIn(1.0f, maxZoomRatio.coerceAtLeast(1.0f))
                zoomRatio = requestedZoom
                cameraHandler?.post {
                    if (running.get()) {
                        applyRepeatingRequest()
                    }
                }
                mapOf<String, Any>("zoom" to requestedZoom.toDouble())
            }
            "pauseScanning" -> {
                scanningPaused.set(true)
                mapOf<String, Any>("paused" to true)
            }
            "resumeScanning" -> {
                scanningPaused.set(false)
                mapOf<String, Any>("paused" to false)
            }
            "setFormats" -> {
                val formats = parseFormats(payload["formats"])
                cameraHandler?.post {
                    if (running.get()) {
                        val oldScanner = mlkitScanner
                        mlkitScanner = buildMlkitScanner(formats)
                        try {
                            oldScanner?.close()
                        } catch (_: Throwable) {
                            // Ignore cleanup error on replaced scanner.
                        }
                    }
                }
                mapOf<String, Any>("formats" to (formats ?: emptyList<String>()))
            }
            else -> null
        }
        return result
    }

    @SuppressLint("MissingPermission")
    private fun openCameraOrFallback() {
        val config = activeConfig ?: return
        val surface = activeSurface ?: return
        if (!running.get() || !surface.isValid) return

        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            startFallbackFeed(config, surface)
            return
        }

        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cameraManager == null) {
            startFallbackFeed(config, surface)
            return
        }

        val cameraId = selectCameraId(cameraManager, lensFacing)
        if (cameraId == null) {
            startFallbackFeed(config, surface)
            return
        }

        try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            readCameraCharacteristics(characteristics)
            val analysisSize = chooseAnalysisSize(characteristics, config.alignedWidth, config.alignedHeight)
            val reader = ImageReader.newInstance(
                analysisSize.width,
                analysisSize.height,
                ImageFormat.YUV_420_888,
                2
            )
            reader.setOnImageAvailableListener({ r -> processAvailableImage(r) }, cameraHandler)
            imageReader = reader

            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!running.get()) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createCaptureSession(camera, surface, reader.surface)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (cameraDevice === camera) {
                            cameraDevice = null
                        }
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (cameraDevice === camera) {
                            cameraDevice = null
                        }
                        if (running.get()) {
                            startFallbackFeed(config, surface)
                        }
                    }
                },
                cameraHandler
            )
        } catch (_: Throwable) {
            closeCameraResources()
            if (running.get()) {
                startFallbackFeed(config, surface)
            }
        }
    }

    private fun createCaptureSession(
        camera: CameraDevice,
        encoderSurface: Surface,
        analysisSurface: Surface
    ) {
        val handler = cameraHandler ?: return
        if (!running.get() || !encoderSurface.isValid) return

        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!running.get()) {
                    session.close()
                    return
                }
                captureSession = session
                applyRepeatingRequest()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                val config = activeConfig
                if (running.get() && config != null) {
                    startFallbackFeed(config, encoderSurface)
                }
            }
        }

        try {
            val targets = listOf(encoderSurface, analysisSurface)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val outputs = targets.map { OutputConfiguration(it) }
                val sessionConfig = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    outputs,
                    { command -> handler.post(command) },
                    stateCallback
                )
                camera.createCaptureSession(sessionConfig)
            } else {
                @Suppress("DEPRECATION")
                camera.createCaptureSession(targets, stateCallback, handler)
            }
        } catch (_: Throwable) {
            val config = activeConfig
            if (running.get() && config != null) {
                startFallbackFeed(config, encoderSurface)
            }
        }
    }

    private fun applyRepeatingRequest() {
        val camera = cameraDevice ?: return
        val session = captureSession ?: return
        val encoderSurface = activeSurface ?: return
        val analysisSurface = imageReader?.surface ?: return
        if (!running.get() || !encoderSurface.isValid) return

        try {
            val builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(encoderSurface)
                addTarget(analysisSurface)

                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                if (continuousAfSupported) {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                }

                if (hasFlash && torchEnabled) {
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                } else {
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF)
                }

                applyZoomToRequest(this)
            }

            session.setRepeatingRequest(
                builder.build(),
                object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(
                        session: CameraCaptureSession,
                        request: CaptureRequest,
                        result: TotalCaptureResult
                    ) {
                        frameSubmittedCallback?.invoke()
                    }
                },
                cameraHandler
            )
        } catch (_: Throwable) {
            // Best-effort repeating request update.
        }
    }

    private fun applyZoomToRequest(builder: CaptureRequest.Builder) {
        val clampedZoom = zoomRatio.coerceIn(1.0f, maxZoomRatio.coerceAtLeast(1.0f))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.set(CaptureRequest.CONTROL_ZOOM_RATIO, clampedZoom)
            return
        }
        val sensorRect = activeArraySize ?: return
        if (clampedZoom <= 1.0f) {
            builder.set(CaptureRequest.SCALER_CROP_REGION, sensorRect)
            return
        }
        val cropWidth = (sensorRect.width() / clampedZoom).roundToInt().coerceAtLeast(1)
        val cropHeight = (sensorRect.height() / clampedZoom).roundToInt().coerceAtLeast(1)
        val left = (sensorRect.width() - cropWidth) / 2
        val top = (sensorRect.height() - cropHeight) / 2
        builder.set(
            CaptureRequest.SCALER_CROP_REGION,
            Rect(left, top, left + cropWidth, top + cropHeight)
        )
    }

    private fun processAvailableImage(reader: ImageReader) {
        val image = try {
            reader.acquireLatestImage()
        } catch (_: Throwable) {
            null
        } ?: return

        val config = activeConfig
        val scanner = mlkitScanner
        if (!running.get() || scanningPaused.get() || config == null || scanner == null) {
            image.close()
            return
        }

        val nowMs = SystemClock.elapsedRealtime()
        if (nowMs - lastScanTimeMs < scanIntervalMs || !processingFrame.compareAndSet(false, true)) {
            image.close()
            return
        }
        lastScanTimeMs = nowMs

        val inputImage = try {
            InputImage.fromMediaImage(image, sensorOrientation)
        } catch (_: Throwable) {
            image.close()
            processingFrame.set(false)
            return
        }

        val surfaceId = config.surfaceId
        scanner.process(inputImage)
            .addOnSuccessListener { detected ->
                if (detected.isNotEmpty() && running.get() && !scanningPaused.get()) {
                    val resultArray = JSArray()
                    for (barcode in detected) {
                        resultArray.put(BarcodeScanner.barcodeToJSObject(barcode))
                    }
                    onBarcodeScanned(surfaceId, resultArray)
                }
            }
            .addOnCompleteListener {
                image.close()
                processingFrame.set(false)
            }
    }

    private fun readCameraCharacteristics(characteristics: CameraCharacteristics) {
        sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        activeArraySize = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

        val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
        continuousAfSupported = afModes?.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true

        maxZoomRatio = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.upper ?: 1.0f
        } else {
            characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1.0f
        }.coerceAtLeast(1.0f).coerceAtMost(10.0f)
    }

    private fun selectCameraId(cameraManager: CameraManager, preferredFacing: String): String? {
        val targetFacing = if (preferredFacing == "front") {
            CameraCharacteristics.LENS_FACING_FRONT
        } else {
            CameraCharacteristics.LENS_FACING_BACK
        }
        var fallbackId: String? = null
        return try {
            for (id in cameraManager.cameraIdList) {
                val characteristics = cameraManager.getCameraCharacteristics(id)
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == targetFacing) {
                    return id
                }
                if (fallbackId == null) {
                    fallbackId = id
                }
            }
            fallbackId
        } catch (_: Throwable) {
            null
        }
    }

    private fun chooseAnalysisSize(
        characteristics: CameraCharacteristics,
        targetWidth: Int,
        targetHeight: Int
    ): Size {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val choices = map?.getOutputSizes(ImageFormat.YUV_420_888)
        if (choices.isNullOrEmpty()) {
            return Size(targetWidth.coerceAtMost(1280), targetHeight.coerceAtMost(720))
        }
        val cappedWidth = targetWidth.coerceAtMost(1280)
        val cappedHeight = targetHeight.coerceAtMost(720)
        val targetArea = cappedWidth * cappedHeight
        return choices
            .filter { it.width <= 1280 && it.height <= 960 }
            .minByOrNull { abs(it.width * it.height - targetArea) }
            ?: choices.minByOrNull { it.width * it.height }
            ?: Size(640, 480)
    }

    private fun closeCameraResources() {
        try {
            captureSession?.stopRepeating()
        } catch (_: Throwable) {
            // Ignore errors during teardown.
        }
        try {
            captureSession?.close()
        } catch (_: Throwable) {
            // Ignore errors during teardown.
        }
        captureSession = null

        try {
            cameraDevice?.close()
        } catch (_: Throwable) {
            // Ignore errors during teardown.
        }
        cameraDevice = null

        try {
            imageReader?.close()
        } catch (_: Throwable) {
            // Ignore errors during teardown.
        }
        imageReader = null
    }

    private fun startFallbackFeed(config: NativeSurfaceConfig, surface: Surface) {
        stopFallbackFeed()
        val intervalMs = (1000L / config.fps.coerceIn(1, 60)).coerceAtLeast(16L)
        val colors = intArrayOf(
            Color.rgb(235, 235, 235),
            Color.rgb(235, 235, 16),
            Color.rgb(16, 235, 235),
            Color.rgb(16, 235, 16),
            Color.rgb(235, 16, 235),
            Color.rgb(235, 16, 16),
            Color.rgb(16, 16, 235)
        )
        val thread = Thread({
            val barPaint = Paint()
            val scanPaint = Paint().apply {
                color = Color.rgb(72, 255, 128)
                strokeWidth = 6f
            }
            var frameIndex = 0
            while (running.get() && surface.isValid) {
                val canvas = try {
                    surface.lockHardwareCanvas()
                } catch (_: Throwable) {
                    try {
                        surface.lockCanvas(null)
                    } catch (_: Throwable) {
                        break
                    }
                }
                try {
                    val width = config.alignedWidth.toFloat()
                    val height = config.alignedHeight.toFloat()
                    val barWidth = width / colors.size
                    for (index in colors.indices) {
                        barPaint.color = colors[index]
                        canvas.drawRect(index * barWidth, 0f, (index + 1) * barWidth, height, barPaint)
                    }
                    val scanY = ((frameIndex * 5) % config.alignedHeight.coerceAtLeast(1)).toFloat()
                    canvas.drawLine(0f, scanY, width, scanY, scanPaint)
                    frameIndex++
                } finally {
                    try {
                        surface.unlockCanvasAndPost(canvas)
                        frameSubmittedCallback?.invoke()
                    } catch (_: Throwable) {
                        // Surface released during stop.
                    }
                }
                try {
                    Thread.sleep(intervalMs)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "CapgoBarcodeScanner-Fallback").apply {
            isDaemon = true
            start()
        }
        fallbackThread = thread
    }

    private fun stopFallbackFeed() {
        val thread = fallbackThread ?: return
        fallbackThread = null
        try {
            thread.interrupt()
            thread.join(400)
        } catch (_: Throwable) {
            // Best-effort cleanup.
        }
    }

    private fun buildMlkitScanner(formats: List<String>?): MlkitBarcodeScanner {
        val optionsBuilder = BarcodeScannerOptions.Builder()
        val mlkitFormats = BarcodeScanner.mapFormatNames(formats)
        if (mlkitFormats.isNotEmpty()) {
            val first = mlkitFormats.first()
            val rest = mlkitFormats.drop(1).toIntArray()
            optionsBuilder.setBarcodeFormats(first, *rest)
        } else {
            optionsBuilder.setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
        }
        return BarcodeScanning.getClient(optionsBuilder.build())
    }

    companion object {
        internal fun parseFormats(raw: String?): List<String>? {
            if (raw.isNullOrBlank()) return null
            val parts = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            return if (parts.isEmpty()) null else parts
        }

        internal fun parseLensFacing(raw: String?): String {
            return if (raw?.trim()?.lowercase() == "front") "front" else "back"
        }

        internal fun parseBool(raw: String?): Boolean? {
            return when (raw?.trim()?.lowercase()) {
                "true", "1", "yes" -> true
                "false", "0", "no" -> false
                else -> null
            }
        }
    }
}
