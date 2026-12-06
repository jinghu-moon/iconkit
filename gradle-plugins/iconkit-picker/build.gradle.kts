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
    outputs.dir(web.dir("dist"))
}
tasks.processResources {
    dependsOn(buildPicker)
    from(web.dir("dist")) { into("picker") }
}
