import AVFoundation
import Capacitor
import Foundation
import UIKit

#if canImport(CapgoNativeSurfaceCore)
import CapgoNativeSurfaceCore
#elseif canImport(CapgoCapacitorNativeSurface)
import CapgoCapacitorNativeSurface
#endif
#if canImport(CapacitorNativeSurfacePlugin)
import CapacitorNativeSurfacePlugin
#endif

@objc(BarcodeScannerPlugin)
public class BarcodeScannerPlugin: CAPPlugin, CAPBridgedPlugin {
    public let identifier = "BarcodeScannerPlugin"
    public let jsName = "BarcodeScanner"
    public let pluginMethods: [CAPPluginMethod] = [
        CAPPluginMethod(name: "scan", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "readBarcodesFromImage", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "isSupported", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "isTorchAvailable", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "enableTorch", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "disableTorch", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "toggleTorch", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "checkPermissions", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "requestPermissions", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "openSettings", returnType: CAPPluginReturnPromise),
        CAPPluginMethod(name: "getPluginVersion", returnType: CAPPluginReturnPromise)
    ]

    private let implementation = BarcodeScanner()

    override public func load() {
        super.load()
        #if canImport(CapgoNativeSurfaceCore) || canImport(CapgoCapacitorNativeSurface)
        NativeSurfaceRegistry.shared.registerProducer(type: "barcode-scanner") { [weak self] in
            let producer = BarcodeScannerSurfaceProducer()
            producer.onBarcodeScanned = { [weak self] surfaceId, barcodes in
                self?.notifyBarcodeScanned(surfaceId: surfaceId, barcodes: barcodes)
            }
            return producer
        }
        #endif
        #if canImport(CapacitorNativeSurfacePlugin) || canImport(CapgoCapacitorNativeSurface)
        // Apps turn this on with plugins.BarcodeScanner.nativeSurface; they never register NativeSurface themselves.
        CapacitorNativeSurfacePlugin.ensureRegistered(on: bridge)
        #endif
    }

    private func notifyBarcodeScanned(surfaceId: String, barcodes: [[String: Any]]) {
        guard let first = barcodes.first else { return }
        notifyListeners("barcodeScanned", data: [
            "surfaceId": surfaceId,
            "barcode": first,
            "barcodes": barcodes
        ])
    }

    @objc func scan(_ call: CAPPluginCall) {
        let formats = call.getArray("formats", String.self)
        let lensFacing = call.getString("lensFacing") ?? "back"

        implementation.requestCameraPermission { [weak self] state in
            guard let self = self else { return }
            guard state == "granted" else {
                call.reject("Camera permission was denied.")
                return
            }

            DispatchQueue.main.async {
                guard let presenter = self.bridge?.viewController else {
                    call.reject("Unable to locate presenting view controller.")
                    return
                }

                let scannerVC = BarcodeScannerViewController(
                    formats: formats,
                    lensFacing: lensFacing
                ) { outcome in
                    switch outcome {
                    case .success(let barcodes):
                        call.resolve(["barcodes": barcodes])
                    case .cancelled:
                        call.reject("Scanning canceled.")
                    case .failure(let message):
                        call.reject(message)
                    }
                }

                presenter.present(scannerVC, animated: true)
            }
        }
    }

    @objc func readBarcodesFromImage(_ call: CAPPluginCall) {
        let path = call.getString("path")
        let base64 = call.getString("base64")
        let formats = call.getArray("formats", String.self)

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { return }
            do {
                let barcodes = try self.implementation.readBarcodesFromImage(
                    path: path,
                    base64: base64,
                    formats: formats
                )
                call.resolve(["barcodes": barcodes])
            } catch {
                call.reject(error.localizedDescription)
            }
        }
    }

    @objc func isSupported(_ call: CAPPluginCall) {
        call.resolve([
            "supported": implementation.isSupported()
        ])
    }

    @objc func isTorchAvailable(_ call: CAPPluginCall) {
        call.resolve([
            "available": implementation.isTorchAvailable()
        ])
    }

    @objc func enableTorch(_ call: CAPPluginCall) {
        do {
            try implementation.setTorch(enabled: true)
            call.resolve()
        } catch {
            call.reject(error.localizedDescription)
        }
    }

    @objc func disableTorch(_ call: CAPPluginCall) {
        do {
            try implementation.setTorch(enabled: false)
            call.resolve()
        } catch {
            call.reject(error.localizedDescription)
        }
    }

    @objc func toggleTorch(_ call: CAPPluginCall) {
        do {
            try implementation.toggleTorch()
            call.resolve()
        } catch {
            call.reject(error.localizedDescription)
        }
    }

    @objc override public func checkPermissions(_ call: CAPPluginCall) {
        call.resolve([
            "camera": implementation.cameraPermissionState()
        ])
    }

    @objc override public func requestPermissions(_ call: CAPPluginCall) {
        implementation.requestCameraPermission { state in
            call.resolve([
                "camera": state
            ])
        }
    }

    @objc func openSettings(_ call: CAPPluginCall) {
        DispatchQueue.main.async {
            guard let url = URL(string: UIApplication.openSettingsURLString) else {
                call.reject("Unable to create settings URL.")
                return
            }
            UIApplication.shared.open(url, options: [:]) { success in
                if success {
                    call.resolve()
                } else {
                    call.reject("Unable to open application settings.")
                }
            }
        }
    }

    @objc func getPluginVersion(_ call: CAPPluginCall) {
        call.resolve([
            "version": implementation.getPluginVersion()
        ])
    }
}
