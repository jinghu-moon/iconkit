pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "iconkit"

include(":kit-core", ":kit-tabler-outline", ":kit-tabler-filled", ":sample", ":pixel-diff")
for (module in listOf("kit-core", "kit-tabler-outline", "kit-tabler-filled")) {
    project(":$module").projectDir = file("modules/$module")
}
project(":pixel-diff").projectDir = file("regression/pixel-diff")
