pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

buildscript {
    repositories { mavenCentral() }
    dependencies { classpath("org.tomlj:tomlj:1.1.1") }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "iconkit"

include(":kit-core", ":kit-animated", ":sample", ":pixel-diff")
project(":kit-core").projectDir = file("modules/kit-core")
project(":kit-animated").projectDir = file("modules/kit-animated")
val packFile = file("icons.toml")
val definition = org.tomlj.Toml.parse(packFile.toPath())
check(!definition.hasErrors()) { definition.errors().joinToString("\n") }
val packTable = requireNotNull(definition.getTable("packs"))
val privateBuild = providers.gradleProperty("iconkitPrivate").orNull == "true"
val selectedPacks = packTable.keySet().sorted().mapNotNull { id ->
    val pack = requireNotNull(packTable.getTable(id))
    val private = pack.getString("visibility") == "private"
    if (!(if (private) privateBuild else pack.getBoolean("enabled") == true)) return@mapNotNull null
    val module = "kit-$id"
    include(":$module")
    project(":$module").projectDir = file(requireNotNull(pack.getString("output_module")))
    id to mapOf(
        "source" to requireNotNull(pack.getString("source")),
        "license" to (pack.getTable("asset_license.files")?.let { entries ->
            entries.keySet().map { path -> requireNotNull(entries.getTable(listOf(path))?.getString("license")) }
                .distinct().sorted().joinToString(" AND ")
        } ?: requireNotNull(pack.getString("license"))),
        "noticePath" to (pack.getString("asset_license.notice_path") ?: ""),
        "package" to requireNotNull(pack.getString("package")),
    )
}
gradle.beforeProject {
    if (this == rootProject) extensions.extraProperties["iconkitPacks"] = selectedPacks.toMap()
}
project(":pixel-diff").projectDir = file("regression/pixel-diff")
include(":iconkit-picker")
project(":iconkit-picker").projectDir = file("gradle-plugins/iconkit-picker")
