package app.capgo.barcode_scanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.graphics.Rect
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.view.Display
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
 * Rotates and scales live Camera2 frames on the GPU into the hardware MediaCodec input Surface with zero CPU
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
    private val readerLock = Any()
    private val busyReaders = mutableSetOf<ImageReader>()
    private val presentationClock = PresentationClock()
    private var preview: CameraPreview? = null
    private var previewSurface: Surface? = null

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
    @Volatile private var cameraHandler: Handler? = null
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    @Volatile private var imageReader: ImageReader? = null
    @Volatile private var mlkitScanner: MlkitBarcodeScanner? = null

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
                    ).coerceAtLeast(1.0f)
                // Return the request. The selected camera clamps it when building the repeating request.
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

    internal fun retryCameraIfNeeded() {
        val handler = cameraHandler ?: return
        handler.post {
            // A reader exists throughout setup and capture. Only retry a failed open.
            if (running.get() && handler === cameraHandler && imageReader == null) {
                closeCameraResources()
                openCameraOrFallback()
            }
        }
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
            val handler = cameraHandler ?: return
            val map = requireNotNull(characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP))
            val target = Size(config.alignedWidth, config.alignedHeight)
            // Equal stream sizes give both outputs the same sensor crop.
            val yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888).toSet()
            val previewSize = chooseSize(map.getOutputSizes(SurfaceTexture::class.java).filter { it in yuvSizes }, target)
            val front = characteristics.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT
            val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            val reader = ImageReader.newInstance(
                previewSize.width,
                previewSize.height,
                ImageFormat.YUV_420_888,
                2
            )
            imageReader = reader
            fun displayRotation() = display?.rotation ?: Surface.ROTATION_0
            reader.setOnImageAvailableListener({ r -> processAvailableImage(r, front, displayRotation()) }, handler)

            // Each open owns a unique reader, including while openCamera is still pending.
            fun current() = running.get() && imageReader === reader
            fun fail() {
                if (!current()) return
                closeCameraResources()
                if (running.get()) startFallbackFeed(config, surface)
            }
            val bridge = CameraPreview(presentationClock)
            preview = bridge
            val output = bridge.connect(surface, previewSize, target, handler, sensorOrientation, config.fps, ::displayRotation, {
                if (current()) frameSubmittedCallback?.invoke()
            }, ::fail)
            previewSurface = output

            cameraManager.openCamera(
                cameraId,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (!current()) {
                            camera.close()
                            return
                        }
                        cameraDevice = camera
                        createCaptureSession(camera, output, reader.surface, ::fail)
                    }

                    override fun onDisconnected(camera: CameraDevice) = lost(camera)

                    override fun onError(camera: CameraDevice, error: Int) = lost(camera)

                    private fun lost(camera: CameraDevice) {
                        if (current() && (cameraDevice == null || cameraDevice === camera)) {
                            if (cameraDevice == null) camera.close()
                            fail()
                        } else {
                            camera.close()
                        }
                    }
                },
                handler
            )
        } catch (_: Throwable) {
            closeCameraResources()
            if (running.get()) startFallbackFeed(config, surface)
        }
    }

    private fun createCaptureSession(
        camera: CameraDevice,
        encoderSurface: Surface,
        analysisSurface: Surface,
        fail: () -> Unit
    ) {
        val handler = cameraHandler ?: return
        if (!running.get() || !encoderSurface.isValid) return

        val stateCallback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                if (!running.get() || cameraDevice !== camera) {
                    session.close()
                    return
                }
                captureSession = session
                applyRepeatingRequest()
            }

            override fun onConfigureFailed(session: CameraCaptureSession) {
                session.close()
                fail()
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
            fail()
        }
    }

    private fun applyRepeatingRequest() {
        val camera = cameraDevice ?: return
        val session = captureSession ?: return
        val encoderSurface = previewSurface ?: return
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

            session.setRepeatingRequest(builder.build(), null, cameraHandler)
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

    private fun processAvailableImage(reader: ImageReader, front: Boolean, displayRotation: Int) {
        if (reader !== imageReader || !running.get()) return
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
        if (nowMs - lastScanTimeMs < scanIntervalMs || !synchronized(readerLock) { busyReaders.add(reader) }) {
            image.close()
            return
        }
        lastScanTimeMs = nowMs

        fun releaseFrame() {
            image.close()
            synchronized(readerLock) {
                busyReaders.remove(reader)
                if (reader !== imageReader) reader.close()
            }
        }

        val mapping = CanvasMapping(
            image.width, image.height, config.alignedWidth, config.alignedHeight,
            sensorOrientation, displayRotation, front
        )
        val task = try {
            scanner.process(InputImage.fromMediaImage(image, mapping.rotation))
        } catch (_: RuntimeException) {
            releaseFrame()
            return
        }
        task.addOnCompleteListener {
            releaseFrame()
            if (!it.isSuccessful || reader !== imageReader || scanner !== mlkitScanner ||
                !running.get() || scanningPaused.get() || it.result.isEmpty()) return@addOnCompleteListener
            val results = JSArray()
            for (barcode in it.result) results.put(BarcodeScanner.barcodeToJSObject(barcode, mapping))
            onBarcodeScanned(config.surfaceId, results)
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

    private fun chooseSize(choices: List<Size>, target: Size): Size {
        require(choices.isNotEmpty())
        val targetArea = target.width * target.height
        return choices.filter { it.width <= 1280 && it.height <= 960 }
            .minByOrNull { abs(it.width * it.height - targetArea) }
            ?: choices.minBy { it.width * it.height }
    }

    private fun closeCameraResources() {
        synchronized(readerLock) {
            imageReader?.let { reader ->
                reader.setOnImageAvailableListener(null, null)
                imageReader = null
                // The completion callback owns the last reference while ML Kit reads this frame.
                if (reader !in busyReaders) reader.close()
            }
        }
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

        preview?.close()
        preview = null
        previewSurface = null
    }

    private fun startFallbackFeed(config: NativeSurfaceConfig, surface: Surface) {
        val handler = cameraHandler ?: return
        val bridge = CameraPreview(presentationClock)
        preview = bridge
        // Both feeds own EGL on the same handler. Closing the previous window disconnects
        // its BufferQueue producer before the next feed opens the encoder surface.
        val intervalMs = 1000L / config.fps.coerceIn(1, 60)
        val width = config.alignedWidth
        val height = config.alignedHeight
        var scanY = 0
        fun draw() {
            if (!running.get() || preview !== bridge || !surface.isValid) return
            try {
                bridge.drawPattern(width, height, scanY)
                frameSubmittedCallback?.invoke()
                scanY = (scanY + 5) % height
                handler.postDelayed(::draw, intervalMs)
            } catch (_: RuntimeException) {
                closeCameraResources()
            }
        }
        try {
            bridge.initializeEgl(surface)
            draw()
        } catch (_: RuntimeException) {
            closeCameraResources()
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
