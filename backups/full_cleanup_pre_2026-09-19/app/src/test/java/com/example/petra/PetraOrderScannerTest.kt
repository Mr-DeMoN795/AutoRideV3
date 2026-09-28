package com.example.petra

import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PetraOrderScannerTest {

    private companion object {
        const val TEST_PACKAGE = "com.aistudio.petraride.kapzmv"
    }

    private fun node(
        text: String? = null,
        clickable: Boolean = false,
        pkg: String = TEST_PACKAGE
    ): AccessibilityNodeInfo {
        val info = AccessibilityNodeInfo.obtain()
        info.text = text
        info.packageName = pkg
        info.isClickable = clickable
        info.isEnabled = true
        info.isVisibleToUser = true
        return info
    }

    private fun link(parent: AccessibilityNodeInfo, childInfo: AccessibilityNodeInfo) {
        Shadows.shadowOf(parent).addChild(childInfo)
    }

    @Test
    fun `exact accept word recognized`() {
        val c = PetraOrderScanner.classifyTexts(listOf("قبول"))
        assertTrue(c.hasExactAccept)
    }

    @Test
    fun `accept with surrounding spaces is trimmed`() {
        val c = PetraOrderScanner.classifyTexts(listOf("  قبول  "))
        assertTrue(c.hasExactAccept)
    }

    @Test
    fun `substring accept phrases are NOT accepted`() {
        val c = PetraOrderScanner.classifyTexts(listOf("نسبة القبول", "قبول الطلبات", "موافق"))
        assertFalse(c.hasExactAccept)
    }

    @Test
    fun `main screen phrase is flagged even when it contains a قبول substring`() {
        val c = PetraOrderScanner.classifyTexts(listOf("صوت عند قبول"))
        assertTrue(c.isMainSettingsScreen)
        assertFalse(c.hasExactAccept)
    }

    @Test
    fun `main screen phrases detected`() {
        assertTrue(PetraOrderScanner.classifyTexts(listOf("Quick Start")).isMainSettingsScreen)
        assertTrue(PetraOrderScanner.classifyTexts(listOf("Permissions Settings")).isMainSettingsScreen)
        assertTrue(PetraOrderScanner.classifyTexts(listOf("تعديل الشروط")).isMainSettingsScreen)
        assertTrue(PetraOrderScanner.classifyTexts(listOf("دليل الاستخدام")).isMainSettingsScreen)
    }

    @Test
    fun `price parsed only when paired with JOD symbol`() {
        val c = PetraOrderScanner.classifyTexts(listOf("4.72 د.أ"))
        assertEquals(4.72, c.price!!, 1e-9)
        val prefix = PetraOrderScanner.classifyTexts(listOf("د.أ 4.72"))
        assertEquals(4.72, prefix.price!!, 1e-9)
    }

    @Test
    fun `plain numbers and non-currency text never parse as price`() {
        val c = PetraOrderScanner.classifyTexts(listOf("500", "أرباح اليوم", "المسافة 12 كم"))
        assertNull(c.price)
        assertNull(c.timeMinutes)
        assertNull(c.distanceKm)
    }

    @Test
    fun `time and distance parsed from full bullet pattern`() {
        val c = PetraOrderScanner.classifyTexts(listOf("3.47 دقيقة • 1.4 كم"))
        assertEquals(3.47, c.timeMinutes!!, 1e-9)
        assertEquals(1.4, c.distanceKm!!, 1e-9)
    }

    @Test
    fun `decimal minutes preserved not truncated`() {
        val c = PetraOrderScanner.classifyTexts(listOf("2.65 دقيقة • 5 كم"))
        assertEquals(2.65, c.timeMinutes!!, 1e-9)
        val b = PetraOrderScanner.classifyTexts(listOf("28 دقيقة • 31.5 كم"))
        assertEquals(28.0, b.timeMinutes!!, 1e-9)
        assertEquals(31.5, b.distanceKm!!, 1e-9)
    }

    @Test
    fun `time only without distance`() {
        val c = PetraOrderScanner.classifyTexts(listOf("18 دقيقة"))
        assertEquals(18.0, c.timeMinutes!!, 1e-9)
        assertNull(c.distanceKm)
    }

    @Test
    fun `evidence indexes track price and time nodes only`() {
        val c = PetraOrderScanner.classifyTexts(listOf("قبول", "2.50 د.أ", "3 دقيقة • 1 كم"))
        assertEquals(listOf(1, 2), c.evidenceIndexes)
    }

    @Test
    fun `no order context on empty or unrelated texts`() {
        val empty = PetraOrderScanner.classifyTexts(emptyList())
        assertFalse(empty.hasExactAccept)
        assertNull(empty.price)
        assertNull(empty.timeMinutes)
        assertNull(empty.distanceKm)
        assertFalse(empty.isMainSettingsScreen)
        assertTrue(empty.evidenceIndexes.isEmpty())

        val unrelated = PetraOrderScanner.classifyTexts(listOf("مرحباً", "الطلبات", "x"))
        assertFalse(unrelated.hasExactAccept)
        assertNull(unrelated.price)
        assertNull(unrelated.timeMinutes)
    }

    @Test
    fun `scan binds exact accept and evidence on a real petra order card`() {
        val root = node(pkg = TEST_PACKAGE)
        val price = node(text = "4.72 د.أ")
        val time = node(text = "3.47 دقيقة • 1.4 كم")
        val accept = node(text = "قبول", clickable = true)
        link(root, price)
        link(root, time)
        link(root, accept)

        val result = PetraOrderScanner.scan(root)

        assertFalse(result.isMainSettingsScreen)
        assertEquals("قبول", result.acceptButtonNode?.text?.toString())
        assertEquals(4.72, result.detectedPrice!!, 1e-9)
        assertEquals(3.47, result.detectedTimeMinutes!!, 1e-9)
        assertEquals(1.4, result.detectedDistanceKm!!, 1e-9)
        assertEquals(2, result.orderEvidenceNodes.size)
    }

    @Test
    fun `scan ignores unrelated window UI outside the order card`() {
        val root = node(pkg = TEST_PACKAGE)
        val card = node(pkg = TEST_PACKAGE)
        val price = node(text = "2.50 د.أ")
        val time = node(text = "3 دقيقة • 1 كم")
        val accept = node(text = "قبول", clickable = true)
        link(card, price)
        link(card, time)
        link(card, accept)
        link(root, card)
        link(root, node(text = "نسبة القبول"))
        link(root, node(text = "500"))
        link(root, node(text = "الطلبات المجدولة"))

        val result = PetraOrderScanner.scan(root)

        assertFalse(result.isMainSettingsScreen)
        assertEquals("قبول", result.acceptButtonNode?.text?.toString())
        assertEquals(2.50, result.detectedPrice!!, 1e-9)
        assertEquals(3.0, result.detectedTimeMinutes!!, 1e-9)
    }

    @Test
    fun `scan finds no order on idle screen with stray numbers and substring قبول`() {
        val root = node(pkg = TEST_PACKAGE)
        link(root, node(text = "نسبة القبول"))
        link(root, node(text = "الطلبات المجدولة"))
        link(root, node(text = "500"))
        link(root, node(text = "د.أ للدفع نقداً"))

        val result = PetraOrderScanner.scan(root)

        assertNull(result.acceptButtonNode)
        assertNull(result.detectedPrice)
        assertNull(result.detectedTimeMinutes)
        assertNull(result.detectedDistanceKm)
        assertTrue(result.orderEvidenceNodes.isEmpty())
    }

    @Test
    fun `scan binds the exact accept text node inside a clickable ancestor`() {
        val root = node(pkg = TEST_PACKAGE)
        val row = node(clickable = true, pkg = TEST_PACKAGE)
        val accept = node(text = "قبول")
        val price = node(text = "1.75 د.أ")
        link(row, accept)
        link(row, price)
        link(root, row)

        val result = PetraOrderScanner.scan(root)

        assertEquals("قبول", result.acceptButtonNode?.text?.toString())
        assertEquals(1.75, result.detectedPrice!!, 1e-9)
    }

    // --- Reject: EXACT match only ----------------------------------------------

    @Test
    fun `exact reject word recognized`() {
        val c = PetraOrderScanner.classifyTexts(listOf("رفض"))
        assertTrue(c.hasExactReject)
    }

    @Test
    fun `reject with surrounding spaces is trimmed`() {
        val c = PetraOrderScanner.classifyTexts(listOf("  رفض  "))
        assertTrue(c.hasExactReject)
    }

    @Test
    fun `substring reject phrases are NOT flagged`() {
        val c = PetraOrderScanner.classifyTexts(listOf("رفض الطلب", "رفض الطلبات"))
        assertFalse(c.hasExactReject)
    }

    @Test
    fun `scan binds the exact reject node on a real petra order card`() {
        val root = node(pkg = TEST_PACKAGE)
        val header = node(clickable = true, pkg = TEST_PACKAGE)
        val reject = node(text = "رفض")
        link(header, reject)
        link(root, header)
        link(root, node(text = "2.45 د.أ"))
        link(root, node(text = "6.5 دقيقة • 2.8 كم"))
        link(root, node(text = "قبول", clickable = true))

        val result = PetraOrderScanner.scan(root)

        assertFalse(result.isMainSettingsScreen)
        assertEquals("رفض", result.rejectButtonNode?.text?.toString())
        assertEquals(2.45, result.detectedPrice!!, 1e-9)
        assertEquals(6.5, result.detectedTimeMinutes!!, 1e-9)
    }

    @Test
    fun `scan does not bind a reject node on the waiting panel`() {
        val root = node(pkg = TEST_PACKAGE)
        link(root, node(text = "أنت متصل • بانتظار الطلبات..."))
        link(root, node(text = "تحديث"))
        link(root, node(text = "طلب تجريبي"))

        val result = PetraOrderScanner.scan(root)

        assertNull(result.rejectButtonNode)
        assertNull(result.acceptButtonNode)
    }
}