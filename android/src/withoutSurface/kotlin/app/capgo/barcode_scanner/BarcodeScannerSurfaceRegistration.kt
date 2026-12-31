package app.capgo.barcode_scanner

import android.content.Context
import com.getcapacitor.Bridge
import com.getcapacitor.JSArray

internal class BarcodeScannerSurfaceRegistration {

    @Suppress("UNUSED_PARAMETER")
    fun register(context: Context, bridge: Bridge?, onBarcodeScanned: (String, JSArray) -> Unit) {
        // Built without Native Surface: set plugins.BarcodeScanner.nativeSurface to true and run cap sync to add it.
    }

    fun retryCameras() = Unit
}
