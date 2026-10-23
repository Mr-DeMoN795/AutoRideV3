package com.example.petra

import com.example.petra.PetraOrderParser.PetraTimeDistance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PetraOrderParserTest {

    private fun price(text: String): Double? = PetraOrderParser.parsePrice(text)

    private fun timeDistance(text: String): PetraTimeDistance? = PetraOrderParser.parseTimeDistance(text)

    // --- Price: valid JOD parsing ---------------------------------------------

    @Test
    fun `price 4 72 JOD`() {
        assertEquals(4.72, price("4.72 د.أ")!!, 0.0001)
    }

    @Test
    fun `price 2 11 JOD`() {
        assertEquals(2.11, price("2.11 د.أ")!!, 0.0001)
    }

    @Test
    fun `price 14 50 JOD`() {
        assertEquals(14.50, price("14.50 د.أ")!!, 0.0001)
    }

    @Test
    fun `price 5 20 JOD`() {
        assertEquals(5.20, price("5.20 د.أ")!!, 0.0001)
    }

    @Test
    fun `price whole number only`() {
        assertEquals(5.0, price("5 د.أ")!!, 0.0001)
    }

    @Test
    fun `price in a longer sentence node`() {
        assertEquals(4.72, price("الأجرة 4.72 د.أ شاملة")!!, 0.0001)
    }

    @Test
    fun `price with Arabic-Indic digits normalizes`() {
        assertEquals(4.72, price("٤٫٧٢ د.أ")!!, 0.0001)
        assertEquals(0.01, price("٠٫٠١ د.أ")!!, 0.0001)
    }

    @Test
    fun `price with comma decimal separator normalizes`() {
        assertEquals(14.5, price("14,50 د.أ")!!, 0.0001)
    }

    // --- Price: MUST NOT match plain numbers without JOD context --------------

    @Test
    fun `street number is not a price`() {
        assertNull(price("شارع 36"))
    }

    @Test
    fun `percentage is not a price`() {
        assertNull(price("80%"))
    }

    @Test
    fun `trip count is not a price`() {
        assertNull(price("4 trips"))
    }

    @Test
    fun `surge multiplier is not a price`() {
        assertNull(price("1.3x"))
    }

    @Test
    fun `JOD english is supported as Petra price via CurrencyHelper`() {
        assertEquals(15.0, price("JOD 15")!!, 0.0001)
        assertEquals(15.0, price("15 JOD")!!, 0.0001)
        assertEquals(2.50, price("2.50 JD")!!, 0.0001)
    }

    @Test
    fun `bare number with no currency is not a price`() {
        assertNull(price("15"))
        assertNull(price("2.50"))
    }

    @Test
    fun `dinar word is supported as Petra price via CurrencyHelper`() {
        assertEquals(36.0, price("36 دينار")!!, 0.0001)
        assertEquals(15.0, price("قيمة الاشتراك الشهري: 15.00 دينار فقط")!!, 0.0001)
    }

    // --- Time + distance: decimal and separator support ------------------------

    @Test
    fun `time 2 65 and distance 1 2`() {
        val t = timeDistance("2.65 دقيقة • 1.2 كم")
        assertNotNull(t)
        assertEquals(2.65, t!!.time, 0.0001)
        assertEquals(1.2, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time 4 and distance 1 6 with dash`() {
        val t = timeDistance("4 دقيقة - 1.6 كم")
        assertNotNull(t)
        assertEquals(4.0, t!!.time, 0.0001)
        assertEquals(1.6, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time 3 47 and distance 1 4`() {
        val t = timeDistance("3.47 دقيقة • 1.4 كم")
        assertNotNull(t)
        assertEquals(3.47, t!!.time, 0.0001)
        assertEquals(1.4, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time 6 5 and distance 2 8`() {
        val t = timeDistance("6.5 دقيقة • 2.8 كم")
        assertNotNull(t)
        assertEquals(6.5, t!!.time, 0.0001)
        assertEquals(2.8, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time 28 and distance 31 5`() {
        val t = timeDistance("28 دقيقة • 31.5 كم")
        assertNotNull(t)
        assertEquals(28.0, t!!.time, 0.0001)
        assertEquals(31.5, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time 18 and distance 14 2`() {
        val t = timeDistance("18 دقيقة • 14.2 كم")
        assertNotNull(t)
        assertEquals(18.0, t!!.time, 0.0001)
        assertEquals(14.2, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time and distance tolerate missing spaces around bullet`() {
        val t = timeDistance("2.65دقيقة•1.2كم")
        assertNotNull(t)
        assertEquals(2.65, t!!.time, 0.0001)
        assertEquals(1.2, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time and distance tolerate extra whitespace around bullet`() {
        val t = timeDistance("3.47 دقيقة   \u2022   1.4 كم")
        assertNotNull(t)
        assertEquals(3.47, t!!.time, 0.0001)
        assertEquals(1.4, t.distanceKm!!, 0.0001)
    }

    @Test
    fun `time only with no distance parses time`() {
        val t = timeDistance("18 دقيقة")
        assertNotNull(t)
        assertEquals(18.0, t!!.time, 0.0001)
        assertNull(t.distanceKm)
    }

    // --- Accept: EXACT match only ----------------------------------------------

    @Test
    fun `exact word accept matches`() {
        assertTrue(PetraOrderParser.isExactAccept("قبول"))
    }

    @Test
    fun `exact word accept with surrounding whitespace matches`() {
        assertTrue(PetraOrderParser.isExactAccept("   قبول   "))
    }

    @Test
    fun `accept rate is NOT an accept button`() {
        assertFalse(PetraOrderParser.isExactAccept("نسبة القبول"))
    }

    @Test
    fun `accept orders phrase is NOT an accept button`() {
        assertFalse(PetraOrderParser.isExactAccept("قبول الطلبات"))
    }

    // --- Reject: EXACT match only ----------------------------------------------

    @Test
    fun `exact word reject matches`() {
        assertTrue(PetraOrderParser.isExactReject("رفض"))
    }

    @Test
    fun `exact word reject with surrounding whitespace matches`() {
        assertTrue(PetraOrderParser.isExactReject("   رفض   "))
    }

    @Test
    fun `reject order phrase is NOT a reject button`() {
        assertFalse(PetraOrderParser.isExactReject("رفض الطلب"))
    }
}
