plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
}

android {
    namespace = "com.iconkit.core"
    compileSdk = libs.versions.compile.sdk.get().toInt()
    compileSdkMinor = libs.versions.sdk.minor.get().toInt()
    defaultConfig {
        minSdk = libs.versions.min.sdk.get().toInt()
    }
    compileOptions {
        val java = JavaVersion.toVersion(libs.versions.jvm.get())
        sourceCompatibility = java
        targetCompatibility = java
    }
}

dependencies {
    api(platform(libs.compose.bom))
    api(libs.compose.foundation)
}
