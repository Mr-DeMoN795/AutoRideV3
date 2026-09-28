package com.example.audit

import com.example.petra.PetraOrderParser
import com.example.petra.PetraOrderScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// TEST-ONLY SAFETY AUDIT: proves the Petra scanner's classification can never resolve to anything
// other than the exact accept (قبول) and exact reject (رفض) signals.
//
// Part 3 (allowed button assertion) and Part 5 (reject safety) of the audit — as code-level
// proof. Ride-state, Driver-Arrived, and Jeeny-scanner keywords must NEVER classify as a Petra
// accept or reject target, because that would mean Auto Ride could click them after an order.
class PetraClickTargetAuditTest {

    // --- Part 3: never an ACCEPT target -------------------------------------

    @Test
    fun `Driver Arrived ride-state strings are never an accept target`() {
        val strings = listOf(
            "وصل السائق",
            "وصل السائق ✔",
            "تم وصول السائق",
            "السائق وصل",
            "Driver Arrived",
            "Driver arrived",
            "driver-arrived",
            "وصلت",
            "انتهت الرحلة"
        )
        for (s in strings) {
            assertFalse("must not be Petra accept: $s", PetraOrderParser.isExactAccept(s))
            assertFalse("must not classify as accept: $s", PetraOrderScanner.classifyTexts(listOf(s)).hasExactAccept)
        }
    }

    @Test
    fun `in-ride state strings are never an accept target`() {
        val strings = listOf(
            "أنت في الطريق إلى العميل",
            "الرحلة جارية",
            "في الطريق",
            "تم قبول الطلب",
            "جاري التوصيل",
            "الطريق إلى العميل"
        )
        for (s in strings) {
            assertFalse("must not be Petra accept: $s", PetraOrderParser.isExactAccept(s))
            assertFalse("must not classify as accept: $s", PetraOrderScanner.classifyTexts(listOf(s)).hasExactAccept)
        }
    }

    @Test
    fun `menu navigation and dashboard strings are never an accept target`() {
        val strings = listOf(
            "الطلبات المجدولة",
            "إعدادات الصلاحيات",
            "دليل الاستخدام",
            "نسبة القبول",
            "قبول الطلبات",
            "الطلبات",
            "الخريطة",
            "الإعدادات",
            "تسجيل الخروج"
        )
        for (s in strings) {
            assertFalse("must not be Petra accept: $s", PetraOrderParser.isExactAccept(s))
        }
    }

    @Test
    fun `Jeeny scanner accept keywords are never a Petra accept target`() {
        // The Jeeny OrderScanner match set is intentionally broad (substring). None of these may
        // leak into the Petra exact-accept classification.
        val jeenyWords = listOf(
            "accept",
            "قبول",         // IS patriotic for Petra (exact) — excluded from this group below
            "تأكيد",
            "confirm",
            "أقبل",
            "وافق",
            "موافق",
            "أوافق",
            "agree",
            "take order",
            "take",
            "عرض و قبول",
            "قبول الطلب"
        )
        for (s in jeenyWords) {
            if (s == "قبول") continue // the one Petra accept word, covered by its own tests
            assertFalse("Jeeny-only word must not be Petra accept: $s", PetraOrderParser.isExactAccept(s))
            assertFalse("Jeeny-only word must not classify as accept: $s", PetraOrderScanner.classifyTexts(listOf(s)).hasExactAccept)
        }
    }

    // --- Part 5: never a REJECT target --------------------------------------

    @Test
    fun `razz dropdown phrases are never a reject target`() {
        val strings = listOf(
            "رفض الطلب",
            "رفض الطلبات",
            "رفض الطلبية",
            "رفض لعدم المطابقة",
            "رفض و إلغاء",
            "طلب مرفوض"
        )
        for (s in strings) {
            assertFalse("must not be Petra reject: $s", PetraOrderParser.isExactReject(s))
            assertFalse("must not classify as reject: $s", PetraOrderScanner.classifyTexts(listOf(s)).hasExactReject)
        }
    }

    @Test
    fun `ride-state and driver-arrived strings are never a reject target`() {
        val strings = listOf(
            "وصل السائق",
            "Driver Arrived",
            "أنت في الطريق",
            "الرحلة جارية",
            "انتهت الرحلة"
        )
        for (s in strings) {
            assertFalse("must not be Petra reject: $s", PetraOrderParser.isExactReject(s))
            assertFalse("must not classify as reject: $s", PetraOrderScanner.classifyTexts(listOf(s)).hasExactReject)
        }
    }

    @Test
    fun `the ONLY Petra accept word is exact قبول`() {
        assertTrue(PetraOrderParser.isExactAccept("قبول"))
        val c = PetraOrderScanner.classifyTexts(listOf("قبول"))
        assertTrue(c.hasExactAccept)
        assertFalse(c.hasExactReject)
    }

    @Test
    fun `the ONLY Petra reject word is exact رفض`() {
        assertTrue(PetraOrderParser.isExactReject("رفض"))
        val c = PetraOrderScanner.classifyTexts(listOf("رفض"))
        assertTrue(c.hasExactReject)
        assertFalse(c.hasExactAccept)
    }

    // --- Scan-level: a Driver Arrived screen yields NO order -----------------

    @Test
    fun `scan of a driver-arrived screen yields no click target`() {
        // Simulates the exact observed bug scenario: order accepted, then the ride screen shows
        // "Driver Arrived". A STALE/now-current tree of ONLY these texts must produce no target.
        val c = PetraOrderScanner.classifyTexts(
            listOf(
                "وصل السائق",
                "Driver Arrived",
                "الرحلة جارية",
                "07:30",
                "الشاشة الرئيسية"
            )
        )
        assertFalse(c.hasExactAccept)
        assertFalse(c.hasExactReject)
        assertNull(c.price)
        assertNull(c.timeMinutes)
    }

    @Test
    fun `scan of a payment-amount node does not become a price`() {
        val c = PetraOrderScanner.classifyTexts(listOf("المطالبة: 12.50", "أرباح اليوم"))
        assertFalse(c.hasExactAccept)
        assertFalse(c.hasExactReject)
        assertNull(c.price)
        assertNull(c.timeMinutes)
    }

    @Test
    fun `exact accept and exact reject can coexist on one order card`() {
        val c = PetraOrderScanner.classifyTexts(
            listOf("قبول", "رفض", "4.72 د.أ", "3.47 دقيقة • 1.4 كم")
        )
        assertTrue(c.hasExactAccept)
        assertTrue(c.hasExactReject)
        assertEquals(4.72, c.price!!, 1e-9)
        assertEquals(3.47, c.timeMinutes!!, 1e-9)
    }

    @Test
    fun `razz with price evidence but without قبول does not constitute an order`() {
        // A "رفض" anywhere plus price/time but NO exact قبول must not be a rejectable order —
        // handlePetraReject requires acceptButtonNode in the same scan (order context gate).
        val c = PetraOrderScanner.classifyTexts(
            listOf("رفض", "4.72 د.أ", "3.47 دقيقة • 1.4 كم")
        )
        assertTrue(c.hasExactReject)
        assertFalse(c.hasExactAccept)
    }
}