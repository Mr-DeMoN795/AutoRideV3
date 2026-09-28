package com.example

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Base64
import java.security.MessageDigest

object SignatureHelper {
    fun printSignatureHash(context: Context) {
        try {
            val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES
                )
            }

            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                packageInfo.signingInfo?.apkContentsSigners
            } else {
                @Suppress("DEPRECATION")
                packageInfo.signatures
            }

            if (signatures != null) {
                for (sig in signatures) {
                    val md = MessageDigest.getInstance("SHA-256")
                    md.update(sig.toByteArray())
                    val hash = Base64.encodeToString(md.digest(), Base64.NO_WRAP)
                    android.util.Log.d("MY_SIGNATURE", "==================================================")
                    android.util.Log.d("MY_SIGNATURE", "YOUR CURRENT SIGNATURE HASH IS:")
                    android.util.Log.d("MY_SIGNATURE", hash)
                    android.util.Log.d("MY_SIGNATURE", "==================================================")
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MY_SIGNATURE", "Error getting signature: ${e.message}", e)
        }
    }
}
