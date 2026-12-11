import XCTest
@testable import BarcodeScannerPlugin

class BarcodeScannerTests: XCTestCase {
    func testGetPluginVersion() {
        let implementation = BarcodeScanner()
        let result = implementation.getPluginVersion()

        XCTAssertEqual("9.0.0", result)
    }

    func testFormatMappingRoundTrip() {
        let avTypes = BarcodeFormatMapper.avMetadataTypes(from: ["QR_CODE", "EAN_13"])
        XCTAssertTrue(avTypes.contains(.qr))
        XCTAssertTrue(avTypes.contains(.ean13))

        let qrName = BarcodeFormatMapper.formatName(from: .qr, rawValue: "https://capgo.app", requestedFormats: nil)
        XCTAssertEqual(qrName, "QR_CODE")

        let upcName = BarcodeFormatMapper.formatName(
            from: .ean13,
            rawValue: "0123456789012",
            requestedFormats: ["UPC_A"]
        )
        XCTAssertEqual(upcName, "UPC_A")
        XCTAssertEqual(
            BarcodeFormatMapper.normalizedValue(rawValue: "0123456789012", format: "UPC_A"),
            "123456789012"
        )
    }
}
