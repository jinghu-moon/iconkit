plugins {
    `java-gradle-plugin`
    `maven-publish`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

dependencies {
    testImplementation(libs.junit)
}

gradlePlugin {
    plugins {
        register("iconkitPicker") {
            id = "io.github.jinghu-moon.iconkit-picker"
            implementationClass = "com.iconkit.picker.IconKitPickerPlugin"
            displayName = "IconKit Picker"
            description = "Browse the IconKit packs resolved by an Android app"
        }
    }
}

publishing.repositories.maven {
    name = "iconkit"
    url = rootProject.layout.buildDirectory.dir("maven").get().asFile.toURI()
}
providers.gradleProperty("iconkitReleaseDirectory").orNull?.let { directory ->
    publishing.repositories.maven {
        name = "releaseStaging"
        url = rootProject.file(directory).resolve("maven").toURI()
    }
    val javadocJar = tasks.register<Jar>("javadocJar") {
        archiveClassifier.set("javadoc")
        from(tasks.javadoc)
    }
    publishing.publications.withType<MavenPublication>().configureEach {
        if (name == "pluginMaven") artifact(javadocJar)
        pom {
            name.set("IconKit Picker")
            description.set("Browse the IconKit packs resolved by an Android app")
            url.set("https://github.com/jinghu-moon/iconkit")
            licenses { license { name.set("MIT"); url.set("https://spdx.org/licenses/MIT.html") } }
            scm {
                connection.set("scm:git:https://github.com/jinghu-moon/iconkit.git")
                url.set("https://github.com/jinghu-moon/iconkit")
            }
            developers { developer { id.set("jinghu-moon"); name.set("jinghu-moon") } }
        }
    }
}
tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE")) { into("META-INF/licenses"); rename { "picker.txt" } }
}

val web = rootProject.layout.projectDirectory.dir("preview/web-host")
val windows = System.getProperty("os.name").startsWith("Windows")
val installWebDependencies = tasks.register<Exec>("installWebDependencies") {
    workingDir = web.asFile
    commandLine(if (windows) listOf("cmd", "/c", "npm", "ci") else listOf("npm", "ci"))
    inputs.files(web.file("package.json"), web.file("package-lock.json"))
    outputs.dir(web.dir("node_modules"))
}
val buildPicker = tasks.register<Exec>("buildPicker") {
    dependsOn(installWebDependencies)
    workingDir = web.asFile
    commandLine(if (windows) listOf("cmd", "/c", "npm", "run", "build") else listOf("npm", "run", "build"))
    inputs.files(web.file("package-lock.json"), web.file("package.json"), web.file("index.html"),
        web.file("vite.config.ts"), web.file("tsconfig.app.json"), web.file("tsconfig.json"))
    inputs.dir(web.dir("src"))
    inputs.dir(web.dir("public"))
    outputs.dir(web.dir("dist"))
}
tasks.processResources {
    dependsOn(buildPicker)
    from(web.dir("dist")) { into("picker") }
    from(web.file("node_modules/vue/LICENSE")) {
        into("META-INF/licenses")
        rename { "vue.txt" }
    }
    from(web.file("node_modules/@tabler/icons-vue/LICENSE")) {
        into("META-INF/licenses")
        rename { "tabler-web.txt" }
    }
    from(web.file("node_modules/@fontsource-variable/geist/LICENSE")) {
        into("META-INF/licenses")
        rename { "geist.txt" }
    }
    from(web.file("node_modules/@fontsource-variable/space-grotesk/LICENSE")) {
        into("META-INF/licenses")
        rename { "space-grotesk.txt" }
    }
}
