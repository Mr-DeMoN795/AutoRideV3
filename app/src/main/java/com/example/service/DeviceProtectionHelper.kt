package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log

enum class DeviceBrand {
    XIAOMI,
    HONOR,
    HUAWEI,
    SAMSUNG,
    OPPO,
    VIVO,
    STANDARD
}

object DeviceProtectionHelper {

    private const val TAG = "DeviceProtectionHelper"

    fun getDeviceBrand(): DeviceBrand {
        val manufacturer = (Build.MANUFACTURER ?: "").lowercase(java.util.Locale.ROOT)
        val brand = (Build.BRAND ?: "").lowercase(java.util.Locale.ROOT)
        return when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") ||
                manufacturer.contains("poco") || brand.contains("poco") -> DeviceBrand.XIAOMI
            manufacturer.contains("honor") || brand.contains("honor") -> DeviceBrand.HONOR
            manufacturer.contains("huawei") || brand.contains("huawei") -> DeviceBrand.HUAWEI
            manufacturer.contains("samsung") || brand.contains("samsung") -> DeviceBrand.SAMSUNG
            manufacturer.contains("oppo") || manufacturer.contains("realme") ||
                manufacturer.contains("oneplus") || brand.contains("oppo") ||
                brand.contains("realme") || brand.contains("oneplus") -> DeviceBrand.OPPO
            manufacturer.contains("vivo") || manufacturer.contains("iqoo") ||
                brand.contains("vivo") || brand.contains("iqoo") -> DeviceBrand.VIVO
            else -> DeviceBrand.STANDARD
        }
    }

    fun isHuaweiOrHonor(): Boolean {
        val brand = getDeviceBrand()
        return brand == DeviceBrand.HUAWEI || brand == DeviceBrand.HONOR
    }

    private const val PREFS_NAME = "taxi_clicker_prefs"
    private const val KEY_HUAWEI_CONFIGURED = "huawei_launch_manually_configured"

    fun isBrandProtectionConfigured(context: Context): Boolean {
        if (isHuaweiOrHonor()) {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_HUAWEI_CONFIGURED, false)
        }
        return isBatteryOptimizationExempt(context)
    }

    fun setBrandProtectionConfigured(context: Context, configured: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HUAWEI_CONFIGURED, configured)
            .apply()
    }

    fun isBatteryOptimizationExempt(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        return try {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        } catch (_: Throwable) {
            false
        }
    }

    @Volatile
    private var batteryAutoSelectExpiryMs: Long = 0L

    fun armBatteryAutoSelect(durationMs: Long = 45_000L) {
        batteryAutoSelectExpiryMs = android.os.SystemClock.elapsedRealtime() + durationMs
    }

    fun isBatteryAutoSelectArmed(): Boolean {
        return android.os.SystemClock.elapsedRealtime() <= batteryAutoSelectExpiryMs
    }

    fun disarmBatteryAutoSelect() {
        batteryAutoSelectExpiryMs = 0L
    }

    @SuppressLint("BatteryLife")
    fun requestBatteryOptimizationExemption(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true

        armBatteryAutoSelect(45_000L)

        val isArabic = try {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val defaultLang = if ((context.resources.configuration.locales.get(0)?.language ?: java.util.Locale.getDefault().language).startsWith("ar")) "ar" else "en"
            (prefs.getString("app_lang", defaultLang) ?: defaultLang) == "ar"
        } catch (_: Throwable) {
            false
        }

        try {
            val toastMsg = if (isArabic) {
                "اختر وضع 'غير مقيد' (Unrestricted) لضمان استمرار عمل التطبيق في الخلفية"
            } else {
                "Select 'Unrestricted' battery mode to keep Auto Ride active"
            }
            android.widget.Toast.makeText(context.applicationContext, toastMsg, android.widget.Toast.LENGTH_LONG).show()
        } catch (_: Throwable) {}

        val pkg = context.packageName
        val intents = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$pkg")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            },
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            },
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$pkg")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
        )
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (t: Throwable) {
                Log.d(TAG, "Battery intent failed: ${t.message}")
            }
        }
        disarmBatteryAutoSelect()
        return false
    }

    fun hasBrandSpecificOptimization(): Boolean =
        getDeviceBrand() != DeviceBrand.STANDARD

    fun getBrandProtectionTitle(brand: DeviceBrand, isArabic: Boolean): String = when (brand) {
        DeviceBrand.XIAOMI -> if (isArabic) "التشغيل التلقائي (شاومي / بوكو)" else "Auto-start (Xiaomi / POCO)"
        DeviceBrand.HONOR -> if (isArabic) "إدارة تشغيل التطبيقات (هونر)" else "App Launch (Honor / MagicOS)"
        DeviceBrand.HUAWEI -> if (isArabic) "إدارة تشغيل التطبيقات (هواوي)" else "App Launch (Huawei)"
        DeviceBrand.SAMSUNG -> if (isArabic) "حدود الخلفية (سامسونج)" else "Background Limits (Samsung)"
        DeviceBrand.OPPO -> if (isArabic) "بدء التشغيل التلقائي (أوبو / ريلمي)" else "Auto-start (Oppo / Realme)"
        DeviceBrand.VIVO -> if (isArabic) "إدارة الخلفية (فيفو)" else "Background Manager (Vivo)"
        DeviceBrand.STANDARD -> if (isArabic) "إعدادات التطبيق" else "App Settings"
    }

    fun getBrandProtectionDescription(brand: DeviceBrand, isArabic: Boolean): String = when (brand) {
        DeviceBrand.XIAOMI -> if (isArabic) {
            "فعّل 'التشغيل التلقائي' و 'بدء التشغيل في الخلفية' لمنع النظام من تجميد الخدمة أثناء العمل."
        } else {
            "Enable 'Auto-start' and 'Run in background' to prevent the system from freezing AutoRide."
        }
        DeviceBrand.HONOR -> if (isArabic) {
            "أوقف 'الإدارة التلقائية' وفعّل الخيارات الثلاثة: (تشغيل تلقائي، تشغيل ثانوي، والعمل بالخلفية)."
        } else {
            "Disable 'Manage Automatically' and enable: Auto-launch, Secondary launch, and Run in background."
        }
        DeviceBrand.HUAWEI -> if (isArabic) {
            "أوقف 'الإدارة التلقائية' وفعّل (تشغيل تلقائي، تشغيل ثانوي، والعمل بالخلفية)."
        } else {
            "Disable 'Manage Automatically' and enable: Auto-launch, Secondary launch, and Run in background."
        }
        DeviceBrand.SAMSUNG -> if (isArabic) {
            "أضف AutoRide إلى قائمة 'تطبيقات لا تدخل وضع السكون أبداً' لمنع توقف الخدمة."
        } else {
            "Add AutoRide to 'Never Sleeping Apps' to keep it active."
        }
        DeviceBrand.OPPO -> if (isArabic) {
            "اسمح لـ AutoRide ببدء التشغيل في الخلفية لتفادي التوقف."
        } else {
            "Allow AutoRide to run in background to prevent service disconnects."
        }
        DeviceBrand.VIVO -> if (isArabic) {
            "اسمح بارتفاع استهلاك الطاقة في الخلفية لتشغيل مستمر."
        } else {
            "Allow high background power consumption for continuous operation."
        }
        DeviceBrand.STANDARD -> if (isArabic) {
            "تأكد من السماح للتطبيق بالعمل في الخلفية دون قيود."
        } else {
            "Ensure the app is allowed to run unrestricted in the background."
        }
    }

    fun openBrandProtectionSettings(context: Context): Boolean {
        val brand = getDeviceBrand()
        val pkg = context.packageName
        val intentCandidates = mutableListOf<Intent>()

        when (brand) {
            DeviceBrand.XIAOMI -> {
                intentCandidates.add(Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
                intentCandidates.add(Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT))
            }
            DeviceBrand.HONOR -> {
                // Modern Honor MagicOS uses com.hihonor.systemmanager
                intentCandidates.add(Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.optimize.process.ProtectActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.hihonor.systemmanager", "com.hihonor.systemmanager.power.ui.HwPowerManagerActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))

                // Fallback for older EMUI-based Honor devices
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.power.ui.HwPowerManagerActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent("huawei.intent.action.HSM_BOOTAPP_MANAGER").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent("huawei.intent.action.HSM_APPLICATION_ACCESS").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.mainscreen.MainScreenActivity"))
            }
            DeviceBrand.HUAWEI -> {
                // Huawei EMUI / HarmonyOS uses com.huawei.systemmanager
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.power.ui.HwPowerManagerActivity").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent("huawei.intent.action.HSM_BOOTAPP_MANAGER").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent("huawei.intent.action.HSM_APPLICATION_ACCESS").putExtra("package_name", pkg).putExtra("packageName", pkg))
                intentCandidates.add(Intent().setClassName("com.huawei.systemmanager", "com.huawei.systemmanager.mainscreen.MainScreenActivity"))
            }
            DeviceBrand.SAMSUNG -> {
                intentCandidates.add(Intent().setClassName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"))
                intentCandidates.add(Intent().setClassName("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity"))
            }
            DeviceBrand.OPPO -> {
                intentCandidates.add(Intent().setClassName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerControlActivity"))
                intentCandidates.add(Intent().setClassName("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"))
                intentCandidates.add(Intent().setClassName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"))
                intentCandidates.add(Intent().setClassName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"))
                intentCandidates.add(Intent().setClassName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"))
            }
            DeviceBrand.VIVO -> {
                intentCandidates.add(Intent().setClassName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"))
                intentCandidates.add(Intent().setClassName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"))
            }
            DeviceBrand.STANDARD -> {}
        }

        intentCandidates.add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:$pkg")
        })

        for (intent in intentCandidates) {
            try {
                intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK
                context.startActivity(intent)
                return true
            } catch (t: Throwable) {
                Log.d(TAG, "Candidate intent failed: ${t.message}")
            }
        }
        return false
    }
}
