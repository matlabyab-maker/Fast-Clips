plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    // Keep the main Kotlin source directly under app/src/main for a shallow project tree.
    sourceSets["main"].java.srcDir("src/main")
    namespace = "com.fastclips.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.fastclips.app"
        minSdk = 23
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
}
