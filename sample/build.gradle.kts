plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose)
}

val includePrivate = providers.gradleProperty("iconkitPrivate").orNull == "true"
val iconModules = rootProject.subprojects.filter {
    it.name.startsWith("kit-") && it.name !in setOf("kit-core", "kit-animated")
}
val defaultPacks = iconModules.map { it.name.removePrefix("kit-") }
val selectedPacks = providers.gradleProperty("iconkitSamplePacks").orNull
    ?.split(',')?.map(String::trim)?.distinct() ?: defaultPacks
require(selectedPacks.isNotEmpty() && defaultPacks.containsAll(selectedPacks)) {
    "Unavailable sample pack in ${selectedPacks.joinToString()}"
}

android {
    namespace = "com.iconkit.sample"
    compileSdk = libs.versions.compile.sdk.get().toInt()
    compileSdkMinor = libs.versions.sdk.minor.get().toInt()
    defaultConfig {
        applicationId = "com.iconkit.sample"
        minSdk = libs.versions.min.sdk.get().toInt()
        targetSdk = libs.versions.compile.sdk.get().toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        val java = JavaVersion.toVersion(libs.versions.jvm.get())
        sourceCompatibility = java
        targetCompatibility = java
    }
}

dependencies {
    implementation(libs.activity.compose)
    selectedPacks.forEach { implementation(project(":kit-$it")) }
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.compose.ui.test)
    androidTestImplementation(libs.android.test.runner)
}

val root = rootProject.layout.projectDirectory
val executable = if (System.getProperty("os.name").startsWith("Windows")) "icon-gen.exe" else "icon-gen"
val generator = root.file("tools/icon-gen/target/debug/$executable")
val manifest = root.file("build/generated/iconkit/manifest.json")
val privateManifest = root.file("build/generated/iconkit/internal/manifest.json")
val generated = layout.buildDirectory.dir("generated/iconkit")
abstract class GenerateRegistry : Exec() {
    @get:OutputDirectory abstract val sourceDirectory: DirectoryProperty
    @get:OutputDirectory abstract val assetDirectory: DirectoryProperty
}
val generateRegistry = tasks.register<GenerateRegistry>("generateIconRegistry") {
    dependsOn(":generateIcons")
    val internal = includePrivate && "custom" in selectedPacks
    if (internal) dependsOn(":generateCustomIcons")
    workingDir = root.asFile
    commandLine(generator.asFile, "registry", "--packs", selectedPacks.joinToString(","))
    if (internal) args("--include-private")
    inputs.files(generator, manifest, root.file("icons.toml"))
    if (internal) inputs.file(privateManifest)
    inputs.property("packs", selectedPacks)
    sourceDirectory.set(generated.map { it.dir("kotlin") })
    assetDirectory.set(generated.map { it.dir("assets") })
}
val reports = project(":pixel-diff").layout.buildDirectory.dir(
    if (includePrivate) "reports/iconkit/internal/pixels" else "reports/iconkit/pixels"
)
abstract class StagePixelReports : Sync() {
    @get:Internal abstract val assetDirectory: DirectoryProperty
}
val stagePixelReports = tasks.register<StagePixelReports>("stagePixelReports") {
    dependsOn(":pixel-diff:testDebugUnitTest")
    from(reports) {
        include("*/result.json", "*/*.png")
        into("pixels")
    }
    assetDirectory.set(layout.buildDirectory.dir("generated/pixelReports"))
    into(assetDirectory)
}
androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) { variant ->
    variant.enable = false
}
androidComponents.onVariants { variant ->
    requireNotNull(variant.sources.kotlin).addGeneratedSourceDirectory(generateRegistry, GenerateRegistry::sourceDirectory)
    requireNotNull(variant.sources.assets).addGeneratedSourceDirectory(generateRegistry, GenerateRegistry::assetDirectory)
    requireNotNull(variant.sources.assets).addGeneratedSourceDirectory(stagePixelReports, StagePixelReports::assetDirectory)
}
