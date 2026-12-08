package com.example.service

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.app.NotificationManagerCompat

enum class ProtectionIssueType {
    ACCESSIBILITY,
    OVERLAY,
    BATTERY_UNRESTRICTED,
    BRAND_PROTECTION,
    NOTIFICATIONS
}

data class ProtectionIssue(
    val type: ProtectionIssueType,
    val titleAr: String,
    val titleEn: String,
    val descriptionAr: String,
    val descriptionEn: String,
    val fixHintAr: String,
    val fixHintEn: String,
    val isCritical: Boolean = true
) {
    fun localizedTitle(isArabic: Boolean): String = if (isArabic) titleAr else titleEn
    fun localizedDescription(isArabic: Boolean): String = if (isArabic) descriptionAr else descriptionEn
    fun localizedFixHint(isArabic: Boolean): String = if (isArabic) fixHintAr else fixHintEn

    fun executeDirectFix(context: Context) {
        when (type) {
            ProtectionIssueType.BATTERY_UNRESTRICTED -> {
                DeviceProtectionHelper.requestBatteryOptimizationExemption(context)
            }
            ProtectionIssueType.ACCESSIBILITY -> {
                try {
                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    })
                } catch (_: Exception) {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            ).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                        )
                    } catch (_: Exception) {}
                }
            }
            ProtectionIssueType.OVERLAY -> {
                try {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    try {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        })
                    } catch (_: Exception) {
                        try {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                ).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                            )
                        } catch (_: Exception) {}
                    }
                }
            }
            ProtectionIssueType.BRAND_PROTECTION -> {
                DeviceProtectionHelper.openBrandProtectionSettings(context)
            }
            ProtectionIssueType.NOTIFICATIONS -> {
                try {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                    } else {
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}")
                        ).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            ).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                            }
                        )
                    } catch (_: Exception) {}
                }
            }
        }
    }
}

object ProtectionHealthMonitor {

