import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.plugins.signing.SigningExtension

plugins {
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose) apply false
    alias(libs.plugins.paparazzi) apply false
}

val iconkitVersion = providers.gradleProperty("iconkitReleaseVersion").orElse(libs.versions.iconkit).get()
val releaseDirectory = providers.gradleProperty("iconkitReleaseDirectory")
val releaseSigning = providers.gradleProperty("iconkitReleaseSigning").orNull == "true"
@Suppress("UNCHECKED_CAST")
val iconkitPacks = extra["iconkitPacks"] as Map<String, Map<String, String>>
val generatedPacks = iconkitPacks.filterKeys { it != "custom" }
allprojects {
    group = "io.github.jinghu-moon"
    version = iconkitVersion
}

val localRepository = layout.buildDirectory.dir("maven")
if (releaseSigning) {
    require(releaseDirectory.isPresent) { "Release signing requires a staging directory" }
    val key = providers.environmentVariable("ICONKIT_SIGNING_KEY")
    val password = providers.environmentVariable("ICONKIT_SIGNING_PASSWORD")
    require(!key.orNull.isNullOrBlank()) { "Set ICONKIT_SIGNING_KEY to an ASCII-armored OpenPGP private key" }
    configure(subprojects.filter { it.name != "kit-custom" }) {
        pluginManager.withPlugin("maven-publish") {
            pluginManager.apply("signing")
            extensions.configure<SigningExtension> {
                useInMemoryPgpKeys(key.get(), password.getOrElse(""))
                sign(extensions.getByType<PublishingExtension>().publications)
            }
        }
    }
}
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
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "iconkit"
                val base = localRepository.get()
                url = (if (project.name == "kit-custom") base.dir("internal") else base).asFile.toURI()
            }
            if (project.name != "kit-custom" && releaseDirectory.isPresent) {
                repositories.maven {
                    name = "releaseStaging"
                    url = rootProject.file(releaseDirectory.get()).resolve("maven").toURI()
                }
            }
            publications.register<MavenPublication>("release") {
                artifactId = project.name.replaceFirst("kit-", "iconkit-")
                if (releaseDirectory.isPresent && project.name != "kit-custom") {
                    val docs = tasks.register<Jar>("publicationJavadocJar") {
                        archiveClassifier.set("javadoc")
                        from(rootProject.file("docs/01-iconkit-architecture-design.md"))
                    }
                    artifact(docs)
                }
                pom {
                    name.set(artifactId)
                    description.set("Android Jetpack Compose ImageVector icons and components")
                    url.set("https://github.com/jinghu-moon/iconkit")
                    scm {
                        connection.set("scm:git:https://github.com/jinghu-moon/iconkit.git")
                        url.set("https://github.com/jinghu-moon/iconkit")
                    }
                    developers {
                        developer { id.set("jinghu-moon"); name.set("jinghu-moon") }
                    }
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

abstract class StageProjectLicense : DefaultTask() {
    @get:InputFile abstract val licenseFile: RegularFileProperty
    @get:Input abstract val licenseName: Property<String>
    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty
    @get:Inject abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun stage() {
        fileSystem.sync {
            from(licenseFile) {
                into("META-INF/licenses")
                rename { licenseName.get() }
            }
            into(outputDirectory)
        }
    }
}

configure(listOf(project(":kit-core"), project(":kit-animated"))) {
    pluginManager.withPlugin("com.android.library") {
        val resources = tasks.register<StageProjectLicense>("stageProjectLicense") {
            licenseFile.set(projectRoot.file("LICENSE"))
            licenseName.set("${project.name.removePrefix("kit-")}.txt")
            outputDirectory.set(layout.buildDirectory.dir("generated/iconkit/project-license"))
        }
        tasks.withType<Jar>().matching { it.name == "sourceReleaseJar" }.configureEach {
            from(resources.flatMap { it.outputDirectory })
        }
        extensions.configure<LibraryAndroidComponentsExtension> {
            onVariants { variant ->
                requireNotNull(variant.sources.resources)
                    .addGeneratedSourceDirectory(resources, StageProjectLicense::outputDirectory)
            }
        }
    }
}
val publicPacks = generatedPacks.keys.map { project(":kit-$it") }
if (releaseDirectory.isPresent) {
    tasks.register("stagePublicRelease") {
        dependsOn("exportIconCatalog", ":iconkit-picker:publishAllPublicationsToReleaseStagingRepository")
        dependsOn((publicPacks + project(":kit-core") + project(":kit-animated")).map {
            "${it.path}:publishAllPublicationsToReleaseStagingRepository"
        })
    }
}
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
