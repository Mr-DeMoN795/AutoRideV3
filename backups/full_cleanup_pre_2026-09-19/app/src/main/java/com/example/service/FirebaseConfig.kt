package com.example.service

/**
 * ============================================================================
 *   FIREBASE CREDENTIALS CONFIGURATION FILE
 *   Paste your Firebase project credentials here to manually configure Firebase
 *   without relying solely on the automatic google-services.json file.
 * ============================================================================
 */
object FirebaseConfig {
    // Set to true to override and use programmatic credentials pasted below
    const val USE_PROGRAMMATIC_CONFIG = false

    // Paste your Firebase web/mobile credentials here:
    const val API_KEY = "YOUR_API_KEY_HERE"
    const val PROJECT_ID = "YOUR_PROJECT_ID_HERE"
    const val APPLICATION_ID = "YOUR_MOBILE_SDK_APP_ID_HERE" // e.g. "1:119788028515:android:2dfb92bb26f754cff0ee56"
    const val STORAGE_BUCKET = "YOUR_STORAGE_BUCKET_HERE" // e.g. "tclickx-1143e.firebasestorage.app"
}
