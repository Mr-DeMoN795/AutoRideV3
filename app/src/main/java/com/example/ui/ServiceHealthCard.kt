package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.service.BatteryOptimizationStatus
import com.example.service.DiagnosticSnapshot
import com.example.service.DiagnosticStatus
import com.example.service.EvidenceStatus
import com.example.service.FinalTaxiActionDiagnostic
import com.example.service.LastTaxiScanDiagnostic
import com.example.service.LastTaxiScanDiagnostics
import com.example.service.RuleDiagnosticResult
import com.example.service.ServiceDiagnostics
import com.example.service.ServiceHealth
import com.example.service.TaxiDiagnosticProvider
import com.example.service.TaxiScanFailureReason
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val HealthCardDark = Color(0xFF151B20)
private val HealthSurfaceInner = Color(0xFF1C242B)
private val HealthGold = Color(0xFFF5B82E)
private val HealthMuted = Color(0xFF8E9BAE)
private val HealthSuccess = Color(0xFF10B981)
private val HealthDanger = Color(0xFFEF4444)
private val HealthWarning = Color(0xFFF59E0B)

@Composable
fun ServiceHealthCard(
    isArabic: Boolean,
    onAccessibilityFix: () -> Unit,
    onBatteryFix: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var snapshot by remember {
        mutableStateOf<DiagnosticSnapshot?>(
            try {
                ServiceDiagnostics.capture(context)
            } catch (_: Throwable) {
                null
            }
        )
    }
    val lastScan by LastTaxiScanDiagnostics.state.collectAsState()
    val isOverlayActive by com.example.service.ProductShellAccessibilityService.isOverlayActiveFlow.collectAsState()
    var scanReportCopied by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            try {
                snapshot = withContext(Dispatchers.IO) {
                    ServiceDiagnostics.capture(context)
                }
            } catch (_: Throwable) {
                // Fail-open: keep current or null
            }
        }
    }

    LaunchedEffect(scanReportCopied) {
        if (scanReportCopied) {
            delay(2_000L)
            scanReportCopied = false
        }
    }

    fun t(ar: String, en: String) = if (isArabic) ar else en

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(HealthCardDark),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Color(0xFF28323A))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = t("حالة الخدمة والحماية", "Service Health"),
                color = HealthGold,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )

            val currentSnapshot = snapshot
            if (currentSnapshot == null) {
                Text(
                    text = t("جاري فحص حالة النظام...", "Evaluating system health..."),
                    color = HealthMuted,
                    fontSize = 13.sp
                )
            } else {
                // 1. Accessibility Row
                HealthStatusRow(
                    label = t("إمكانية الوصول", "Accessibility"),
                    statusText = if (currentSnapshot.serviceConnected) t("✓ متصل", "✓ Connected") else t("⚠ غير متصل", "⚠ Disconnected"),
                    statusColor = if (currentSnapshot.serviceConnected) HealthSuccess else HealthDanger
                )

                // 2. Protection Service Row
                HealthStatusRow(
                    label = t("خدمة الحماية", "Protection Service"),
                    statusText = if (currentSnapshot.keepAliveRunning) t("✓ تعمل", "✓ Running") else t("⚠ متوقفة", "⚠ Not Running"),
                    statusColor = if (currentSnapshot.keepAliveRunning) HealthSuccess else HealthWarning
                )

                // 3. Taxi Event Activity Row
                val (pipelineText, pipelineColor) = when (currentSnapshot.healthClassification) {
                    ServiceHealth.HealthState.CONNECTED_ACTIVE -> Pair(t("✓ نشطة", "✓ Active"), HealthSuccess)
                    ServiceHealth.HealthState.CONNECTED_IDLE -> Pair(t("خاملة", "Idle"), HealthWarning)
                    ServiceHealth.HealthState.DISCONNECTED -> Pair(t("متوقفة", "Disconnected"), HealthDanger)
                }
                HealthStatusRow(
                    label = t("نشاط أحداث تطبيق التاكسي", "Taxi Event Activity"),
                    statusText = pipelineText,
                    statusColor = pipelineColor
                )

                // 4. Battery Optimization Row
                val (batteryText, batteryColor) = when (currentSnapshot.batteryOptimizationStatus) {
                    BatteryOptimizationStatus.BatteryOptimizationState.EXEMPT -> Pair(t("✓ غير مقيد", "✓ Unrestricted"), HealthSuccess)
                    BatteryOptimizationStatus.BatteryOptimizationState.RESTRICTED -> Pair(t("⚠ مقيد", "⚠ Restricted"), HealthWarning)
                    BatteryOptimizationStatus.BatteryOptimizationState.UNKNOWN -> Pair(t("غير معروف", "Unknown"), HealthMuted)
                }
                HealthStatusRow(
                    label = t("تحسين البطارية", "Battery Optimization"),
                    statusText = batteryText,
                    statusColor = batteryColor
                )

                // Safe User Actions
                if (!currentSnapshot.serviceConnected) {
                    Button(
                        onClick = onAccessibilityFix,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("accessibility_fix_button"),
                        colors = ButtonDefaults.buttonColors(HealthGold)
                    ) {
                        Text(
                            text = t("فتح إعدادات إمكانية الوصول", "Open Accessibility Settings"),
                            color = Color(0xFF0F141A),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (currentSnapshot.batteryOptimizationStatus == BatteryOptimizationStatus.BatteryOptimizationState.RESTRICTED) {
                    Button(
                        onClick = onBatteryFix,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("battery_fix_button"),
                        colors = ButtonDefaults.buttonColors(HealthGold)
                    ) {
                        Text(
                            text = t("إعدادات البطارية", "Battery Settings"),
                            color = Color(0xFF0F141A),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (isOverlayActive && !currentSnapshot.keepAliveRunning) {
                    Text(
                        text = t(
                            "خدمة الحماية لا تعمل. أعد فتح \u2066AutoRide\u2069 إذا استمرت المشكلة.",
                            "Protection service is not running. Reopen AutoRide if the issue continues."
                        ),
                        color = HealthWarning,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 4.dp),
                color = Color(0xFF28323A)
            )

            // Last Taxi Scan section
            Text(
                text = t("آخر فحص للطلب", "Last Taxi Scan"),
                color = HealthGold,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )

            val scan = lastScan
            if (scan == null) {
                Text(
                    text = t("لم يتم تسجيل أي فحص لطلب تاكسي بعد.", "No taxi scan recorded yet."),
                    color = HealthMuted,
                    fontSize = 13.sp
                )
            } else {
                LastTaxiScanSummary(scan = scan, isArabic = isArabic)
            }

            OutlinedButton(
                onClick = {
                    val report = ServiceDiagnostics.generateDiagnosticReport(context).trimEnd() +
                        "\n\n" +
                        LastTaxiScanDiagnostics.generateReport(scan)
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    runCatching {
                        clipboard?.setPrimaryClip(ClipData.newPlainText("Auto Ride Diagnostic Report", report))
                            ?: error("ClipboardManager unavailable")
                    }.onSuccess {
                        scanReportCopied = true
                        Toast.makeText(
                            context,
                            t("تم نسخ تقرير الفحص", "Scan report copied"),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("copy_scan_report_button"),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, HealthGold.copy(alpha = 0.55f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = HealthSurfaceInner,
                    contentColor = HealthGold
                )
            ) {
                if (scanReportCopied) {
                    Icon(
                        imageVector = Icons.Default.Done,
                        contentDescription = t("تم النسخ", "Copied"),
                        tint = HealthSuccess,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_copy),
                        contentDescription = t("نسخ تقرير الفحص", "Copy Scan Report"),
                        tint = HealthGold,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (scanReportCopied) {
                        t("تم النسخ", "Copied")
                    } else {
                        t("نسخ تقرير الفحص", "Copy Scan Report")
                    },
                    color = if (scanReportCopied) HealthSuccess else HealthGold,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun LastTaxiScanSummary(
    scan: LastTaxiScanDiagnostic,
    isArabic: Boolean
) {
    fun t(ar: String, en: String) = if (isArabic) ar else en

    val providerName = when (scan.provider) {
        TaxiDiagnosticProvider.JEENY -> t("جيني (Jeeny)", "Jeeny")
        TaxiDiagnosticProvider.PETRA -> t("بترا رايد (Petra)", "Petra Ride")
        null -> t("غير معروف", "Unknown")
    }

    val (scanLabel, scanColor) = when (scan.scanStatus) {
        DiagnosticStatus.COMPLETE -> Pair(t("مكتمل", "Complete"), HealthSuccess)
        DiagnosticStatus.PARTIAL -> Pair(t("جزئي", "Partial"), HealthWarning)
        DiagnosticStatus.FAILED -> Pair(t("فشل", "Failed"), HealthDanger)
    }

    val priceLabel = scan.priceMinorUnits?.let {
        String.format(Locale.US, "%.2f JOD", it / 100.0)
    } ?: t("غير موجود", "Not Found")

    val etaLabel = scan.etaMinutes?.let {
        if (isArabic) "$it دقيقة" else "$it min"
    } ?: t("غير موجود", "Not Found")

    val acceptColor = evidenceColor(scan.acceptStatus)
    val rejectColor = evidenceColor(scan.rejectStatus)

    val (matcherLabel, matcherColor) = when (scan.matcherResult) {
        RuleDiagnosticResult.PASS -> Pair(t("مطابق", "PASS"), HealthSuccess)
        RuleDiagnosticResult.FAIL -> Pair(t("غير مطابق", "FAIL"), HealthWarning)
        RuleDiagnosticResult.NOT_EVALUATED -> Pair(t("لم يُقيّم", "Not Evaluated"), HealthMuted)
        RuleDiagnosticResult.NOT_REQUIRED -> Pair(t("غير مطلوب", "Not Required"), HealthMuted)
    }

    val (actionLabel, actionColor) = when (scan.finalAction) {
        FinalTaxiActionDiagnostic.ACCEPT -> Pair(t("قبول (Accept)", "ACCEPT"), HealthSuccess)
        FinalTaxiActionDiagnostic.REJECT -> Pair(t("رفض (Reject)", "REJECT"), HealthWarning)
        FinalTaxiActionDiagnostic.NONE -> Pair(t("لا يوجد", "NONE"), HealthMuted)
    }

    val formattedTime = remember(scan.timestampMs) {
        java.text.SimpleDateFormat("HH:mm:ss Z", Locale.US).format(java.util.Date(scan.timestampMs))
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HealthSurfaceInner, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        HealthStatusRow(t("وقت الفحص", "Scan Time"), formattedTime, HealthGold)
        HealthStatusRow(t("التطبيق", "Provider"), providerName, Color.White)
        HealthStatusRow(t("حالة الفحص", "Scan Status"), scanLabel, scanColor)
        HealthStatusRow(
            t("السعر", "Price"),
            priceLabel,
            if (scan.priceFound) HealthSuccess else HealthMuted
        )
        HealthStatusRow(
            t("الوقت المقدر", "ETA"),
            etaLabel,
            if (scan.etaFound) HealthSuccess else HealthMuted
        )
        HealthStatusRow(
            t("زر القبول", "Accept Button"),
            evidenceLabel(scan.acceptStatus, isArabic),
            acceptColor
        )
        HealthStatusRow(
            t("زر الرفض", "Reject Button"),
            evidenceLabel(scan.rejectStatus, isArabic),
            rejectColor
        )
        HealthStatusRow(t("نتيجة الشروط", "Matcher"), matcherLabel, matcherColor)
        HealthStatusRow(t("الإجراء النهائي", "Final Action"), actionLabel, actionColor)

        if (scan.failureReason != TaxiScanFailureReason.NONE) {
            HealthStatusRow(
                t("السبب", "Reason"),
                scan.failureReason.name.replace('_', ' '),
                HealthDanger
            )
        }
    }
}

private fun evidenceLabel(status: EvidenceStatus, isArabic: Boolean): String = when (status) {
    EvidenceStatus.FOUND -> if (isArabic) "✓ موجود" else "✓ Found"
    EvidenceStatus.NOT_FOUND -> if (isArabic) "✗ غير موجود" else "✗ Not Found"
    EvidenceStatus.NOT_REQUIRED -> if (isArabic) "غير مطلوب" else "Not Required"
}

private fun evidenceColor(status: EvidenceStatus): Color = when (status) {
    EvidenceStatus.FOUND -> HealthSuccess
    EvidenceStatus.NOT_FOUND -> HealthDanger
    EvidenceStatus.NOT_REQUIRED -> HealthMuted
}

@Composable
private fun HealthStatusRow(
    label: String,
    statusText: String,
    statusColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 32.dp)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = statusText,
            color = statusColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
