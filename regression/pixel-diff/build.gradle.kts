import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.paparazzi)
}
val includePrivate = providers.gradleProperty("iconkitPrivate").orNull == "true"
val repository = rootProject.layout.projectDirectory
val executable = if (System.getProperty("os.name").startsWith("Windows")) "icon-gen.exe" else "icon-gen"
val generatorBinary = repository.file("tools/icon-gen/target/debug/$executable")
val pixelPack = providers.gradleProperty("iconkitPixelPack").orNull
val pixelShard = providers.gradleProperty("iconkitPixelShard").orElse("0").get().toInt()
val pixelShards = providers.gradleProperty("iconkitPixelShards").orElse("1").get().toInt()
require(pixelShard in 0 until pixelShards) { "Invalid pixel shard $pixelShard of $pixelShards" }
require(pixelPack != "custom" || includePrivate) { "Custom pixels require -PiconkitPrivate=true" }
val pixelInternal = pixelPack == "custom"
val pixelVisibility = if (pixelInternal) "internal" else "public"
val pixelRun = providers.gradleProperty("iconkitPixelRun").orElse("local").get()
val pixelSelection = providers.gradleProperty("iconkitPixelSelection").orNull?.let(::file)
val pixelSamples = providers.gradleProperty("iconkitPixelSamples").orElse("8").get().toInt()
val pixelDiagnostics = providers.gradleProperty("iconkitPixelDiagnostics").orElse("false").get().toBooleanStrict()
require(pixelSamples in 1..8) { "Invalid pixel sampling factor" }
require(pixelRun.matches(Regex("[a-zA-Z0-9_-]+"))) { "Invalid pixel run ID" }
val pixelRegistry = layout.buildDirectory.dir("generated/iconkit/$pixelVisibility")
val pixelContract = layout.buildDirectory.file("generated/iconkit/pixel-contract.txt")
val pixelContractFiles = files(
    file("build.gradle.kts"),
    repository.file("gradle/libs.versions.toml"),
    repository.file("gradle/wrapper/gradle-wrapper.properties"),
    repository.file("rust-toolchain.toml"),
    repository.file("icons.toml"),
    repository.file("icons.lock"),
    repository.file("tools/icon-gen/Cargo.lock"),
    repository.dir("tools/icon-gen/src").asFileTree,
    rootProject.project(":kit-core").fileTree("src/main"),
    fileTree("src/main/res"),
    fileTree("src/fullTest/kotlin"),
    fileTree("src/test/kotlin") { include("**/PixelSnapshots.kt", "**/PixelComparison.kt", "**/PixelDiagnostics.kt") },
)
val pixelEnvironment = listOf(
    "pixels-v1", System.getProperty("java.runtime.version"), System.getProperty("os.name"),
    System.getProperty("os.arch"), pixelSamples.toString(),
).joinToString("|")
val writePixelContract = tasks.register("writePixelContract") {
    inputs.files(pixelContractFiles).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.property("rendererEnvironment", pixelEnvironment)
    outputs.file(pixelContract)
    doLast {
        val digest = MessageDigest.getInstance("SHA-256")
        val checkout = repository.asFile.toPath()
        for (file in pixelContractFiles.files.sortedBy { it.path }) {
            val key = checkout.relativize(file.toPath()).toString().replace('\\', '/')
            digest.update(key.toByteArray(Charsets.UTF_8))
            digest.update(0)
            digest.update(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
        }
        digest.update(pixelEnvironment.toByteArray(Charsets.UTF_8))
        val output = pixelContract.get().asFile
        output.parentFile.mkdirs()
        output.writeText(digest.digest().joinToString("") { "%02x".format(it) } + "\n")
    }
}

abstract class GeneratePixelRegistry : Exec() {
    @get:OutputDirectory abstract val kotlinDirectory: DirectoryProperty
    @get:OutputDirectory abstract val assetsDirectory: DirectoryProperty
}

val generatePixelRegistry = pixelPack?.let { pack ->
    tasks.register<GeneratePixelRegistry>("generatePixelRegistry") {
        dependsOn(if (pixelInternal) ":generateCustomIcons" else ":generateIcons")
        workingDir = repository.asFile
        commandLine(generatorBinary.asFile, "registry", "--pixel")
        if (pack != "all") args("--packs", pack)
        if (pixelInternal) args("--include-private")
        inputs.files(generatorBinary, repository.file("icons.toml"))
        inputs.file(repository.file(if (pixelInternal) "build/generated/iconkit/internal/manifest.json"
            else "build/generated/iconkit/manifest.json"))
        inputs.property("pack", pack)
        kotlinDirectory.set(pixelRegistry.map { it.dir("kotlin") })
        assetsDirectory.set(pixelRegistry.map { it.dir("assets") })
    }
}

abstract class GenerateShapeFixture : DefaultTask() {
    @get:Input abstract val baseline: Property<Boolean>
    @get:InputFile abstract val generator: RegularFileProperty
    @get:OutputDirectory abstract val workspace: DirectoryProperty
    @get:OutputDirectory abstract val sources: DirectoryProperty
    @get:Inject abstract val processes: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun generate() {
        val root = workspace.get().asFile
        val packageSuffix = if (baseline.get()) "baseline" else "fixture"
        val namespace = if (baseline.get()) "Baseline" else "Fixture"
        val svg = root.resolve("assets/svg/complex.svg")
        svg.parentFile.mkdirs()
        root.resolve("assets/LICENSE").writeText("Synthetic IconKit test fixture, MIT")
        root.resolve("icons.toml").writeText("""
            [global]
            compact_paths = ${!baseline.get()}
            float_precision = ${if (baseline.get()) 7 else 3}
            [packs.fixture]
            enabled = true
            batch = 1
            source = "assets/svg"
            package = "com.iconkit.regression.$packageSuffix"
            namespace = "$namespace"
            style = "flat"
            color_mode = "multicolor"
            license = "MIT"
            allow_clip_path = true
        """.trimIndent())
        svg.writeText(buildString {
            append("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24">
                <defs><clipPath id="clip"><rect width="20" height="20"/></clipPath></defs>
                <g clip-path="url(#clip)"><path fill="#123456" fill-rule="evenodd" d="M0 0""")
            repeat(900) { append(" L${it % 23} ${(it + 1) % 17}") }
            append(" Z\"/>")
            repeat(900) {
                val fill = if (it % 2 == 0) "red" else "blue"
                append("""<rect x="${it % 23}" y="${it % 17}" width="1" height="1" fill="$fill"/>""")
            }
            append("""</g><rect width="1" height="1" fill="lime"/>
                <path fill="yellow" fill-rule="evenodd" fill-opacity=".5"
                    d="M20.0101 20H23.0101V23H20.0101Z M21 21H22V22H21Z"/>
                <rect x="22.0101" y="22" width="1" height="1" fill="cyan" fill-opacity=".5"/>
                </svg>""")
        })
        processes.exec {
            commandLine(generator.get().asFile, "generate", "--project-root", root)
        }
        files.sync {
            from(root.resolve("build/generated/iconkit/fixture/kotlin"))
            into(sources)
        }
    }
}

val generateShapeFixture = tasks.register<GenerateShapeFixture>("generateShapeFixture") {
    dependsOn(":compileIconGenerator")
    baseline.set(false)
    generator.set(generatorBinary)
    workspace.set(layout.buildDirectory.dir("shapeFixture"))
    sources.set(layout.buildDirectory.dir("generated/shapeFixture/kotlin"))
}

val generateShapeBaseline = tasks.register<GenerateShapeFixture>("generateShapeBaseline") {
    dependsOn(":compileIconGenerator")
    baseline.set(true)
    generator.set(generatorBinary)
    workspace.set(layout.buildDirectory.dir("shapeFixture-baseline"))
    sources.set(layout.buildDirectory.dir("generated/shapeBaseline/kotlin"))
}

androidComponents.onVariants { variant ->
    for (test in variant.hostTests.values) {
        val kotlin = requireNotNull(test.sources.kotlin)
        if (generatePixelRegistry == null) {
            kotlin.addStaticSourceDirectory("src/representativeTest/kotlin")
            kotlin.addGeneratedSourceDirectory(generateShapeFixture, GenerateShapeFixture::sources)
            kotlin.addGeneratedSourceDirectory(generateShapeBaseline, GenerateShapeFixture::sources)
        } else {
            kotlin.addStaticSourceDirectory("src/fullTest/kotlin")
            kotlin.addGeneratedSourceDirectory(generatePixelRegistry, GeneratePixelRegistry::kotlinDirectory)
        }
    }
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

if (includePrivate && pixelPack == null) {
    androidComponents.onVariants { variant ->
        for (test in variant.hostTests.values) {
            test.sources.kotlin?.addStaticSourceDirectory("src/privateTest/kotlin")
        }
    }
}

dependencies {
    testImplementation(libs.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation("androidx.compose.material3:material3")
    if (pixelPack != null) {
        val packs = if (pixelPack == "all") {
            rootProject.subprojects.map { it.name }.filter { it.startsWith("kit-") && it !in listOf("kit-custom", "kit-animated") }
        } else listOf("kit-core", "kit-$pixelPack")
        packs.forEach { testImplementation(project(":$it")) }
    } else {
        testImplementation(project(":kit-tabler-outline"))
        testImplementation(project(":kit-tabler-filled"))
        testImplementation(project(":kit-lucide"))
        testImplementation(project(":kit-phosphor-fill"))
        testImplementation(project(":kit-phosphor-duotone"))
        testImplementation(project(":kit-flag-icons-4x3"))
        testImplementation(project(":kit-flag-icons-1x1"))
        testImplementation(project(":kit-lobe-icons"))
        testImplementation(project(":kit-devicon"))
        testImplementation(project(":kit-thesvg"))
        if (includePrivate) testImplementation(project(":kit-custom"))
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(":compileIconGenerator")
    val root = rootProject.layout.projectDirectory
    val shape = generateShapeFixture.flatMap { it.workspace.file("assets/svg/complex.svg") }
    val compactSource = generateShapeFixture.flatMap { it.sources.file("com/iconkit/regression/fixture/Complex.kt") }
    val baselineSource = generateShapeBaseline.flatMap { it.sources.file("com/iconkit/regression/baseline/Complex.kt") }
    val reports = layout.buildDirectory.dir(
        if (pixelPack != null) "reports/iconkit/full/$pixelVisibility/$pixelRun/shards-$pixelShards/evidence/$pixelPack-$pixelShard-of-$pixelShards"
        else if (includePrivate) "reports/iconkit/internal/pixels" else "reports/iconkit/pixels",
    )
    if (generatePixelRegistry != null) {
        dependsOn(generatePixelRegistry, writePixelContract)
        inputs.file(pixelContract)
        systemProperty("iconkit.pixelSamples", pixelSamples)
        val index = pixelRegistry.map { it.file("assets/iconkit-index.json") }
        inputs.file(index)
        if (pixelSelection != null) {
            inputs.file(pixelSelection)
            systemProperty("iconkit.pixelSelection", pixelSelection.absolutePath)
        }
        val shardReport = layout.buildDirectory.file("reports/iconkit/full/$pixelVisibility/$pixelRun/shards-$pixelShards/results/$pixelPack-$pixelShard-of-$pixelShards.json")
        outputs.file(shardReport)
        systemProperty("iconkit.pixelShard", pixelShard)
        systemProperty("iconkit.pixelShards", pixelShards)
        systemProperty("iconkit.pixelIndex", index.get().asFile.absolutePath)
        systemProperty("iconkit.pixelShardReport", shardReport.get().asFile.absolutePath)
        filter.includeTestsMatching("com.iconkit.regression.FullPackPixelTest")
        doFirst {
            systemProperty("iconkit.pixelContract", pixelContract.get().asFile.readText().trim())
        }
    }
    inputs.file(generatorBinary)
    if (generatePixelRegistry == null) {
        inputs.file(shape)
        inputs.files(compactSource, baselineSource)
        systemProperty("iconkit.shapeFixture", shape.get().asFile.absolutePath)
        systemProperty("iconkit.shapeCompactSource", compactSource.get().asFile.absolutePath)
        systemProperty("iconkit.shapeBaselineSource", baselineSource.get().asFile.absolutePath)
    }
    inputs.dir(root.dir("assets/upstream/tabler/icons"))
    inputs.dir(root.dir("assets/upstream/lucide/icons"))
    inputs.dir(root.dir("assets/upstream/phosphor/assets"))
    inputs.dir(root.dir("assets/upstream/flag-icons/flags"))
    inputs.dir(root.dir("assets/upstream/lobe-icons/packages/static-svg/icons"))
    inputs.dir(root.dir("assets/upstream/devicon/icons"))
    inputs.files(listOf("jp", "de", "fr").map { root.file("assets/upstream/thesvg/public/icons/flag-$it/default.svg") })
    inputs.dir(root.dir("regression/pixel-diff/fixtures"))
    if (includePrivate) inputs.dir(root.dir("assets/custom"))
    outputs.dir(reports)
    systemProperty("iconkit.pixelDiagnostics", pixelDiagnostics)
    systemProperty("iconkit.root", root.asFile.absolutePath)
    systemProperty("iconkit.generator", generatorBinary.asFile.absolutePath)
    systemProperty("iconkit.pixelReports", reports.get().asFile.absolutePath)
}
