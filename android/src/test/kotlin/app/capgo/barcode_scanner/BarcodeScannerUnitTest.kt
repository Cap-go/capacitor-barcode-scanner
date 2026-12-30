package app.capgo.barcode_scanner

import com.google.mlkit.vision.barcode.common.Barcode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeScannerUnitTest {

    @Test
    fun presentationTimeNeverRegresses() {
        val clock = PresentationClock()
        assertEquals(100L, clock.next(100L))
        assertEquals(100L, clock.next(90L))
        assertEquals(100L, clock.next(100L))
        assertEquals(110L, clock.next(110L))
    }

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
    fun previewOnlyRotatesForDisplayButCropsForCombinedOrientation() {
        assertEquals(listOf(0, 270, 180, 90), (0..3).map(::previewRotation))
        for (sensor in listOf(0, 90, 180, 270)) {
            for (display in 0..3) {
                assertEquals(sensor / 90 % 2 != display % 2, swapsAxes(sensor, previewRotation(display)))
            }
        }
    }

    @Test
    fun framePacingHandlesJitterAndLongGapsWithoutBursts() {
        val pacer = FramePacer(10)
        val submitted = (0 until 30).filter { pacer.shouldSubmit(it * 33_333_333L) }
        assertEquals((0 until 30 step 3).toList(), submitted)
        assertEquals(true, pacer.shouldSubmit(5_000_000_000L))
        assertEquals(false, pacer.shouldSubmit(5_033_333_333L))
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