    fun isAccessibilityHealthy(context: Context): Boolean {
        return try {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabledServices = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK) ?: emptyList()
            val serviceListed = enabledServices.any {
                it.resolveInfo?.serviceInfo?.packageName == context.packageName
            }

            serviceListed || ProductShellAccessibilityService.isServiceRunning
        } catch (_: Throwable) {
            ProductShellAccessibilityService.isServiceRunning
        }
    }

    fun isOverlayHealthy(context: Context): Boolean {
        return Settings.canDrawOverlays(context)
    }

    fun isBatteryUnrestrictedHealthy(context: Context): Boolean {
        return DeviceProtectionHelper.isBatteryOptimizationExempt(context)
    }

    fun isBrandProtectionHealthy(context: Context): Boolean {
        return if (DeviceProtectionHelper.hasBrandSpecificOptimization()) {
            DeviceProtectionHelper.isBrandProtectionConfigured(context)
        } else {
            true
        }
    }

    fun isNotificationsHealthy(context: Context): Boolean {
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    fun createIssue(type: ProtectionIssueType, context: Context): ProtectionIssue {
        return when (type) {
            ProtectionIssueType.BATTERY_UNRESTRICTED -> ProtectionIssue(
                type = type,
                titleAr = "إعدادات البطارية ليست (غير مقيد)",
                titleEn = "Battery Optimization is Restricting App",
                descriptionAr = "النظام يقوم بوضع قيود على البطارية لتطبيق اوتو رايد، مما يتسبب في إيقاف البرنامج في الخلفية وفقدان الطلبات.",
                descriptionEn = "Android battery saver is restricting Auto Ride, causing the automation to be frozen or stopped in the background.",
                fixHintAr = "اضغط على 'إصلاح الآن' واختر وضع 'غير مقيد' (Unrestricted) أو 'بدون قيود' للسماح بالعمل الدائم.",
                fixHintEn = "Tap 'Fix Now' and select 'Unrestricted' battery mode to keep Auto Ride active continuously.",
                isCritical = true
            )
            ProtectionIssueType.ACCESSIBILITY -> ProtectionIssue(
                type = type,
                titleAr = "خدمة إمكانية الوصول غير متصلة",
                titleEn = "Accessibility Service Disconnected",
                descriptionAr = "خدمة إمكانية الوصول تم إيقافها أو فصلها بواسطة النظام، ولا يمكن للتطبيق قراءة الشاشة أو قبول الطلبات.",
                descriptionEn = "The Accessibility Service was disabled or disconnected by Android. The app cannot inspect orders or auto-accept without it.",
                fixHintAr = "اضغط على 'إصلاح الآن' وقم بإيقاف الخدمة ثم إعادة تشغيلها من إعدادات النظام.",
                fixHintEn = "Tap 'Fix Now' and toggle Auto Ride Accessibility Service OFF then ON again in Settings.",
                isCritical = true
            )
            ProtectionIssueType.OVERLAY -> ProtectionIssue(
                type = type,
                titleAr = "تم إلغاء إذن الظهور فوق التطبيقات",
                titleEn = "Display Over Apps Permission Lost",
                descriptionAr = "التطبيق يحتاج إذن الظهور فوق التطبيقات لعرض مؤشر التشغيل والتفاعل مع تطبيقات التكسي.",
                descriptionEn = "Display Over Other Apps permission is required to present the floating controller and interact with taxi apps.",
                fixHintAr = "اضغط على 'إصلاح الآن' وفعّل خيار 'السماح بالظهور فوق التطبيقات الأخرى'.",
                fixHintEn = "Tap 'Fix Now' and turn ON 'Allow display over other apps'.",
                isCritical = true
            )
            ProtectionIssueType.BRAND_PROTECTION -> {
                val brand = DeviceProtectionHelper.getDeviceBrand()
                val brandName = DeviceProtectionHelper.getBrandProtectionTitle(brand, false)
                ProtectionIssue(
                    type = type,
                    titleAr = "حماية الجهاز من إغلاق التطبيقات غير مفعلة",
                    titleEn = "$brandName Not Configured",
                    descriptionAr = "نظام هاتفك يحتوي على حماية صارمة لإغلاق البرامج في الخلفية. يجب تفعيل التشغيل التلقائي وقفل التطبيق.",
                    descriptionEn = "Your device manufacturer's power manager may close Auto Ride in the background unless auto-start is granted.",
                    fixHintAr = DeviceProtectionHelper.getBrandProtectionDescription(brand, true),
                    fixHintEn = DeviceProtectionHelper.getBrandProtectionDescription(brand, false),
                    isCritical = false
                )
            }
            ProtectionIssueType.NOTIFICATIONS -> ProtectionIssue(
                type = type,
                titleAr = "إشعارات التطبيق معطلة",
                titleEn = "App Notifications Disabled",
                descriptionAr = "الإشعارات معطلة، مما يمنع تنبيهك عند قبول الطلبات أو توقف الخدمة في الخلفية.",
                descriptionEn = "Notifications are disabled. The app cannot alert you of accepted rides or background status.",
                fixHintAr = "اضغط على 'إصلاح الآن' وفعّل الإشعارات للتطبيق.",
                fixHintEn = "Tap 'Fix Now' and enable notifications for Auto Ride.",
                isCritical = false
            )
        }
    }

    /**
     * Evaluates all failing protection issues.
     */
    fun evaluate(context: Context): List<ProtectionIssue> {
        val issues = mutableListOf<ProtectionIssue>()
        if (!isAccessibilityHealthy(context)) {
            issues.add(createIssue(ProtectionIssueType.ACCESSIBILITY, context))
        }
        if (!isOverlayHealthy(context)) {
            issues.add(createIssue(ProtectionIssueType.OVERLAY, context))
        }
        if (!isBatteryUnrestrictedHealthy(context)) {
            issues.add(createIssue(ProtectionIssueType.BATTERY_UNRESTRICTED, context))
        }
        if (!isBrandProtectionHealthy(context)) {
            issues.add(createIssue(ProtectionIssueType.BRAND_PROTECTION, context))
        }
        if (!isNotificationsHealthy(context)) {
            issues.add(createIssue(ProtectionIssueType.NOTIFICATIONS, context))
        }
        return issues
    }

    /**
     * Evaluates whether any critical permission/protection is missing or glitched.
     * Returns the first critical issue, or null if all critical protections are active.
     */
    fun evaluateCritical(context: Context): ProtectionIssue? {
        if (!isAccessibilityHealthy(context)) {
            return createIssue(ProtectionIssueType.ACCESSIBILITY, context)
        }
        if (!isOverlayHealthy(context)) {
            return createIssue(ProtectionIssueType.OVERLAY, context)
        }
        if (!isBatteryUnrestrictedHealthy(context)) {
            return createIssue(ProtectionIssueType.BATTERY_UNRESTRICTED, context)
        }
        return null
    }
}
