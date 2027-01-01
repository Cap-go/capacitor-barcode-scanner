package app.capgo.barcode_scanner

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.io.File

class BarcodeScanner(private val context: Context) {

    private var torchEnabled: Boolean = false
    private var torchCallback: CameraManager.TorchCallback? = null

    init {
        registerTorchCallback()
    }

    fun getPluginVersion(): String {
        return "9.2.0"
    }

    fun isSupported(): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }

    fun isTorchAvailable(): Boolean {
        return findTorchCameraId() != null
    }

    fun setTorch(enabled: Boolean) {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: throw IllegalStateException("CameraManager service is not available.")
        val cameraId = findTorchCameraId()
            ?: throw IllegalStateException("Camera torch is not available on this device.")
        cameraManager.setTorchMode(cameraId, enabled)
        torchEnabled = enabled
    }

    fun toggleTorch() {
        setTorch(!torchEnabled)
    }

    fun cleanup() {
        val callback = torchCallback ?: return
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        cameraManager?.unregisterTorchCallback(callback)
        torchCallback = null
    }

    fun scan(
        formats: List<String>?,
        autoZoom: Boolean,
        onSuccess: (JSArray) -> Unit,
        onCanceled: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        val optionsBuilder = GmsBarcodeScannerOptions.Builder()
        val mlkitFormats = mapFormatNames(formats)
        if (mlkitFormats.isNotEmpty()) {
            val first = mlkitFormats.first()
            val rest = mlkitFormats.drop(1).toIntArray()
            optionsBuilder.setBarcodeFormats(first, *rest)
        } else {
            optionsBuilder.setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
        }

        if (autoZoom) {
            optionsBuilder.enableAutoZoom()
        }

        val scanner = GmsBarcodeScanning.getClient(context, optionsBuilder.build())
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val barcodes = JSArray()
                barcodes.put(barcodeToJSObject(barcode))
                onSuccess(barcodes)
            }
            .addOnCanceledListener {
                onCanceled()
            }
            .addOnFailureListener { exception ->
                onError(exception)
            }
    }

    fun readBarcodesFromImage(
        path: String?,
        base64: String?,
        formats: List<String>?,
        onSuccess: (JSArray) -> Unit,
        onError: (Exception) -> Unit
    ) {
        val inputImage = try {
            createInputImage(path, base64)
        } catch (e: Exception) {
            onError(e)
            return
        }

        val optionsBuilder = BarcodeScannerOptions.Builder()
        val mlkitFormats = mapFormatNames(formats)
        if (mlkitFormats.isNotEmpty()) {
            val first = mlkitFormats.first()
            val rest = mlkitFormats.drop(1).toIntArray()
            optionsBuilder.setBarcodeFormats(first, *rest)
        } else {
            optionsBuilder.setBarcodeFormats(Barcode.FORMAT_ALL_FORMATS)
        }

        val scanner = BarcodeScanning.getClient(optionsBuilder.build())
        scanner.process(inputImage)
            .addOnSuccessListener { detectedBarcodes ->
                val resultArray = JSArray()
                for (barcode in detectedBarcodes) {
                    resultArray.put(barcodeToJSObject(barcode))
                }
                onSuccess(resultArray)
            }
            .addOnFailureListener { exception ->
                onError(exception)
            }
            .addOnCompleteListener {
                scanner.close()
            }
    }

    private fun createInputImage(path: String?, base64: String?): InputImage {
        if (!base64.isNullOrBlank()) {
            val trimmed = base64.trim()
            val payload = if (trimmed.startsWith("data:") && trimmed.contains(",")) {
                trimmed.substringAfter(",")
            } else {
                trimmed
            }
            val bytes = Base64.decode(payload, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IllegalArgumentException("Unable to decode base64 image data.")
            return InputImage.fromBitmap(bitmap, 0)
        }

        if (!path.isNullOrBlank()) {
            val trimmed = path.trim()
            val uri = when {
                trimmed.startsWith("content://") || trimmed.startsWith("file://") -> Uri.parse(trimmed)
                else -> Uri.fromFile(File(trimmed))
            }
            return InputImage.fromFilePath(context, uri)
        }

        throw IllegalArgumentException("Either 'path' or 'base64' must be provided.")
    }

    private fun registerTorchCallback() {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
        val torchCameraId = findTorchCameraId() ?: return
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == torchCameraId) {
                    torchEnabled = enabled
                }
            }
        }
        torchCallback = callback
        try {
            cameraManager.registerTorchCallback(callback, Handler(Looper.getMainLooper()))
        } catch (_: Exception) {
            torchCallback = null
        }
    }

    private fun findTorchCameraId(): String? {
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
        return try {
            var fallbackId: String? = null
            for (cameraId in cameraManager.cameraIdList) {
                val characteristics = cameraManager.getCameraCharacteristics(cameraId)
                val hasFlash = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (!hasFlash) continue
                val facing = characteristics.get(CameraCharacteristics.LENS_FACING)
                if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                    return cameraId
                }
                if (fallbackId == null) {
                    fallbackId = cameraId
                }
            }
            fallbackId
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        internal fun barcodeToJSObject(barcode: Barcode, mapping: CanvasMapping? = null): JSObject {
            val rawValue = barcode.rawValue ?: ""
            val displayValue = barcode.displayValue ?: rawValue
            val obj = JSObject().apply {
                put("rawValue", rawValue)
                put("displayValue", displayValue)
                put("format", mlkitFormatToName(barcode.format))
            }

            val cornerPoints = barcode.cornerPoints
            if (cornerPoints != null && cornerPoints.isNotEmpty()) {
                val cornersArray = JSArray()
                for (point in cornerPoints) {
                    val (x, y) = mapping?.map(point.x, point.y) ?: (point.x to point.y)
                    val pair = JSArray().apply {
                        put(x)
                        put(y)
                    }
                    cornersArray.put(pair)
                }
                obj.put("cornerPoints", cornersArray)
            }

            return obj
        }

        fun mapFormatNames(formatNames: List<String>?): List<Int> {
            if (formatNames.isNullOrEmpty()) {
                return emptyList()
            }
            return formatNames.mapNotNull { nameToMlkitFormat(it) }.distinct()
        }

        fun nameToMlkitFormat(name: String): Int? {
            return when (name) {
                "AZTEC" -> Barcode.FORMAT_AZTEC
                "CODABAR" -> Barcode.FORMAT_CODABAR
                "CODE_39" -> Barcode.FORMAT_CODE_39
                "CODE_93" -> Barcode.FORMAT_CODE_93
                "CODE_128" -> Barcode.FORMAT_CODE_128
                "DATA_MATRIX" -> Barcode.FORMAT_DATA_MATRIX
                "EAN_8" -> Barcode.FORMAT_EAN_8
                "EAN_13" -> Barcode.FORMAT_EAN_13
                "ITF" -> Barcode.FORMAT_ITF
                "PDF_417" -> Barcode.FORMAT_PDF417
                "QR_CODE" -> Barcode.FORMAT_QR_CODE
                "UPC_A" -> Barcode.FORMAT_UPC_A
                "UPC_E" -> Barcode.FORMAT_UPC_E
                else -> null
            }
        }

        fun mlkitFormatToName(format: Int): String {
            return when (format) {
                Barcode.FORMAT_AZTEC -> "AZTEC"
                Barcode.FORMAT_CODABAR -> "CODABAR"
                Barcode.FORMAT_CODE_39 -> "CODE_39"
                Barcode.FORMAT_CODE_93 -> "CODE_93"
                Barcode.FORMAT_CODE_128 -> "CODE_128"
                Barcode.FORMAT_DATA_MATRIX -> "DATA_MATRIX"
                Barcode.FORMAT_EAN_8 -> "EAN_8"
                Barcode.FORMAT_EAN_13 -> "EAN_13"
                Barcode.FORMAT_ITF -> "ITF"
                Barcode.FORMAT_PDF417 -> "PDF_417"
                Barcode.FORMAT_QR_CODE -> "QR_CODE"
                Barcode.FORMAT_UPC_A -> "UPC_A"
                Barcode.FORMAT_UPC_E -> "UPC_E"
                else -> "QR_CODE"
            }
        }
    }
}
