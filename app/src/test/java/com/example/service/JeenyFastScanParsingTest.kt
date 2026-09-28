package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JeenyFastScanParsingTest {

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
