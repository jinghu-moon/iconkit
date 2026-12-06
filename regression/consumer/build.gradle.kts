plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose)
    alias(libs.plugins.paparazzi)
}

android {
    namespace = "com.iconkit.consumer"
    compileSdk = libs.versions.compile.sdk.get().toInt()
    compileSdkMinor = libs.versions.sdk.minor.get().toInt()
    defaultConfig {
        applicationId = "com.iconkit.consumer"
        minSdk = libs.versions.min.sdk.get().toInt()
        targetSdk = libs.versions.compile.sdk.get().toInt()
    }
    compileOptions {
        val java = JavaVersion.toVersion(libs.versions.jvm.get())
        sourceCompatibility = java
        targetCompatibility = java
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
}

dependencies {
    val pack = providers.gradleProperty("iconkitPack").get()
    implementation("io.github.jinghu-moon:iconkit-$pack:${libs.versions.iconkit.get()}")
    implementation(libs.activity.compose)
    testImplementation(libs.junit)
}
