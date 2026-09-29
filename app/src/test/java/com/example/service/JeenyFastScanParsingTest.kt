package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JeenyFastScanParsingTest {

    // -------------------------------------------------------------------------
    // Semantic Label Recognition Tests
    // -------------------------------------------------------------------------

    @Test
    fun `isJeenyAcceptLabel matches expected labels and rejects non-matching`() {
        // 1. "Accept Offer" -> true
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("Accept Offer"))
        // 2. "accept offer" -> true
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("accept offer"))
        // 3. "Accept" -> true
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("Accept"))
        // 4. "قبول" -> true
        assertTrue(ProductShellAccessibilityService.isJeenyAcceptLabel("قبول"))

        // 5. "Offer accepted" -> false
        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("Offer accepted"))
        // 6. "Do not accept this" -> false
        assertFalse(ProductShellAccessibilityService.isJeenyAcceptLabel("Do not accept this"))
    }

    @Test
    fun `isJeenyPriceLabel matches fare labels and rejects non-fare labels`() {
        // 7. "Estimated Fare : 3.50" recognized as fare label
        assertTrue(ProductShellAccessibilityService.isJeenyPriceLabel("Estimated Fare : 3.50"))
        // 8. case-insensitive Estimated Fare recognized
        assertTrue(ProductShellAccessibilityService.isJeenyPriceLabel("estimated fare : 3.50"))
        assertTrue(ProductShellAccessibilityService.isJeenyPriceLabel("ESTIMATED FARE : 3.50"))

        // 9. "3.50 km" NOT recognized as fare label
        assertFalse(ProductShellAccessibilityService.isJeenyPriceLabel("3.50 km"))
        // 10. "6 mins away" NOT recognized as fare label
        assertFalse(ProductShellAccessibilityService.isJeenyPriceLabel("6 mins away"))
    }

    @Test
    fun `isJeenyEtaLabel matches ETA labels and rejects non-ETA labels`() {
        // 11. "6 min" recognized
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("6 min"))
        // 12. "6 mins away" recognized
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("6 mins away"))
        // 13. "10 minutes" recognized
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("10 minutes"))
        // 14. "٦ دقائق" recognized
        assertTrue(ProductShellAccessibilityService.isJeenyEtaLabel("٦ دقائق"))

        // 15. "5 km" NOT recognized
        assertFalse(ProductShellAccessibilityService.isJeenyEtaLabel("5 km"))
        // 16. "Estimated Fare : 5" NOT recognized as ETA
        assertFalse(ProductShellAccessibilityService.isJeenyEtaLabel("Estimated Fare : 5"))
    }

    // -------------------------------------------------------------------------
    // Price Parsing Tests
    // -------------------------------------------------------------------------

    @Test
    fun `two decimal places price parses to minor units`() {
        assertEquals(250, ProductShellAccessibilityService.parsePriceMinorUnits("2.50"))
    }

    @Test
    fun `one decimal place price parses to minor units`() {
        assertEquals(250, ProductShellAccessibilityService.parsePriceMinorUnits("2.5"))
    }

    @Test
    fun `integer whole amount price parses to minor units`() {
        assertEquals(500, ProductShellAccessibilityService.parsePriceMinorUnits("5"))
    }

    @Test
    fun `Arabic digits price parses correctly`() {
        assertEquals(250, ProductShellAccessibilityService.parsePriceMinorUnits("٢٫٥٠"))
        assertEquals(500, ProductShellAccessibilityService.parsePriceMinorUnits("٥"))
    }

    @Test
    fun `Arabic decimal separator and comma parse correctly`() {
        assertEquals(350, ProductShellAccessibilityService.parsePriceMinorUnits("3٫50"))
        assertEquals(425, ProductShellAccessibilityService.parsePriceMinorUnits("4,25"))
    }

    @Test
    fun `invalid price returns null`() {
        assertNull(ProductShellAccessibilityService.parsePriceMinorUnits("abc"))
        assertNull(ProductShellAccessibilityService.parsePriceMinorUnits(""))
        assertNull(ProductShellAccessibilityService.parsePriceMinorUnits(null))
    }

    @Test
    fun `convertPriceToMinorUnits converts valid floats and rejects corrupted values`() {
        assertEquals(250, ProductShellAccessibilityService.convertPriceToMinorUnits(2.50f))
        assertEquals(375, ProductShellAccessibilityService.convertPriceToMinorUnits(3.75f))
        assertEquals(500, ProductShellAccessibilityService.convertPriceToMinorUnits(5.0f))
        assertEquals(0, ProductShellAccessibilityService.convertPriceToMinorUnits(0.0f))

        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(-1.0f))
        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(Float.NaN))
        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(Float.POSITIVE_INFINITY))
        assertNull(ProductShellAccessibilityService.convertPriceToMinorUnits(Float.NEGATIVE_INFINITY))
    }

    // -------------------------------------------------------------------------
    // ETA Parsing Tests
    // -------------------------------------------------------------------------

    @Test
    fun `ETA with min suffix parses correctly`() {
        assertEquals(6, ProductShellAccessibilityService.parseEtaMinutes("6 min"))
    }

    @Test
    fun `ETA with minutes suffix parses correctly`() {
        assertEquals(10, ProductShellAccessibilityService.parseEtaMinutes("10 minutes"))
    }

    @Test
    fun `Arabic digits and Arabic minute suffixes parse correctly`() {
        assertEquals(6, ProductShellAccessibilityService.parseEtaMinutes("٦ دقائق"))
        assertEquals(10, ProductShellAccessibilityService.parseEtaMinutes("١٠ دقيقة"))
        assertEquals(15, ProductShellAccessibilityService.parseEtaMinutes("15 دقيقة"))
    }

    @Test
    fun `invalid ETA returns null`() {
        assertNull(ProductShellAccessibilityService.parseEtaMinutes("no eta"))
        assertNull(ProductShellAccessibilityService.parseEtaMinutes(""))
        assertNull(ProductShellAccessibilityService.parseEtaMinutes(null))
    }
}
