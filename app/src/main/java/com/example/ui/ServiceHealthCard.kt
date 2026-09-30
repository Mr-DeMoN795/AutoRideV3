package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.service.BatteryOptimizationStatus
import com.example.service.DiagnosticSnapshot
import com.example.service.ServiceDiagnostics
import com.example.service.ServiceHealth
import kotlinx.coroutines.delay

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

    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000L)
            try {
                snapshot = ServiceDiagnostics.capture(context)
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

                // Copy Diagnostic Report
                OutlinedButton(
                    onClick = {
                        try {
                            val report = ServiceDiagnostics.generateDiagnosticReport(context)
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("AutoRide Diagnostics", report))
                            Toast.makeText(
                                context,
                                t("تم نسخ تقرير الفحص", "Diagnostic report copied"),
                                Toast.LENGTH_SHORT
                            ).show()
                        } catch (_: Throwable) {}
                    },
                    modifier = Modifier.fillMaxWidth(),
                    border = BorderStroke(1.dp, Color(0xFF28323A))
                ) {
                    Text(
                        text = t("نسخ تقرير الفحص", "Copy Diagnostic Report"),
                        color = Color.White,
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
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
