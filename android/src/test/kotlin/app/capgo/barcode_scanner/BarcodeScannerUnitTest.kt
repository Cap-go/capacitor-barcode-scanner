package app.capgo.barcode_scanner

import com.google.mlkit.vision.barcode.common.Barcode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeScannerUnitTest {

    @Test
    fun formatMappingRoundTripsAllSupportedFormats() {
        val pairs = listOf(
            "AZTEC" to Barcode.FORMAT_AZTEC,
            "CODABAR" to Barcode.FORMAT_CODABAR,
            "CODE_39" to Barcode.FORMAT_CODE_39,
            "CODE_93" to Barcode.FORMAT_CODE_93,
            "CODE_128" to Barcode.FORMAT_CODE_128,
            "DATA_MATRIX" to Barcode.FORMAT_DATA_MATRIX,
            "EAN_8" to Barcode.FORMAT_EAN_8,
            "EAN_13" to Barcode.FORMAT_EAN_13,
            "ITF" to Barcode.FORMAT_ITF,
            "PDF_417" to Barcode.FORMAT_PDF417,
            "QR_CODE" to Barcode.FORMAT_QR_CODE,
            "UPC_A" to Barcode.FORMAT_UPC_A,
            "UPC_E" to Barcode.FORMAT_UPC_E
        )

        for ((name, mlkitFormat) in pairs) {
            assertEquals(mlkitFormat, BarcodeScanner.nameToMlkitFormat(name))
            assertEquals(name, BarcodeScanner.mlkitFormatToName(mlkitFormat))
        }

        assertNull(BarcodeScanner.nameToMlkitFormat("UNKNOWN"))
    }

    @Test
    fun previewCompensatesForDisplayAndLensRotation() {
        assertEquals(90, BarcodeScannerSurfaceProducer.previewRotation(90, 0, false))
        assertEquals(0, BarcodeScannerSurfaceProducer.previewRotation(90, 1, false))
        assertEquals(0, BarcodeScannerSurfaceProducer.previewRotation(270, 1, true))
        assertEquals(180, BarcodeScannerSurfaceProducer.previewRotation(90, 3, false))
    }

    @Test
    fun surfaceProducerOptionParsersHandleValidAndBlankInputs() {
        assertEquals(listOf("QR_CODE", "EAN_13"), BarcodeScannerSurfaceProducer.parseFormats("QR_CODE, EAN_13"))
        assertNull(BarcodeScannerSurfaceProducer.parseFormats("   "))
        assertNull(BarcodeScannerSurfaceProducer.parseFormats(null))

        assertEquals("front", BarcodeScannerSurfaceProducer.parseLensFacing("FRONT"))
        assertEquals("back", BarcodeScannerSurfaceProducer.parseLensFacing("back"))
        assertEquals("back", BarcodeScannerSurfaceProducer.parseLensFacing(null))

        assertEquals(true, BarcodeScannerSurfaceProducer.parseBool("true"))
        assertEquals(true, BarcodeScannerSurfaceProducer.parseBool("1"))
        assertEquals(false, BarcodeScannerSurfaceProducer.parseBool("false"))
        assertEquals(false, BarcodeScannerSurfaceProducer.parseBool("0"))
        assertNull(BarcodeScannerSurfaceProducer.parseBool("maybe"))
    }
}
