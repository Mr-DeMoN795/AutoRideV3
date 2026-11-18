package com.example.service

import com.example.automation.OrderSnapshot
import com.example.automation.PriceComparison
import com.example.automation.PriceCondition
import com.example.automation.Provider
import com.example.automation.ProviderMode
import com.example.automation.SettingsSnapshot
import com.example.automation.TimeCondition
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LastTaxiScanDiagnosticTest {
    private val matchingSettings = SettingsSnapshot(
        providerMode = ProviderMode.ALL_SUPPORTED,
        priceCondition = PriceCondition(true, PriceComparison.GREATER_OR_EQUAL, 100),
        timeCondition = TimeCondition(9),
        blockedLocations = emptySet(),
        rejectNonMatching = true,
        soundOnAccept = true,
        autoOpenMap = true
    )

    @Before fun setUp() = LastTaxiScanDiagnostics.clear()
    @After fun clear() = LastTaxiScanDiagnostics.clear()

    private fun order(provider: Provider = Provider.JEENY, price: Int? = 202, eta: Int? = 5) = OrderSnapshot(
        provider = provider,
        priceMinorUnits = price,
        etaMinutes = eta,
        pickupText = null,
        destinationText = null,
        orderIdentity = null,
        acceptAvailable = true,
        rejectAvailable = false
    )

    private fun success(provider: TaxiDiagnosticProvider = TaxiDiagnosticProvider.JEENY) =
        TaxiScanDiagnosticFactory.fromOrder(
            provider = provider,
            packageName = if (provider == TaxiDiagnosticProvider.JEENY) "me.com.easytaxista" else "com.PetraRide_Captain",
            order = order(if (provider == TaxiDiagnosticProvider.JEENY) Provider.JEENY else Provider.PETRA),
            settings = matchingSettings,
            acceptFound = true,
            rejectFound = false,
            containerFound = true,
            blocked = false,
            paymentMethod = PaymentMethodDiagnostic.CASH
        )

    @Test fun `no scan state is null`() { assertNull(LastTaxiScanDiagnostics.current) }

    @Test fun `real Jeeny scan reports JOD 2_02 and five minutes as matching`() {
        val value = success()
        assertEquals(TaxiDiagnosticProvider.JEENY, value.provider)
        assertEquals("me.com.easytaxista", value.packageName)
        assertEquals(202, value.priceMinorUnits)
        assertEquals(5, value.etaMinutes)
        assertEquals(EvidenceStatus.FOUND, value.acceptStatus)
        assertEquals(EvidenceStatus.FOUND, value.orderContainerStatus)
        assertEquals(RuleDiagnosticResult.PASS, value.priceCondition)
        assertEquals(RuleDiagnosticResult.PASS, value.etaCondition)
        assertEquals(RuleDiagnosticResult.PASS, value.matcherResult)
    }

    @Test fun `Petra scan reports provider and complete evidence`() {
        val value = success(TaxiDiagnosticProvider.PETRA)
        assertEquals(TaxiDiagnosticProvider.PETRA, value.provider)
        assertEquals(DiagnosticStatus.COMPLETE, value.scanStatus)
    }

    @Test fun `missing required price has specific failure`() {
        val value = failed(price = null)
        assertEquals(TaxiScanFailureReason.PRICE_NOT_FOUND, value.failureReason)
        assertEquals(RuleDiagnosticResult.NOT_EVALUATED, value.matcherResult)
    }

    @Test fun `missing ETA has specific failure`() {
        val value = failed(eta = null)
        assertEquals(TaxiScanFailureReason.ETA_NOT_FOUND, value.failureReason)
    }

    @Test fun `missing accept has specific failure`() {
        val value = failed(accept = false)
        assertEquals(TaxiScanFailureReason.ACCEPT_NOT_FOUND, value.failureReason)
    }

    @Test fun `missing container has specific failure`() {
        val value = failed(container = false)
        assertEquals(TaxiScanFailureReason.ORDER_CONTAINER_NOT_FOUND, value.failureReason)
    }

    @Test fun `conditions failure is exposed without changing matcher`() {
        val value = TaxiScanDiagnosticFactory.fromOrder(
            TaxiDiagnosticProvider.JEENY, "me.com.easytaxista", order(price = 50), matchingSettings,
            true, false, true, false, PaymentMethodDiagnostic.NOT_FOUND
        )
        assertEquals(RuleDiagnosticResult.FAIL, value.matcherResult)
        assertEquals(TaxiScanFailureReason.CONDITIONS_NOT_MATCHED, value.failureReason)
    }

    @Test fun `disabled rules are not required`() {
        val settings = SettingsSnapshot(
            providerMode = ProviderMode.ALL_SUPPORTED,
            priceCondition = PriceCondition(false, PriceComparison.GREATER_OR_EQUAL, null),
            timeCondition = TimeCondition(null),
            blockedLocations = emptySet(),
            rejectNonMatching = true,
            soundOnAccept = true,
            autoOpenMap = true
        )
        val value = TaxiScanDiagnosticFactory.fromOrder(
            TaxiDiagnosticProvider.JEENY, "me.com.easytaxista", order(price = null, eta = null), settings,
            true, false, true, false, PaymentMethodDiagnostic.NOT_FOUND
        )
        assertEquals(RuleDiagnosticResult.NOT_REQUIRED, value.priceCondition)
        assertEquals(RuleDiagnosticResult.NOT_REQUIRED, value.etaCondition)
        assertEquals(RuleDiagnosticResult.PASS, value.matcherResult)
    }

    @Test fun `cash exact labels are recognized`() {
        listOf("Cash", "cash payment", "نقدي", "كاش").forEach {
            assertEquals(PaymentMethodDiagnostic.CASH, PaymentMethodDiagnostics.detect(null, it, null))
        }
    }

    @Test fun `card exact labels are recognized`() {
        listOf("Card", "Visa", "Mastercard", "بطاقة", "فيزا").forEach {
            assertEquals(PaymentMethodDiagnostic.CARD, PaymentMethodDiagnostics.detect(null, it, null))
        }
    }

    @Test fun `safe payment resource suffixes are recognized`() {
        assertEquals(PaymentMethodDiagnostic.CASH, PaymentMethodDiagnostics.detect("pkg:id/cash_payment", null, null))
        assertEquals(PaymentMethodDiagnostic.CARD, PaymentMethodDiagnostics.detect("pkg:id/card_payment", null, null))
    }

    @Test fun `vague substrings are not recognized`() {
        assertEquals(PaymentMethodDiagnostic.NOT_FOUND, PaymentMethodDiagnostics.detect(null, "cashmere street", null))
        assertEquals(PaymentMethodDiagnostic.NOT_FOUND, PaymentMethodDiagnostics.detect(null, "discard", null))
    }

    @Test fun `conflicting payment evidence is noncommittal`() {
        assertEquals(
            PaymentMethodDiagnostic.NOT_FOUND,
            PaymentMethodDiagnostics.merge(PaymentMethodDiagnostic.CASH, PaymentMethodDiagnostic.CARD)
        )
        val accumulator = PaymentMethodAccumulator()
        accumulator.observe(PaymentMethodDiagnostic.CASH)
        accumulator.observe(PaymentMethodDiagnostic.CARD)
        accumulator.observe(PaymentMethodDiagnostic.CASH)
        assertEquals(PaymentMethodDiagnostic.NOT_FOUND, accumulator.value)
    }

    @Test fun `payment has zero influence on matcher result`() {
        val cash = success().matcherResult
        val card = TaxiScanDiagnosticFactory.fromOrder(
            TaxiDiagnosticProvider.JEENY, "me.com.easytaxista", order(), matchingSettings,
            true, false, true, false, PaymentMethodDiagnostic.CARD
        ).matcherResult
        assertEquals(cash, card)
    }

    @Test fun `latest scan replaces previous scan without history`() {
        val first = success()
        val second = success(TaxiDiagnosticProvider.PETRA)
        LastTaxiScanDiagnostics.record(first)
        LastTaxiScanDiagnostics.record(second)
        assertSame(second, LastTaxiScanDiagnostics.current)
        assertSame(second, LastTaxiScanDiagnostics.state.value)
    }

    @Test fun `click routes retain actual attempt outcomes`() {
        LastTaxiScanDiagnostics.record(success())
        LastTaxiScanDiagnostics.update { it.copy(directClick = ClickDiagnosticResult.FAILED, ancestorClick = ClickDiagnosticResult.SUCCESS, finalAction = FinalTaxiActionDiagnostic.ACCEPT) }
        val value = LastTaxiScanDiagnostics.current!!
        assertEquals(ClickDiagnosticResult.FAILED, value.directClick)
        assertEquals(ClickDiagnosticResult.SUCCESS, value.ancestorClick)
        assertEquals(ClickDiagnosticResult.NOT_TRIED, value.gestureClick)
        assertEquals(FinalTaxiActionDiagnostic.ACCEPT, value.finalAction)
    }

    @Test fun `all click failures retain none and gesture failure`() {
        LastTaxiScanDiagnostics.record(success().copy(
            directClick = ClickDiagnosticResult.FAILED,
            ancestorClick = ClickDiagnosticResult.FAILED,
            gestureClick = ClickDiagnosticResult.FAILED,
            finalAction = FinalTaxiActionDiagnostic.NONE,
            failureReason = TaxiScanFailureReason.GESTURE_CLICK_FAILED
        ))
        assertEquals(TaxiScanFailureReason.GESTURE_CLICK_FAILED, LastTaxiScanDiagnostics.current!!.failureReason)
    }

    @Test fun `copy report contains diagnostic fields and formatted values`() {
        val report = LastTaxiScanDiagnostics.generateReport(success().copy(priceSource = PriceSourceDiagnostic.EXACT_FARE_ID))
        assertTrue(report.contains("Provider: Jeeny"))
        assertTrue(report.contains("Price: 2.02 JOD"))
        assertTrue(report.contains("ETA: 5 min"))
        assertTrue(report.contains("Payment: CASH"))
        assertTrue(report.contains("Price Source: EXACT_FARE_ID"))
        assertTrue(report.contains("Matcher: PASS"))
    }

    @Test fun `copy report cannot contain passenger or location payloads`() {
        val report = LastTaxiScanDiagnostics.generateReport(success()).lowercase()
        listOf("passenger", "phone", "pickup", "destination", "street", "coordinate", "firebase", "token", "secret")
            .forEach { assertFalse("report contains $it", report.contains(it)) }
    }

    @Test fun `Service Health contains restored scan section and copy report button`() {
        val source = File("src/main/java/com/example/ui/ServiceHealthCard.kt").readText()
        assertTrue(source.contains("Last Taxi Scan"))
        assertTrue(source.contains("Copy Scan Report"))
        assertTrue(source.contains("آخر فحص للطلب"))
        assertTrue(source.contains("نسخ تقرير الفحص"))
        assertTrue(source.contains("Service Health"))
        assertTrue(source.contains("حالة الخدمة والحماية"))
    }

    private fun failed(
        accept: Boolean = true,
        price: Int? = 202,
        eta: Int? = 5,
        container: Boolean = true
    ) = TaxiScanDiagnosticFactory.failedScan(
        TaxiDiagnosticProvider.JEENY,
        "me.com.easytaxista",
        matchingSettings,
        accept,
        false,
        price,
        eta,
        container,
        PaymentMethodDiagnostic.NOT_FOUND
    )

    @Test fun `copy report includes Top Card Candidates section when populated without leaking PII`() {
        val diagnostic = success().copy(
            failureReason = TaxiScanFailureReason.REJECT_NOT_FOUND,
            topCardCandidates = listOf(
                "id=- click=Y b=[56,920,168,1032]",
                "id=btn_close click=Y b=[56,920,168,1032] lbl=\"close\""
            )
        )
        val report = LastTaxiScanDiagnostics.generateReport(diagnostic)
        assertTrue(report.contains("Top Card Candidates:"))
        assertTrue(report.contains("- id=- click=Y b=[56,920,168,1032]"))
        assertTrue(report.contains("- id=btn_close click=Y b=[56,920,168,1032] lbl=\"close\""))
        val lower = report.lowercase()
        listOf("passenger", "phone", "pickup", "destination", "street", "coordinate", "firebase", "token", "secret")
            .forEach { assertFalse("report contains $it", lower.contains(it)) }
    }
}
