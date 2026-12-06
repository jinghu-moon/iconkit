import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication

plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.paparazzi) apply false
}

val iconkitVersion = libs.versions.iconkit.get()
@Suppress("UNCHECKED_CAST")
val iconkitPacks = extra["iconkitPacks"] as Map<String, Map<String, String>>
val generatedPacks = iconkitPacks.filterKeys { it != "custom" }
allprojects {
    group = "io.github.jinghu-moon"
    version = iconkitVersion
}

val localRepository = layout.buildDirectory.dir("maven")
configure(subprojects.filter { it.name.startsWith("kit-") }) {
    pluginManager.withPlugin("com.android.library") {
        pluginManager.apply("maven-publish")
        extensions.configure<LibraryExtension> {
            iconkitPacks[project.name.removePrefix("kit-")]?.let { pack ->
                namespace = pack.getValue("package")
                compileSdk = libs.versions.compile.sdk.get().toInt()
                compileSdkMinor = libs.versions.sdk.minor.get().toInt()
                defaultConfig.minSdk = libs.versions.min.sdk.get().toInt()
                compileOptions {
                    val java = JavaVersion.toVersion(libs.versions.jvm.get())
                    sourceCompatibility = java
                    targetCompatibility = java
                }
            }
            publishing.singleVariant("release") {
                withSourcesJar()
            }
        }
        if (project.name == "kit-core") {
            tasks.withType<Jar>().matching { it.name == "sourceReleaseJar" }.configureEach {
                from(layout.projectDirectory.dir("src/main/resources"))
            }
        }
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "iconkit"
                val base = localRepository.get()
                url = (if (project.name == "kit-custom") base.dir("internal") else base).asFile.toURI()
            }
            publications.register<MavenPublication>("release") {
                artifactId = project.name.replaceFirst("kit-", "iconkit-")
                pom {
                    name.set(artifactId)
                    url.set("https://github.com/jinghu-moon/iconkit")
                    val packLicense = iconkitPacks[project.name.removePrefix("kit-")]?.get("license") ?: "MIT"
                    if (packLicense != "Proprietary") {
                        licenses {
                            for (id in packLicense.split(" AND ")) {
                                license {
                                    name.set(id)
                                    url.set("https://spdx.org/licenses/$id.html")
                                }
                            }
                        }
                    }
                }
            }
        }
        components.all {
            if (name == "release") {
                extensions.getByType<PublishingExtension>()
                    .publications.named("release", MavenPublication::class.java) {
                        from(this@all)
                    }
            }
        }
    }
}

