package com.example.service

import org.junit.Assert.assertEquals
import org.junit.Test

class CurrencyHelperTest {

    @Test
    fun `arabic digits converted to english`() {
        assertEquals("0123456789", CurrencyHelper.toEnglishDigits("٠١٢٣٤٥٦٧٨٩"))
    }

    @Test
    fun `persian digits converted to english`() {
        assertEquals("0123456789", CurrencyHelper.toEnglishDigits("۰۱۲۳۴۵۶۷۸۹"))
    }

    @Test
    fun `english digits unchanged`() {
        assertEquals("0123456789", CurrencyHelper.toEnglishDigits("0123456789"))
    }

    @Test
    fun `mixed arabic persian english digits converted`() {
        assertEquals("0192837465", CurrencyHelper.toEnglishDigits("٠١٩٢٨٣٧٤٦٥"))
        assertEquals("0123456789", CurrencyHelper.toEnglishDigits("٠١۲۳٤٥۶۷٨۹"))
    }

    @Test
    fun `arabic text with price digits converted`() {
        assertEquals("السعر 45 ريال", CurrencyHelper.toEnglishDigits("السعر ٤٥ ريال"))
    }

    @Test
    fun `decimal number with arabic digits converted`() {
        assertEquals("3.50", CurrencyHelper.toEnglishDigits("٣.٥٠"))
    }

    @Test
    fun `text without digits unchanged`() {
        val input = "السعر ريال"
        assertEquals(input, CurrencyHelper.toEnglishDigits(input))
    }

    @Test
    fun `empty string unchanged`() {
        assertEquals("", CurrencyHelper.toEnglishDigits(""))
    }

    @Test
    fun `symbols and emoji unchanged`() {
        assertEquals("SR $ € £ ﷼ 🚕", CurrencyHelper.toEnglishDigits("SR $ € £ ﷼ 🚕"))
    }
}