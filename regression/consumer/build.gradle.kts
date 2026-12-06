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
        versionCode = 1
        versionName = "1.0"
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
            if (providers.gradleProperty("iconkitR8Mode").orNull == "all") {
                proguardFiles("iconkit-keep.pro")
            }
        }
    }
}

dependencies {
    val pack = providers.gradleProperty("iconkitPack").get()
    val packs = if (pack == "tabler-both") listOf("tabler-outline", "tabler-filled") else pack.split(',')
    packs.forEach { implementation("io.github.jinghu-moon:iconkit-$it:${libs.versions.iconkit.get()}") }
    implementation(libs.activity.compose)
    testImplementation(libs.junit)
}
