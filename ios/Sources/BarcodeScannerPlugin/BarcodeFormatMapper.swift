import AVFoundation
import Foundation
import Vision

enum BarcodeFormatMapper {
    static let allFormatNames: [String] = [
        "AZTEC",
        "CODABAR",
        "CODE_39",
        "CODE_93",
        "CODE_128",
        "DATA_MATRIX",
        "EAN_8",
        "EAN_13",
        "ITF",
        "PDF_417",
        "QR_CODE",
        "UPC_A",
        "UPC_E"
    ]

    private static let avTypesByName: [String: [AVMetadataObject.ObjectType]] = [
        "AZTEC": [.aztec],
        "CODABAR": [.codabar],
        "CODE_39": [.code39, .code39Mod43],
        "CODE_93": [.code93],
        "CODE_128": [.code128],
        "DATA_MATRIX": [.dataMatrix],
        "EAN_8": [.ean8],
        "EAN_13": [.ean13],
        "ITF": [.interleaved2of5, .itf14],
        "PDF_417": [.pdf417],
        "QR_CODE": [.qr],
        "UPC_A": [.ean13],
        "UPC_E": [.upce]
    ]

    private static let nameByAvType: [AVMetadataObject.ObjectType: String] = [
        .aztec: "AZTEC",
        .codabar: "CODABAR",
        .code39: "CODE_39",
        .code39Mod43: "CODE_39",
        .code93: "CODE_93",
        .code128: "CODE_128",
        .dataMatrix: "DATA_MATRIX",
        .ean8: "EAN_8",
        .ean13: "EAN_13",
        .interleaved2of5: "ITF",
        .itf14: "ITF",
        .pdf417: "PDF_417",
        .qr: "QR_CODE",
        .upce: "UPC_E"
    ]

    private static let visionSymbologiesByName: [String: [VNBarcodeSymbology]] = [
        "AZTEC": [.aztec],
        "CODABAR": [.codabar],
        "CODE_39": [.code39, .code39Checksum, .code39FullASCII, .code39FullASCIIChecksum],
        "CODE_93": [.code93, .code93i],
        "CODE_128": [.code128],
        "DATA_MATRIX": [.dataMatrix],
        "EAN_8": [.ean8],
        "EAN_13": [.ean13],
        "ITF": [.i2of5, .i2of5Checksum, .itf14],
        "PDF_417": [.pdf417],
        "QR_CODE": [.qr],
        "UPC_A": [.ean13],
        "UPC_E": [.upce]
    ]

    private static let nameByVisionSymbology: [VNBarcodeSymbology: String] = [
        .aztec: "AZTEC",
        .codabar: "CODABAR",
        .code39: "CODE_39",
        .code39Checksum: "CODE_39",
        .code39FullASCII: "CODE_39",
        .code39FullASCIIChecksum: "CODE_39",
        .code93: "CODE_93",
        .code93i: "CODE_93",
        .code128: "CODE_128",
        .dataMatrix: "DATA_MATRIX",
        .ean8: "EAN_8",
        .ean13: "EAN_13",
        .i2of5: "ITF",
        .i2of5Checksum: "ITF",
        .itf14: "ITF",
        .pdf417: "PDF_417",
        .qr: "QR_CODE",
        .upce: "UPC_E"
    ]

    static func avMetadataTypes(from formatNames: [String]?) -> [AVMetadataObject.ObjectType] {
        let names = resolveNames(formatNames)
        var types: [AVMetadataObject.ObjectType] = []

        for name in names {
            for type in avMetadataTypes(for: name) where !types.contains(type) {
                types.append(type)
            }
        }
        return types
    }

    static func avMetadataTypes(for formatName: String) -> [AVMetadataObject.ObjectType] {
        return avTypesByName[formatName] ?? []
    }

    static func formatName(
        from avType: AVMetadataObject.ObjectType,
        rawValue: String,
        requestedFormats: [String]?
    ) -> String {
        if avType == .ean13 && isUpcA(rawValue: rawValue, requestedFormats: requestedFormats) {
            return "UPC_A"
        }
        return nameByAvType[avType] ?? "QR_CODE"
    }

    static func visionSymbologies(from formatNames: [String]?) -> [VNBarcodeSymbology] {
        let names = resolveNames(formatNames)
        var symbologies: [VNBarcodeSymbology] = []

        for name in names {
            for symbology in visionSymbologies(for: name) where !symbologies.contains(symbology) {
                symbologies.append(symbology)
            }
        }
        return symbologies
    }

    static func visionSymbologies(for formatName: String) -> [VNBarcodeSymbology] {
        return visionSymbologiesByName[formatName] ?? []
    }

    static func formatName(
        from symbology: VNBarcodeSymbology,
        rawValue: String,
        requestedFormats: [String]?
    ) -> String {
        if symbology == .ean13 && isUpcA(rawValue: rawValue, requestedFormats: requestedFormats) {
            return "UPC_A"
        }
        return nameByVisionSymbology[symbology] ?? "QR_CODE"
    }

    static func normalizedValue(rawValue: String, format: String) -> String {
        if format == "UPC_A", rawValue.count == 13, rawValue.hasPrefix("0") {
            return String(rawValue.dropFirst())
        }
        return rawValue
    }

    private static func resolveNames(_ formatNames: [String]?) -> [String] {
        if let names = formatNames, !names.isEmpty {
            return names
        }
        return allFormatNames
    }

    private static func isUpcA(rawValue: String, requestedFormats: [String]?) -> Bool {
        guard rawValue.count == 13, rawValue.hasPrefix("0") else {
            return false
        }
        guard let requested = requestedFormats, !requested.isEmpty else {
            return false
        }
        return requested.contains("UPC_A") && !requested.contains("EAN_13")
    }
}
