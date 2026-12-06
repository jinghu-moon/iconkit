plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.paparazzi)
}

android {
    namespace = "com.iconkit.regression"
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
    testImplementation(libs.junit)
    testImplementation(project(":kit-tabler-outline"))
    testImplementation(project(":kit-tabler-filled"))
}
