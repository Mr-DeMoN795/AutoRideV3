package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.BatteryOptimizationStatus
import com.example.service.DiagnosticSnapshot
import com.example.service.ClickDiagnosticResult
import com.example.service.EvidenceStatus
import com.example.service.LastTaxiScanDiagnostic
import com.example.service.LastTaxiScanDiagnostics
import com.example.service.JeenyAccessibilityTreeDiagnostics
import com.example.service.RuleDiagnosticResult
import com.example.service.ServiceDiagnostics
import com.example.service.ServiceHealth
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val HealthCardDark = Color(0xFF151B20)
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
    var taxiDiagnostic by remember { mutableStateOf(LastTaxiScanDiagnostics.current) }
    var jeenyTree by remember { mutableStateOf(JeenyAccessibilityTreeDiagnostics.current) }
    var isJeenyTreeExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            try {
                snapshot = ServiceDiagnostics.capture(context)
                taxiDiagnostic = LastTaxiScanDiagnostics.current
                if (com.example.BuildConfig.DEBUG) {
                    jeenyTree = JeenyAccessibilityTreeDiagnostics.current
                }
            } catch (_: Throwable) {
                // Fail-open: keep current or null
            }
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
                text = t("صحة الخدمة", "Service Health"),
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = t("حالة الفحص المباشر للنظام", "Live diagnostic status"),
                color = HealthMuted,
                fontSize = 11.sp
            )

            val currentSnapshot = snapshot
            if (currentSnapshot == null) {
                Text(
                    text = t("الحالة غير متوفرة", "Status unavailable"),
                    color = HealthDanger,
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
                        modifier = Modifier.fillMaxWidth(),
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
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(HealthGold)
                    ) {
                        Text(
                            text = t("إعدادات البطارية", "Battery Settings"),
                            color = Color(0xFF0F141A),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (!currentSnapshot.keepAliveRunning) {
                    Text(
                        text = t(
                            "خدمة الحماية لا تعمل. أعد فتح AutoRide إذا استمرت المشكلة.",
                            "Protection service is not running. Reopen AutoRide if the issue continues."
                        ),
                        color = HealthWarning,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }

                Text(
                    text = t("آخر فحص للطلب", "Last Taxi Scan"),
                    color = HealthGold,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 4.dp)
                )

                val currentTaxiDiagnostic = taxiDiagnostic
                if (currentTaxiDiagnostic == null) {
                    Text(
                        text = t("لم يتم تسجيل أي فحص للطلبات بعد", "No taxi scan recorded yet."),
                        color = HealthMuted,
                        fontSize = 12.sp
                    )
                } else {
                    LastTaxiScanRows(currentTaxiDiagnostic, isArabic)
                }

                // Copy latest taxi scan report
                OutlinedButton(
                    onClick = {
                        try {
                            val report = LastTaxiScanDiagnostics.generateReport()
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("AutoRide Diagnostics", report))
                            Toast.makeText(
                                context,
                                t("تم نسخ تقرير الفحص", "Scan report copied"),
                                Toast.LENGTH_SHORT
                            ).show()
                        } catch (_: Throwable) {}
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, Color(0xFF28323A))
                ) {
                    Text(
                        text = t("نسخ تقرير الفحص", "Copy Scan Report"),
                        color = Color.White,
                        fontSize = 13.sp
                    )
                }

                if (com.example.BuildConfig.DEBUG) {
                    Text(
                        text = t("شجرة إمكانية الوصول لـ Jeeny", "Jeeny Accessibility Tree"),
                        color = HealthGold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    val currentTree = jeenyTree
                    HealthStatusRow(
                        t("الحالة", "Status"),
                        if (currentTree == null) t("لم يتم الالتقاط", "Not Captured") else t("تم الالتقاط", "Captured"),
                        if (currentTree == null) HealthMuted else HealthSuccess
                    )
                    if (currentTree == null) {
                        Text(
                            text = t("لم يتم التقاط شجرة جيني بعد", "No Jeeny tree captured yet."),
                            color = HealthMuted,
                            fontSize = 12.sp
                        )
                    } else {
                        val capturedTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
                            .format(Date(currentTree.capturedAtMs))
                        HealthStatusRow(t("الحزمة", "Package"), currentTree.packageName, HealthMuted)
                        HealthStatusRow(t("وقت الالتقاط", "Captured"), capturedTime, HealthMuted)
                        HealthStatusRow(t("العقد", "Nodes"), currentTree.nodes.size.toString(), Color.White)
                        HealthStatusRow(
                            t("مقتطعة", "Truncated"),
                            if (currentTree.truncated) t("نعم", "YES") else t("لا", "NO"),
                            if (currentTree.truncated) HealthWarning else HealthSuccess
                        )
                    }
                    Text(
                        text = t(
                            "تنبيه الخصوصية: قد تحتوي الشجرة على بيانات الراكب والموقع والرحلة. يتم إخفاء حقول كلمات المرور.",
                            "Privacy: the tree may contain passenger, location, and trip details. Password fields are redacted."
                        ),
                        color = HealthWarning,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                    OutlinedButton(
                        onClick = { isJeenyTreeExpanded = !isJeenyTreeExpanded },
                        enabled = currentTree != null,
                        modifier = Modifier.fillMaxWidth(),
                        border = BorderStroke(1.dp, Color(0xFF28323A))
                    ) {
                        Text(
                            text = if (isJeenyTreeExpanded) t("إخفاء الشجرة", "Hide Tree View") else t("عرض الشجرة", "Tree View"),
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                    if (isJeenyTreeExpanded && currentTree != null) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState())
                                .padding(8.dp)
                        ) {
                            SelectionContainer {
                                Text(
                                    text = JeenyAccessibilityTreeDiagnostics.generateReport(currentTree),
                                    color = Color.White,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    val report = JeenyAccessibilityTreeDiagnostics.generateReport(currentTree)
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("Jeeny Accessibility Tree", report))
                                    Toast.makeText(
                                        context,
                                        t("تم نسخ شجرة إمكانية الوصول لـ Jeeny", "Jeeny accessibility tree copied"),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } catch (_: Throwable) {}
                            },
                            enabled = currentTree != null,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, Color(0xFF28323A))
                        ) {
                            Text(t("نسخ الشجرة", "Copy Tree"), color = Color.White, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                JeenyAccessibilityTreeDiagnostics.clear()
                                jeenyTree = null
                                isJeenyTreeExpanded = false
                            },
                            enabled = currentTree != null,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, Color(0xFF28323A))
                        ) {
                            Text(t("مسح الشجرة", "Clear Tree"), color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LastTaxiScanRows(diagnostic: LastTaxiScanDiagnostic, isArabic: Boolean) {
    fun t(ar: String, en: String) = if (isArabic) ar else en
    fun words(value: Enum<*>) = value.name.replace('_', ' ')
    fun evidenceColor(value: EvidenceStatus) = when (value) {
        EvidenceStatus.FOUND -> HealthSuccess
        EvidenceStatus.NOT_FOUND -> HealthMuted
        EvidenceStatus.NOT_REQUIRED -> HealthMuted
    }
    fun ruleColor(value: RuleDiagnosticResult) = when (value) {
        RuleDiagnosticResult.PASS -> HealthSuccess
        RuleDiagnosticResult.FAIL -> HealthDanger
        RuleDiagnosticResult.NOT_EVALUATED, RuleDiagnosticResult.NOT_REQUIRED -> HealthMuted
    }
    fun clickColor(value: ClickDiagnosticResult) = when (value) {
        ClickDiagnosticResult.SUCCESS -> HealthSuccess
        ClickDiagnosticResult.FAILED -> HealthDanger
        ClickDiagnosticResult.NOT_TRIED -> HealthMuted
    }
    fun yesNo(value: Boolean?) = when (value) {
        true -> t("نعم", "YES")
        false -> t("لا", "NO")
        null -> t("لم يفحص", "NOT CHECKED")
    }
    val price = diagnostic.priceMinorUnits?.let { String.format(Locale.US, "%.2f JOD", it / 100.0) }
        ?: t("غير موجود", "NOT FOUND")
    val eta = diagnostic.etaMinutes?.let { t("$it دقيقة", "$it min") } ?: t("غير موجود", "NOT FOUND")
    val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(diagnostic.timestampMs))

    HealthStatusRow(t("المزود", "Provider"), diagnostic.provider?.name ?: "—", Color.White)
    HealthStatusRow(t("الحزمة", "Package"), diagnostic.packageName ?: "—", HealthMuted)
    HealthStatusRow(t("الفحص", "Scan"), words(diagnostic.scanStatus), if (diagnostic.scanStatus.name == "FAILED") HealthDanger else HealthSuccess)
    HealthStatusRow(t("قبول", "Accept"), words(diagnostic.acceptStatus), evidenceColor(diagnostic.acceptStatus))
    HealthStatusRow(t("رفض", "Reject"), words(diagnostic.rejectStatus), evidenceColor(diagnostic.rejectStatus))
    HealthStatusRow(t("السعر", "Price"), price, if (diagnostic.priceFound) HealthSuccess else HealthMuted)
    HealthStatusRow(t("الوقت", "ETA"), eta, if (diagnostic.etaFound) HealthSuccess else HealthMuted)
    HealthStatusRow(t("الدفع", "Payment"), words(diagnostic.paymentMethod), if (diagnostic.paymentMethod.name == "NOT_FOUND") HealthMuted else HealthSuccess)
    HealthStatusRow(t("حاوية الطلب", "Container"), words(diagnostic.orderContainerStatus), evidenceColor(diagnostic.orderContainerStatus))
    HealthStatusRow(t("بوابة الحزمة", "Package Gate"), words(diagnostic.packageGate), ruleColor(diagnostic.packageGate))
    HealthStatusRow(t("شرط السعر", "Price Rule"), words(diagnostic.priceCondition), ruleColor(diagnostic.priceCondition))
    HealthStatusRow(t("شرط الوقت", "ETA Rule"), words(diagnostic.etaCondition), ruleColor(diagnostic.etaCondition))
    HealthStatusRow(t("الموقع المحظور", "Blocked Location"), words(diagnostic.blockedLocationCheck), ruleColor(diagnostic.blockedLocationCheck))
    HealthStatusRow(t("المطابقة", "Matcher"), words(diagnostic.matcherResult), ruleColor(diagnostic.matcherResult))
    HealthStatusRow(t("الهدف ظاهر", "Target Visible"), yesNo(diagnostic.targetVisible), if (diagnostic.targetVisible == true) HealthSuccess else HealthMuted)
    HealthStatusRow(t("الهدف مفعل", "Target Enabled"), yesNo(diagnostic.targetEnabled), if (diagnostic.targetEnabled == true) HealthSuccess else HealthMuted)
    HealthStatusRow(t("الحدود", "Bounds"), if (diagnostic.targetBoundsValid == true) t("صالحة", "VALID") else if (diagnostic.targetBoundsValid == false) t("غير صالحة", "INVALID") else t("لم تفحص", "NOT CHECKED"), if (diagnostic.targetBoundsValid == true) HealthSuccess else HealthMuted)
    HealthStatusRow(t("النقر المباشر", "Direct Click"), words(diagnostic.directClick), clickColor(diagnostic.directClick))
    HealthStatusRow(t("نقر العنصر الأب", "Ancestor Click"), words(diagnostic.ancestorClick), clickColor(diagnostic.ancestorClick))
    HealthStatusRow(t("نقرة الإيماءة", "Gesture Click"), words(diagnostic.gestureClick), clickColor(diagnostic.gestureClick))
    HealthStatusRow(t("النتيجة النهائية", "Final Result"), words(diagnostic.finalAction), if (diagnostic.finalAction.name == "NONE") HealthMuted else HealthSuccess)
    HealthStatusRow(t("سبب الفشل", "Failure Reason"), words(diagnostic.failureReason), if (diagnostic.failureReason.name == "NONE") HealthSuccess else HealthDanger)
    HealthStatusRow(t("الوقت", "Time"), time, HealthMuted)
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
            .heightIn(min = 36.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = statusText,
            color = statusColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold
        )
    }
}
