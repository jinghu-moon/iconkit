import com.android.build.api.dsl.LibraryExtension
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
allprojects {
    group = "io.github.jinghu-moon"
    version = iconkitVersion
}

val localRepository = layout.buildDirectory.dir("maven")
configure(subprojects.filter { it.name.startsWith("kit-") }) {
    pluginManager.withPlugin("com.android.library") {
        pluginManager.apply("maven-publish")
        extensions.configure<LibraryExtension> {
            publishing.singleVariant("release") {
                withSourcesJar()
            }
        }
        extensions.configure<PublishingExtension> {
            repositories.maven {
                name = "iconkit"
                url = localRepository.get().asFile.toURI()
            }
            publications.register<MavenPublication>("release") {
                artifactId = project.name.replaceFirst("kit-", "iconkit-")
                pom {
                    name.set(artifactId)
                    url.set("https://github.com/jinghu-moon/iconkit")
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
