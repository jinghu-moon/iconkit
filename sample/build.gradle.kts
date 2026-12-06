plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
}

android {
    namespace = "com.iconkit.sample"
    compileSdk = libs.versions.compile.sdk.get().toInt()
    compileSdkMinor = libs.versions.sdk.minor.get().toInt()
    defaultConfig {
        applicationId = "com.iconkit.sample"
        minSdk = libs.versions.min.sdk.get().toInt()
        targetSdk = libs.versions.compile.sdk.get().toInt()
    }
    compileOptions {
        val java = JavaVersion.toVersion(libs.versions.jvm.get())
        sourceCompatibility = java
        targetCompatibility = java
    }
}

dependencies {
    implementation(libs.activity.compose)
    implementation(project(":kit-tabler-outline"))
    implementation(project(":kit-tabler-filled"))
}
