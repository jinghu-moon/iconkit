plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.compose)
    alias(libs.plugins.paparazzi)
}
val includePrivate = providers.gradleProperty("iconkitPrivate").orNull == "true"
val repository = rootProject.layout.projectDirectory
val executable = if (System.getProperty("os.name").startsWith("Windows")) "icon-gen.exe" else "icon-gen"
val generatorBinary = repository.file("tools/icon-gen/target/debug/$executable")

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
        requireNotNull(test.sources.kotlin).addGeneratedSourceDirectory(generateShapeFixture, GenerateShapeFixture::sources)
        requireNotNull(test.sources.kotlin).addGeneratedSourceDirectory(generateShapeBaseline, GenerateShapeFixture::sources)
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

if (includePrivate) {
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

tasks.withType<Test>().configureEach {
    dependsOn(":compileIconGenerator")
    val root = rootProject.layout.projectDirectory
    val shape = generateShapeFixture.flatMap { it.workspace.file("assets/svg/complex.svg") }
    val compactSource = generateShapeFixture.flatMap { it.sources.file("com/iconkit/regression/fixture/Complex.kt") }
    val baselineSource = generateShapeBaseline.flatMap { it.sources.file("com/iconkit/regression/baseline/Complex.kt") }
    val reports = layout.buildDirectory.dir(if (includePrivate) "reports/iconkit/internal/pixels" else "reports/iconkit/pixels")
    inputs.file(generatorBinary)
    inputs.file(shape)
    inputs.files(compactSource, baselineSource)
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
    systemProperty("iconkit.root", root.asFile.absolutePath)
    systemProperty("iconkit.generator", generatorBinary.asFile.absolutePath)
    systemProperty("iconkit.shapeFixture", shape.get().asFile.absolutePath)
    systemProperty("iconkit.shapeCompactSource", compactSource.get().asFile.absolutePath)
    systemProperty("iconkit.shapeBaselineSource", baselineSource.get().asFile.absolutePath)
    systemProperty("iconkit.pixelReports", reports.get().asFile.absolutePath)
}
