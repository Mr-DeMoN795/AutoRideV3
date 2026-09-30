plugins { alias(libs.plugins.android.application) }

android {
    namespace = "com.example.mockpetra"
    compileSdk { version = release(36) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "com.example.mockpetra"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }
    sourceSets.getByName("main").res.srcDir("../testSupport/src/main/res")
    sourceSets.getByName("main").kotlin.srcDir("../testSupport/src/main/java")
    sourceSets.getByName("test").kotlin.srcDir("../testSupport/src/test/java")
    testOptions { unitTests { isIncludeAndroidResources = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
