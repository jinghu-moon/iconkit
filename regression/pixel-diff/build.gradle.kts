plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.paparazzi)
}
val includePrivate = providers.gradleProperty("iconkitPrivate").orNull == "true"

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

if (includePrivate) {
    androidComponents.onVariants { variant ->
        for (test in variant.hostTests.values) {
            test.sources.kotlin?.addStaticSourceDirectory("src/privateTest/kotlin")
        }
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(project(":kit-tabler-outline"))
    testImplementation(project(":kit-tabler-filled"))
    testImplementation(project(":kit-lucide"))
    testImplementation(project(":kit-phosphor-fill"))
    testImplementation(project(":kit-phosphor-duotone"))
    if (includePrivate) testImplementation(project(":kit-custom"))
}

tasks.withType<Test>().configureEach {
    dependsOn(":compileIconGenerator")
    val root = rootProject.layout.projectDirectory
    val executable = if (System.getProperty("os.name").startsWith("Windows")) "icon-gen.exe" else "icon-gen"
    val generator = root.file("tools/icon-gen/target/debug/$executable")
    val reports = layout.buildDirectory.dir(if (includePrivate) "reports/iconkit/internal/pixels" else "reports/iconkit/pixels")
    inputs.file(generator)
    inputs.dir(root.dir("assets/upstream/tabler/icons"))
    inputs.dir(root.dir("assets/upstream/lucide/icons"))
    inputs.dir(root.dir("assets/upstream/phosphor/assets"))
    inputs.dir(root.dir("regression/pixel-diff/fixtures"))
    if (includePrivate) inputs.dir(root.dir("assets/custom"))
    outputs.dir(reports)
    systemProperty("iconkit.root", root.asFile.absolutePath)
    systemProperty("iconkit.generator", generator.asFile.absolutePath)
    systemProperty("iconkit.pixelReports", reports.get().asFile.absolutePath)
}
