package app.capgo.barcode_scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BarcodeScannerSurfaceProducerTest {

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
