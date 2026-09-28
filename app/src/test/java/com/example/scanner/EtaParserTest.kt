package com.example.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EtaParserTest {

    @Test
    fun `parse colon format 1 colon 51`() {
        val parsed = EtaParser.parseColonTime("1:51")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.minutes)
        assertEquals(51, parsed.seconds)
        assertEquals(1 + 51 / 60.0, parsed.totalMinutesFractional, 0.0001)
        assertEquals(2, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse colon format with leading zero`() {
        val parsed = EtaParser.parseColonTime("02:35")
        assertNotNull(parsed)
        assertEquals(2, parsed!!.minutes)
        assertEquals(35, parsed.seconds)
        assertEquals(3, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse dot format 6 dot 53 in eta context`() {
        val parsed = EtaParser.parseInEtaContext("6.53")
        assertNotNull(parsed)
        assertEquals(6, parsed!!.minutes)
        assertEquals(53, parsed.seconds)
        assertEquals(6 + 53 / 60.0, parsed.totalMinutesFractional, 0.0001)
        assertEquals(7, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse dot format 2 dot 35 in eta context`() {
        val parsed = EtaParser.parseInEtaContext("2.35")
        assertNotNull(parsed)
        assertEquals(2, parsed!!.minutes)
        assertEquals(35, parsed.seconds)
        assertEquals(2 + 35 / 60.0, parsed.totalMinutesFractional, 0.0001)
        assertEquals(3, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse arabic digits in eta context`() {
        val parsed = EtaParser.parseInEtaContext("٦.٥٣")
        assertNotNull(parsed)
        assertEquals(6, parsed!!.minutes)
        assertEquals(53, parsed.seconds)
        assertEquals(7, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse time with arabic minute keyword`() {
        val parsed = EtaParser.parseTimeWithUnit("6.53 دقيقة")
        assertNotNull(parsed)
        assertEquals(6, parsed!!.minutes)
        assertEquals(53, parsed.seconds)
        assertEquals(7, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse time with english min keyword`() {
        val parsed = EtaParser.parseTimeWithUnit("2.35 min")
        assertNotNull(parsed)
        assertEquals(2, parsed!!.minutes)
        assertEquals(35, parsed.seconds)
        assertEquals(3, parsed.totalMinutesCeil)
    }

    @Test
    fun `parse colon format with arabic text`() {
        val parsed = EtaParser.parseTimeWithUnit("1:51 دقيقة")
        assertNotNull(parsed)
        assertEquals(1, parsed!!.minutes)
        assertEquals(51, parsed.seconds)
        assertEquals(2, parsed.totalMinutesCeil)
    }

    @Test
    fun `integer minutes format preserved`() {
        val parsed = EtaParser.parseInEtaContext("5")
        assertNotNull(parsed)
        assertEquals(5, parsed!!.minutes)
        assertEquals(0, parsed.seconds)
        assertEquals(5.0, parsed.totalMinutesFractional, 0.0001)
        assertEquals(5, parsed.totalMinutesCeil)
    }

    @Test
    fun `invalid seconds greater than 59 rejected for colon and dot time`() {
        assertNull(EtaParser.parseColonTime("1:75"))
        assertNull(EtaParser.parseDotTime("2.85"))
    }
}
