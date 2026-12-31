package app.capgo.barcode_scanner

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import app.capgo.nativesurface.core.NativeSurfaceManager
import app.capgo.nativesurface.core.NativeSurfaceRegistry
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import com.getcapacitor.annotation.Permission
import com.getcapacitor.annotation.PermissionCallback
import java.util.WeakHashMap

@CapacitorPlugin(
    name = "BarcodeScanner",
    permissions = [
        Permission(
            alias = "camera",
            strings = [Manifest.permission.CAMERA]
        )
    ]
)
class BarcodeScannerPlugin : Plugin() {

    private val producers = WeakHashMap<BarcodeScannerSurfaceProducer, Unit>()
    private lateinit var implementation: BarcodeScanner

    override fun load() {
        implementation = BarcodeScanner(context)
        NativeSurfaceManager.setApplicationContext(context.applicationContext)
        NativeSurfaceRegistry.registerProducer("barcode-scanner") {
            BarcodeScannerSurfaceProducer(
                context = context.applicationContext,
                onBarcodeScanned = { surfaceId, barcodes ->
                    notifyBarcodeScanned(surfaceId, barcodes)
                }
            ).also { synchronized(producers) { producers[it] = Unit } }
        }
    }

    override fun handleOnResume() {
        super.handleOnResume()
        synchronized(producers) { producers.keys.toList() }.forEach { it.retryCameraIfNeeded() }
    }

    private fun notifyBarcodeScanned(surfaceId: String, barcodes: JSArray) {
        if (barcodes.length() == 0) return
        val payload = JSObject().apply {
            put("surfaceId", surfaceId)
            put("barcode", barcodes.opt(0))
            put("barcodes", barcodes)
        }
        notifyListeners("barcodeScanned", payload)
    }

    override fun handleOnDestroy() {
        if (::implementation.isInitialized) {
            implementation.cleanup()
        }
        super.handleOnDestroy()
    }

    @PluginMethod
    fun scan(call: PluginCall) {
        val formats = parseFormats(call)
        val autoZoom = call.getBoolean("autoZoom") ?: true

        implementation.scan(
            formats = formats,
            autoZoom = autoZoom,
            onSuccess = { barcodes ->
                val ret = JSObject().apply {
                    put("barcodes", barcodes)
                }
                call.resolve(ret)
            },
            onCanceled = {
                call.reject("Scanning canceled.")
            },
            onError = { exception ->
                call.reject(exception.localizedMessage ?: "Failed to scan barcode.", exception)
            }
        )
    }

    @PluginMethod
    fun readBarcodesFromImage(call: PluginCall) {
        val path = call.getString("path")
        val base64 = call.getString("base64")
        val formats = parseFormats(call)

        implementation.readBarcodesFromImage(
            path = path,
            base64 = base64,
            formats = formats,
            onSuccess = { barcodes ->
                val ret = JSObject().apply {
                    put("barcodes", barcodes)
                }
                call.resolve(ret)
            },
            onError = { exception ->
                call.reject(exception.localizedMessage ?: "Failed to read barcodes from image.", exception)
            }
        )
    }

    @PluginMethod
    fun isSupported(call: PluginCall) {
        val ret = JSObject().apply {
            put("supported", implementation.isSupported())
        }
        call.resolve(ret)
    }

    @PluginMethod
    fun isTorchAvailable(call: PluginCall) {
        val ret = JSObject().apply {
            put("available", implementation.isTorchAvailable())
        }
        call.resolve(ret)
    }

    @PluginMethod
    fun enableTorch(call: PluginCall) {
        try {
            implementation.setTorch(true)
            call.resolve()
        } catch (exception: Exception) {
            call.reject(exception.localizedMessage ?: "Failed to enable torch.", exception)
        }
    }

    @PluginMethod
    fun disableTorch(call: PluginCall) {
        try {
            implementation.setTorch(false)
            call.resolve()
        } catch (exception: Exception) {
            call.reject(exception.localizedMessage ?: "Failed to disable torch.", exception)
        }
    }

    @PluginMethod
    fun toggleTorch(call: PluginCall) {
        try {
            implementation.toggleTorch()
            call.resolve()
        } catch (exception: Exception) {
            call.reject(exception.localizedMessage ?: "Failed to toggle torch.", exception)
        }
    }

    @PluginMethod
    override fun checkPermissions(call: PluginCall) {
        super.checkPermissions(call)
    }

    @PluginMethod
    override fun requestPermissions(call: PluginCall) {
        requestPermissionForAlias("camera", call, "cameraPermissionCallback")
    }

    @PermissionCallback
    private fun cameraPermissionCallback(call: PluginCall) {
        super.checkPermissions(call)
    }

    @PluginMethod
    fun openSettings(call: PluginCall) {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            call.resolve()
        } catch (exception: Exception) {
            call.reject(exception.localizedMessage ?: "Unable to open application settings.", exception)
        }
    }

    @PluginMethod
    fun getPluginVersion(call: PluginCall) {
        val ret = JSObject().apply {
            put("version", implementation.getPluginVersion())
        }
        call.resolve(ret)
    }

    private fun parseFormats(call: PluginCall): List<String>? {
        val formatsArray = call.getArray("formats") ?: return null
        val list = mutableListOf<String>()
        for (i in 0 until formatsArray.length()) {
            val value = formatsArray.optString(i)
            if (value.isNotBlank()) {
                list.add(value)
            }
        }
        return list
    }
}