val projectRoot = rootProject.layout.projectDirectory
val rustManifest = projectRoot.file("tools/icon-gen/Cargo.toml")
val executableName = if (System.getProperty("os.name").startsWith("Windows")) "icon-gen.exe" else "icon-gen"
val generator = projectRoot.file("tools/icon-gen/target/debug/$executableName")
val compileIconGenerator = tasks.register<Exec>("compileIconGenerator") {
    group = "iconkit"
    description = "Builds the locked Rust icon generator."
    workingDir = projectRoot.asFile
    commandLine("cargo", "build", "--locked", "--manifest-path", rustManifest.asFile)
    inputs.files(rustManifest, projectRoot.file("tools/icon-gen/Cargo.lock"), projectRoot.file("rust-toolchain.toml"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(projectRoot.dir("tools/icon-gen/src")).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(generator)
}

val generated = layout.buildDirectory.dir("generated/iconkit")
abstract class StageIconSources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun copySources() {
        fileSystem.sync {
            from(sourceDirectory)
            into(outputDirectory)
        }
    }
}
val publicPacks = generatedPacks.keys.map { project(":kit-$it") }
val generateIcons = tasks.register<Exec>("generateIcons") {
    group = "iconkit"
    description = "Converts the enabled public source packs to static Kotlin."
    dependsOn(compileIconGenerator)
    workingDir = projectRoot.asFile
    commandLine(generator.asFile, "generate")
    inputs.files(generator, projectRoot.file("icons.toml"), projectRoot.file("icons.lock"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    for (pack in generatedPacks.values) {
        val source = pack.getValue("source")
        val library = source.removePrefix("assets/upstream/").substringBefore('/')
        inputs.dir(projectRoot.dir(source)).withPathSensitivity(PathSensitivity.RELATIVE)
        pack.getValue("noticePath").takeIf(String::isNotEmpty)?.let {
            inputs.file(projectRoot.file(it)).withPathSensitivity(PathSensitivity.RELATIVE)
        }
        inputs.files(fileTree(projectRoot.dir("assets/upstream/$library")) {
            include("LICENSE", "LICENSE.md", "LICENSE.txt")
        }).withPathSensitivity(PathSensitivity.RELATIVE)
    }
    for (pack in publicPacks) {
        outputs.dir(generated.map { it.dir(pack.name.removePrefix("kit-")) })
    }
    outputs.file(generated.map { it.file("manifest.json") })
}

val generateCustomIcons = tasks.register<Exec>("generateCustomIcons") {
    group = "iconkit"
    description = "Converts the explicitly enabled private Custom pack."
    dependsOn(compileIconGenerator)
    workingDir = projectRoot.asFile
    commandLine(generator.asFile, "generate", "--pack", "custom", "--include-private")
    inputs.files(generator, projectRoot.file("icons.toml"), projectRoot.file("icons.lock"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(projectRoot.dir("assets/custom")).withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.dir(generated.map { it.dir("internal") })
}

tasks.register<Exec>("exportIconCatalog") {
    group = "iconkit"
    description = "Exports the complete versioned catalog for the public packs."
    dependsOn(generateIcons)
    workingDir = projectRoot.asFile
    commandLine(generator.asFile, "catalog", "--version", iconkitVersion)
}

if (providers.gradleProperty("iconkitPrivate").orNull == "true") {
    tasks.register<Exec>("exportPrivateIconCatalog") {
        group = "iconkit"
        description = "Exports the complete versioned catalog for private Custom icons."
        dependsOn(generateCustomIcons)
        workingDir = projectRoot.asFile
        commandLine(generator.asFile, "catalog", "--version", iconkitVersion, "--include-private")
    }
}

configure(publicPacks + subprojects.filter { it.name == "kit-custom" }) {
    pluginManager.withPlugin("com.android.library") {
        dependencies.add("api", project(":kit-core"))
        val pack = project.name.removePrefix("kit-")
        val task = if (pack == "custom") generateCustomIcons else generateIcons
        val relativeDirectory = if (pack == "custom") "internal/custom/kotlin" else "$pack/kotlin"
        val stage = tasks.register<StageIconSources>("stageIconSources") {
            dependsOn(task)
            sourceDirectory.set(generated.map { it.dir(relativeDirectory) })
            outputDirectory.set(layout.buildDirectory.dir("generated/iconkit/kotlin"))
        }
        val resources = if (pack != "custom") tasks.register<StageIconSources>("stageIconNotices") {
            dependsOn(task)
            sourceDirectory.set(generated.map { it.dir("$pack/resources") })
            outputDirectory.set(layout.buildDirectory.dir("generated/iconkit/resources"))
        } else null
        if (resources != null) {
            tasks.withType<Jar>().matching { it.name == "sourceReleaseJar" }.configureEach {
                from(resources.flatMap { it.outputDirectory })
            }
        }
        extensions.configure<LibraryAndroidComponentsExtension> {
            onVariants { variant ->
                requireNotNull(variant.sources.kotlin).addGeneratedSourceDirectory(stage, StageIconSources::outputDirectory)
                if (resources != null) {
                    requireNotNull(variant.sources.resources).addGeneratedSourceDirectory(resources, StageIconSources::outputDirectory)
                }
            }
        }
    }
}
