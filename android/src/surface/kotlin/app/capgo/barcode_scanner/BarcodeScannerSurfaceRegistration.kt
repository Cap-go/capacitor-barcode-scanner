package app.capgo.barcode_scanner

import android.content.Context
import app.capgo.nativesurface.core.NativeSurfaceManager
import app.capgo.nativesurface.core.NativeSurfaceRegistry
import app.capgo.nativesurface.plugin.CapacitorNativeSurfacePlugin
import com.getcapacitor.Bridge
import com.getcapacitor.JSArray
import java.util.WeakHashMap

internal class BarcodeScannerSurfaceRegistration {

    private val producers = WeakHashMap<BarcodeScannerSurfaceProducer, Unit>()

    fun register(context: Context, bridge: Bridge?, onBarcodeScanned: (String, JSArray) -> Unit) {
        // Apps turn this on with plugins.BarcodeScanner.nativeSurface; they never register NativeSurface themselves.
        CapacitorNativeSurfacePlugin.ensureRegistered(bridge)
        NativeSurfaceManager.setApplicationContext(context.applicationContext)
        NativeSurfaceRegistry.registerProducer("barcode-scanner") {
            BarcodeScannerSurfaceProducer(
                context = context.applicationContext,
                onBarcodeScanned = onBarcodeScanned
            ).also { synchronized(producers) { producers[it] = Unit } }
        }
    }

    fun retryCameras() {
        synchronized(producers) { producers.keys.toList() }.forEach { it.retryCameraIfNeeded() }
    }
}
