import AVFoundation
import Foundation
import UIKit
import Vision

enum BarcodeScannerError: LocalizedError {
    case missingImageSource
    case invalidImageData
    case torchUnavailable
    case torchConfigurationFailed(String)
    case detectionFailed(String)

    var errorDescription: String? {
        switch self {
        case .missingImageSource:
            return "Either 'path' or 'base64' must be provided."
        case .invalidImageData:
            return "Unable to load image from the provided path or base64 data."
        case .torchUnavailable:
            return "Camera torch is not available on this device."
        case .torchConfigurationFailed(let message):
            return "Failed to configure camera torch: \(message)"
        case .detectionFailed(let message):
            return "Barcode detection failed: \(message)"
        }
    }
}

@objc public class BarcodeScanner: NSObject {
    @objc public func getPluginVersion() -> String {
        return "9.0.0"
    }

    @objc public func isSupported() -> Bool {
        return AVCaptureDevice.default(for: .video) != nil
    }

    @objc public func isTorchAvailable() -> Bool {
        guard let device = AVCaptureDevice.default(for: .video) else {
            return false
        }
        return device.hasTorch && device.isTorchAvailable
    }

    public func setTorch(enabled: Bool) throws {
        guard let device = AVCaptureDevice.default(for: .video),
              device.hasTorch,
              device.isTorchAvailable else {
            throw BarcodeScannerError.torchUnavailable
        }

        do {
            try device.lockForConfiguration()
            defer { device.unlockForConfiguration() }
            device.torchMode = enabled ? .on : .off
        } catch {
            throw BarcodeScannerError.torchConfigurationFailed(error.localizedDescription)
        }
    }

    public func toggleTorch() throws {
        guard let device = AVCaptureDevice.default(for: .video),
              device.hasTorch,
              device.isTorchAvailable else {
            throw BarcodeScannerError.torchUnavailable
        }

        try setTorch(enabled: device.torchMode != .on)
    }

    public func cameraPermissionState() -> String {
        switch AVCaptureDevice.authorizationStatus(for: .video) {
        case .authorized:
            return "granted"
        case .denied, .restricted:
            return "denied"
        case .notDetermined:
            return "prompt"
        @unknown default:
            return "prompt"
        }
    }

    public func requestCameraPermission(completion: @escaping (String) -> Void) {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        if status == .notDetermined {
            AVCaptureDevice.requestAccess(for: .video) { granted in
                completion(granted ? "granted" : "denied")
            }
        } else {
            completion(cameraPermissionState())
        }
    }

    public func readBarcodesFromImage(
        path: String?,
        base64: String?,
        formats: [String]?
    ) throws -> [[String: Any]] {
        let image = try loadImage(path: path, base64: base64)
        guard let cgImage = resolveCGImage(from: image) else {
            throw BarcodeScannerError.invalidImageData
        }

        let request = VNDetectBarcodesRequest()
        let desiredSymbologies = BarcodeFormatMapper.visionSymbologies(from: formats)
        let supportedSymbologies = Set(try request.supportedSymbologies())
        let filteredSymbologies = desiredSymbologies.filter { supportedSymbologies.contains($0) }

        if !filteredSymbologies.isEmpty {
            request.symbologies = filteredSymbologies
        } else if let formats = formats, !formats.isEmpty {
            return []
        }

        let orientation = cgImagePropertyOrientation(from: image.imageOrientation)
        let handler = VNImageRequestHandler(cgImage: cgImage, orientation: orientation, options: [:])

        do {
            try handler.perform([request])
        } catch {
            throw BarcodeScannerError.detectionFailed(error.localizedDescription)
        }

        let imageWidth = Double(cgImage.width)
        let imageHeight = Double(cgImage.height)
        return (request.results ?? []).compactMap { observation in
            mapObservation(observation, imageWidth: imageWidth, imageHeight: imageHeight, formats: formats)
        }
    }

    private func mapObservation(
        _ observation: VNBarcodeObservation,
        imageWidth: Double,
        imageHeight: Double,
        formats: [String]?
    ) -> [String: Any]? {
        guard let rawValue = observation.payloadStringValue else {
            return nil
        }

        let format = BarcodeFormatMapper.formatName(
            from: observation.symbology,
            rawValue: rawValue,
            requestedFormats: formats
        )
        let normalizedValue = BarcodeFormatMapper.normalizedValue(rawValue: rawValue, format: format)

        let corners: [[Double]] = [
            observation.topLeft,
            observation.topRight,
            observation.bottomRight,
            observation.bottomLeft
        ].map { point in
            [
                Double(point.x) * imageWidth,
                (1.0 - Double(point.y)) * imageHeight
            ]
        }

        return [
            "rawValue": normalizedValue,
            "displayValue": normalizedValue,
            "format": format,
            "cornerPoints": corners
        ]
    }

    private func loadImage(path: String?, base64: String?) throws -> UIImage {
        if let base64String = base64, !base64String.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let trimmed = base64String.trimmingCharacters(in: .whitespacesAndNewlines)
            let payload: String
            if let commaIndex = trimmed.firstIndex(of: ","), trimmed.hasPrefix("data:") {
                payload = String(trimmed[trimmed.index(after: commaIndex)...])
            } else {
                payload = trimmed
            }
            guard let data = Data(base64Encoded: payload, options: .ignoreUnknownCharacters),
                  let image = UIImage(data: data) else {
                throw BarcodeScannerError.invalidImageData
            }
            return image
        }

        if let pathString = path, !pathString.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            let fileURL: URL
            if pathString.hasPrefix("file://"), let parsed = URL(string: pathString) {
                fileURL = parsed
            } else {
                fileURL = URL(fileURLWithPath: pathString)
            }
            guard let data = try? Data(contentsOf: fileURL),
                  let image = UIImage(data: data) else {
                throw BarcodeScannerError.invalidImageData
            }
            return image
        }

        throw BarcodeScannerError.missingImageSource
    }

    private func resolveCGImage(from image: UIImage) -> CGImage? {
        if let cgImage = image.cgImage {
            return cgImage
        }
        if let ciImage = image.ciImage {
            let context = CIContext()
            return context.createCGImage(ciImage, from: ciImage.extent)
        }
        return nil
    }

    private func cgImagePropertyOrientation(from orientation: UIImage.Orientation) -> CGImagePropertyOrientation {
        switch orientation {
        case .up:
            return .up
        case .down:
            return .down
        case .left:
            return .left
        case .right:
            return .right
        case .upMirrored:
            return .upMirrored
        case .downMirrored:
            return .downMirrored
        case .leftMirrored:
            return .leftMirrored
        case .rightMirrored:
            return .rightMirrored
        @unknown default:
            return .up
        }
    }
}
