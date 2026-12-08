plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
}

android {
    namespace = "com.iconkit.animated"
    compileSdk = libs.versions.compile.sdk.get().toInt()
    compileSdkMinor = libs.versions.sdk.minor.get().toInt()
    defaultConfig {
        minSdk = libs.versions.min.sdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":kit-core"))
    implementation("androidx.compose.animation:animation-core")
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.android.test.runner)
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

extensions.configure<PublishingExtension> {
    publications.named<MavenPublication>("release") {
        versionMapping {
            // The BOM arrives through kit-core, so the POM needs the resolved runtime version.
            usage("java-runtime") { fromResolutionOf("releaseRuntimeClasspath") }
        }
    }
}
