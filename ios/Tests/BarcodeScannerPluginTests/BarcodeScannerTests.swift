import AVFoundation
import XCTest
@testable import BarcodeScannerPlugin

class BarcodeScannerTests: XCTestCase {
    func testPreviewRotationByLens() {
        let angle = BarcodeScannerSurfaceProducer.rotationAngle(for:position:)
        XCTAssertEqual(angle(.landscapeLeft, .front), 0)
        XCTAssertEqual(angle(.landscapeRight, .front), 180)
        XCTAssertEqual(angle(.landscapeLeft, .back), 180)
        XCTAssertEqual(angle(.landscapeRight, .back), 0)
        XCTAssertEqual(angle(.portrait, .front), 90)
        XCTAssertEqual(angle(.portraitUpsideDown, .back), 270)
    }

    func testGetPluginVersion() {
        let implementation = BarcodeScanner()
        let result = implementation.getPluginVersion()

        XCTAssertEqual("9.0.0", result)
    }

    func testFormatMappingRoundTrip() {
        let avTypes = BarcodeFormatMapper.avMetadataTypes(from: ["QR_CODE", "EAN_13"])
        XCTAssertTrue(avTypes.contains(.qr))
        XCTAssertTrue(avTypes.contains(.ean13))

        let qrName = BarcodeFormatMapper.formatName(
            from: AVMetadataObject.ObjectType.qr,
            rawValue: "https://capgo.app",
            requestedFormats: nil
        )
        XCTAssertEqual(qrName, "QR_CODE")

        let upcName = BarcodeFormatMapper.formatName(
            from: AVMetadataObject.ObjectType.ean13,
            rawValue: "0123456789012",
            requestedFormats: ["UPC_A"]
        )
        XCTAssertEqual(upcName, "UPC_A")
        XCTAssertEqual(
            BarcodeFormatMapper.normalizedValue(rawValue: "0123456789012", format: "UPC_A"),
            "123456789012"
        )
    }

    func testSurfaceProducerCommands() {
        let producer = BarcodeScannerSurfaceProducer()
        XCTAssertEqual(producer.producerType, "barcode-scanner")
        XCTAssertTrue(producer.allowsDynamicBufferSize)

        let pauseResult = producer.handleCommand("pauseScanning", payload: [:])
        XCTAssertEqual(pauseResult?["paused"] as? Bool, true)

        let resumeResult = producer.handleCommand("resumeScanning", payload: [:])
        XCTAssertEqual(resumeResult?["paused"] as? Bool, false)

        let torchResult = producer.handleCommand("setTorch", payload: ["enabled": "true"])
        XCTAssertEqual(torchResult?["enabled"] as? Bool, true)

        let flipResult = producer.handleCommand("flip", payload: ["lensFacing": "front"])
        XCTAssertEqual(flipResult?["lensFacing"] as? String, "front")

        let zoomResult = producer.handleCommand("setZoom", payload: ["zoom": "2.5"])
        XCTAssertEqual(zoomResult?["zoom"] as? Double, 2.5)
    }
}
